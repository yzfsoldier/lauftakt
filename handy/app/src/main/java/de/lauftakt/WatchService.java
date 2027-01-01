package de.lauftakt;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import com.garmin.android.connectiq.ConnectIQ;
import com.garmin.android.connectiq.IQApp;
import com.garmin.android.connectiq.IQDevice;

import de.lauftakt.history.RunRepository;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Empfängt die Daten der Uhr, spielt den Takt, sagt Korrekturen an und schreibt alles als CSV.
 *
 * Der Dienst kennt zwei Zustände: Aufzeichnung ({@link #running}) und Bereitschaft, in der er
 * nur auf den Start eines Laufs wartet.
 */
public class WatchService extends Service {
    /** Muss mit der id in uhr/manifest.xml übereinstimmen. */
    private static final String WATCH_APP_ID = "42fd7e57e7f450cab9ea7319fb5af5af";
    private static final String TAG = "Lauftakt";
    private static final String CHANNEL = "link";

    static final String ACTION_START = "de.lauftakt.START";
    static final String ACTION_STANDBY = "de.lauftakt.STANDBY";
    private static final long RECONNECT_EVERY_MS = 60_000;
    /** Die Uhr braucht nach dem Speichern einen Moment; danach folgen Versuche in größeren Abständen. */
    private static final long[] FETCH_AFTER_MS = {15_000, 60_000, 5 * 60_000, 15 * 60_000};

    /** Zustand für die Anzeige; wird nur auf dem Main-Thread gelesen und geschrieben. */
    static boolean running;
    static String status = Lang.tr("Gestoppt", "Stopped");
    /** Leer, solange die Aufzeichnung geschrieben werden kann. */
    static String storageError = "";
    /** Name der Datei, in die gerade geschrieben wird; sonst leer. */
    static String recording = "";
    static WatchSample latest;
    static LinkStats stats = new LinkStats();
    static PaceController controller;
    static String lastCue = "";
    static boolean muted;
    static boolean speechReady;
    static RunTracker run = new RunTracker();
    private static WatchService instance;
    private static long lastSampleAt = -1;

    private final Handler main = new Handler(Looper.getMainLooper());
    /** Genau einer der beiden Wege ist in Betrieb, der andere ist null. */
    private ConnectIQ connectIQ;
    private LiveLink live;
    /** Weshalb trotz Einstellung Garmin Connect benutzt wird; sonst leer. */
    static String directProblem = "";
    private Writer csv;
    private Settings settings;
    private BeatPlayer player;
    private Speaker speaker;
    private PowerManager.WakeLock wakeLock;
    private boolean finishing;
    private boolean greet;
    /** Stumm, weil Kopfhörer fehlen; endet von selbst, sobald welche verbunden sind. */
    private boolean mutedWithoutHeadphones;
    private boolean connected;
    private final AutoStart autoStart = new AutoStart();
    private final Runnable finish =
            () -> endSession(Lang.tr("Lauf auf der Uhr beendet, Aufzeichnung gespeichert", "Run on the watch finished, recording saved"));
    /** Nummer des nächsten Abrufs von der Uhr, -1 = keiner geplant. */
    private int fetchAttempt = -1;
    /** Nach einem Lauf muss etwas Neues auf der Uhr liegen, sonst genügt ein gelungener Abruf. */
    private boolean fetchExpectsRun;
    private PowerManager.WakeLock fetchLock;
    private final Runnable fetch = this::fetchFromWatch;
    private PaceController.Cue pendingCue = PaceController.Cue.NONE;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            speechReady = speaker.ready();
            if (greet && speechReady) {
                greet = false;
                say(Lang.tr("Lauf erkannt. Takt läuft.", "Run detected. The beat is on."));
            }
            long now = SystemClock.elapsedRealtime();
            run.onTick(now);
            if (!run.paused() && !finishing) {
                announce(controller.onTick(now));
            }
            finishIfEnded();
            updatePlayer();
            main.postDelayed(this, 1000);
        }
    };
    private final Runnable reconnect = new Runnable() {
        @Override
        public void run() {
            if (!connected && live == null) {
                disconnect();
                connect();
            }
            main.postDelayed(this, RECONNECT_EVERY_MS);
        }
    };
    /** Ohne Kopfhörer soll der Takt nicht plötzlich aus dem Lautsprecher kommen. */
    private final BroadcastReceiver headphonesGone = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (running && !muted) {
                muted = true;
                mutedWithoutHeadphones = true;
                updatePlayer();
            }
        }
    };
    private final AudioDeviceCallback headphonesBack = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            if (running && mutedWithoutHeadphones && headphonesConnected()) {
                setMuted(false);
            }
        }
    };

    /** Das Datenfeld ist geöffnet; vermutlich geht es gleich los. Ein Abruf würde die Live-Daten unterbrechen. */
    static boolean receiving() {
        return lastSampleAt >= 0 && SystemClock.elapsedRealtime() - lastSampleAt < 10_000;
    }

    static boolean alive() {
        return instance != null;
    }

    /** Übernimmt geändertes Tempo oder geänderte Schrittfrequenz sofort. */
    static void applyPaceSettings() {
        if (running) {
            controller.configure(SystemClock.elapsedRealtime(),
                    instance.settings.targetSpeed(), instance.settings.usualCadence());
            instance.updatePlayer();
        }
    }

    static void applyVolume() {
        if (running) {
            instance.player.setVolume(instance.settings.volume() / 100f);
        }
    }

    static void setMuted(boolean value) {
        if (running) {
            muted = value;
            instance.mutedWithoutHeadphones = false;
            instance.updatePlayer();
        }
    }

    /** Meldungen und Benachrichtigung neu schreiben. Ein laufender Lauf bleibt ungestört, dort kommt der Status ohnehin jede Sekunde neu. */
    static void languageChanged() {
        if (instance == null) {
            status = Lang.tr("Gestoppt", "Stopped");
            return;
        }
        instance.goForeground();
        if (!running && !WatchFetcher.getBusy()) {
            applyConnection();
        }
    }

    /** Nach dem Umschalten zwischen direkter Verbindung und Garmin Connect. */
    static void applyConnection() {
        directProblem = "";
        if (instance != null) {
            instance.disconnect();
            instance.connect();
        }
    }

    /** Stopp von Hand. Bei automatischem Start bleibt der Dienst in Bereitschaft. */
    static void stopByUser() {
        if (running) {
            instance.autoStart.onManualStop();
            instance.endSession(Lang.tr("Gestoppt", "Stopped"));
        }
    }

    /** Beendet die Bereitschaft; eine laufende Aufzeichnung bleibt bestehen. */
    static void leaveStandby() {
        if (instance != null && !running) {
            status = Lang.tr("Gestoppt", "Stopped");
            instance.stopSelf();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        settings = new Settings(this);
        if (!goForeground()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (instance == null) {
            instance = this;
            directProblem = "";
            registerReceiver(headphonesGone, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            getSystemService(AudioManager.class).registerAudioDeviceCallback(headphonesBack, main);
            connect();
            main.postDelayed(reconnect, RECONNECT_EVERY_MS);
        }
        // Ohne Intent hat Android den Dienst nach einem Abbruch selbst neu gestartet.
        if (intent != null && ACTION_START.equals(intent.getAction())) {
            beginSession(false);
        } else if (!running && !settings.autoStart()) {
            stopSelf();
        }
        return settings.autoStart() ? START_STICKY : START_NOT_STICKY;
    }

    private boolean goForeground() {
        try {
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    | ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            return true;
        } catch (RuntimeException e) {
            // Android kann den Neustart aus dem Hintergrund verbieten.
            Log.e(TAG, "Vordergrunddienst nicht erlaubt", e);
            status = Lang.tr("Android hat den Start im Hintergrund verhindert. Bitte App öffnen.", "Android prevented the start in the background. Please open the app.");
            return false;
        }
    }

    private void beginSession(boolean automatic) {
        if (running) {
            return;
        }
        stopFetching();
        WatchFetcher.cancel();
        long now = SystemClock.elapsedRealtime();
        running = true;
        finishing = false;
        greet = automatic;
        storageError = "";
        latest = null;
        lastCue = "";
        pendingCue = PaceController.Cue.NONE;
        stats = new LinkStats();
        run = new RunTracker();
        controller = new PaceController(now, settings.targetSpeed(), settings.usualCadence());
        mutedWithoutHeadphones = automatic && !headphonesConnected();
        muted = mutedWithoutHeadphones;

        wakeLock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lauftakt:takt");
        wakeLock.acquire(6 * 60 * 60 * 1000L);
        openCsv();
        speaker = new Speaker(this);
        player = new BeatPlayer(controller.beat(), settings.volume() / 100f);
        updatePlayer();
        player.start();
        main.post(tick);
        goForeground();
    }

    private void endSession(String result) {
        if (!running) {
            return;
        }
        running = false;
        main.removeCallbacks(tick);
        main.removeCallbacks(finish);
        player.stop();
        speaker.shutdown();
        closeCsv();
        StreakWidget.refresh(this);
        ServerSync.request(this);
        if (wakeLock.isHeld()) {
            wakeLock.release();
        }
        status = result;
        if (instance == this && run.ended() && settings.watchFetch()) {
            planFetch(true);
        }
        if (settings.autoStart()) {
            status += Lang.tr("\nBereit, wartet auf den nächsten Lauf", "\nReady, waiting for the next run");
            goForeground();
        } else if (fetchAttempt >= 0) {
            goForeground();
        } else {
            stopSelf();
        }
    }

    private void planFetch(boolean expectsRun) {
        stopFetching();
        fetchExpectsRun = expectsRun;
        fetchAttempt = 0;
        fetchLock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lauftakt:abruf");
        fetchLock.setReferenceCounted(false);
        // Hält das Handy bis zum ersten Versuch wach, die späteren dürfen sich verschieben.
        fetchLock.acquire(2 * FETCH_AFTER_MS[0]);
        main.postDelayed(fetch, FETCH_AFTER_MS[0]);
    }

    private void fetchFromWatch() {
        if (receiving()) {
            main.postDelayed(fetch, FETCH_AFTER_MS[1]);
            return;
        }
        fetchLock.acquire(5 * 60_000L);
        WatchFetcher.start(this, settings.watchFetchSince(), outcome -> {
            if (fetchAttempt < 0) {
                return; // abgebrochen
            }
            fetchLock.release();
            boolean done = !settings.watchFetch() || outcome == WatchFetcher.Outcome.NEW
                    || outcome == WatchFetcher.Outcome.NOTHING && !fetchExpectsRun;
            fetchAttempt++;
            if (!done && fetchAttempt < FETCH_AFTER_MS.length) {
                main.postDelayed(fetch, FETCH_AFTER_MS[fetchAttempt]);
                return;
            }
            fetchAttempt = -1;
            if (!running && !settings.autoStart()) {
                stopSelf();
            }
        });
    }

    private void stopFetching() {
        if (fetchAttempt < 0) {
            return;
        }
        fetchAttempt = -1;
        main.removeCallbacks(fetch);
        WatchFetcher.cancel();
        fetchLock.release();
    }

    /** Die Uhr ist wieder in Reichweite, vielleicht mit einem Lauf ohne Handy. */
    private void onDeviceStatus(IQDevice.IQDeviceStatus deviceStatus) {
        if (instance == this && !running && deviceStatus == IQDevice.IQDeviceStatus.CONNECTED
                && fetchAttempt < 0 && settings.watchFetch() && WatchFetcher.due()) {
            planFetch(false);
        }
    }

    private boolean headphonesConnected() {
        for (AudioDeviceInfo device : getSystemService(AudioManager.class)
                .getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            switch (device.getType()) {
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
                case AudioDeviceInfo.TYPE_BLE_HEADSET:
                case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                case AudioDeviceInfo.TYPE_USB_HEADSET:
                case AudioDeviceInfo.TYPE_HEARING_AID:
                    return true;
                default:
                    break;
            }
        }
        return false;
    }

    private void updatePlayer() {
        player.update(controller.beat(), beatAudible());
    }

    private boolean beatAudible() {
        return controller.beatOn() && !muted && !run.paused() && !run.ended();
    }

    /** Beendet alles, sobald der Lauf auf der Uhr gespeichert oder verworfen wurde. */
    private void finishIfEnded() {
        if (!run.ended() || finishing) {
            return;
        }
        finishing = true;
        say(Lang.tr("Lauf beendet.", "Run finished."));
        // Zeit für die Ansage lassen, bevor die Aufzeichnung endet.
        main.postDelayed(finish, 4000);
    }

    private void announce(PaceController.Cue cue) {
        String text = switch (cue) {
            case NONE -> "";
            case FOLLOW_BEAT -> Lang.tr("Etwas langsamer. Folge dem Takt.", "A little slower. Follow the beat.");
            case SHORTER_STEPS -> Lang.tr("Etwas langsamer. Kürzere Schritte.", "A little slower. Shorter steps.");
            case FASTER -> Lang.tr("Etwas schneller.", "A little faster.");
            case ON_TARGET -> Lang.tr("Tempo passt.", "On pace.");
            case NO_DATA -> Lang.tr("Keine Daten von der Uhr.", "No data from the watch.");
        };
        if (text.isEmpty()) {
            return;
        }
        pendingCue = cue;
        say(text);
    }

    private void say(String text) {
        lastCue = text;
        if (settings.speech() && !muted) {
            speaker.say(text);
        }
    }

    private void connect() {
        connected = false;
        if (settings.liveDirect() && directProblem.isEmpty()) {
            live = new LiveLink(this, WATCH_APP_ID, new LiveListener());
            live.start();
        } else {
            status = Lang.tr("Verbinde mit Garmin Connect …", "Connecting to Garmin Connect …");
            connectGarmin();
        }
    }

    private final class LiveListener implements LiveLink.Listener {
        @Override
        public void onStatus(String text) {
            status = text + (running ? "" : Lang.tr("\nBereit, wartet auf den nächsten Lauf", "\nReady, waiting for the next run"));
        }

        @Override
        public void onConnected(boolean returned) {
            if (returned) {
                onDeviceStatus(IQDevice.IQDeviceStatus.CONNECTED);
            }
        }

        @Override
        public void onMessage(List<?> message, long arrivalMs) {
            WatchService.this.onMessage(message, arrivalMs);
        }

        @Override
        public void onUnavailable(String reason) {
            // Nicht aus dem Rückruf heraus abbauen, der gerade läuft.
            main.post(() -> {
                if (instance == WatchService.this && live != null) {
                    directProblem = reason;
                    disconnect();
                    connect();
                }
            });
        }
    }

    private void connectGarmin() {
        connectIQ = ConnectIQ.getInstance(this, ConnectIQ.IQConnectType.WIRELESS);
        connectIQ.initialize(this, false, new ConnectIQ.ConnectIQListener() {
            @Override
            public void onSdkReady() {
                main.post(WatchService.this::registerDevices);
            }

            @Override
            public void onInitializeError(ConnectIQ.IQSdkErrorStatus error) {
                main.post(() -> {
                    connected = false;
                    if (connectIQ == null) {
                        return;
                    }
                    status = Lang.tr("Garmin Connect nicht bereit: ", "Garmin Connect not ready: ") + error.name();
                });
            }

            @Override
            public void onSdkShutDown() {
                main.post(() -> {
                    connected = false;
                    if (instance == WatchService.this && connectIQ != null) {
                        status = Lang.tr("Verbindung zu Garmin Connect beendet, wird neu aufgebaut", "Connection to Garmin Connect ended, reconnecting");
                    }
                });
            }
        });
    }

    private void disconnect() {
        if (live != null) {
            live.stop();
            live = null;
        }
        if (connectIQ == null) {
            return;
        }
        try {
            connectIQ.shutdown(this);
        } catch (Exception e) {
            Log.w(TAG, "SDK war bereits beendet", e);
        }
        connectIQ = null;
    }

    private void registerDevices() {
        if (instance != this || connectIQ == null) {
            return;
        }
        try {
            List<IQDevice> devices = connectIQ.getKnownDevices();
            if (devices == null || devices.isEmpty()) {
                status = Lang.tr("Keine Uhr in Garmin Connect gefunden", "No watch found in Garmin Connect");
                return;
            }
            StringBuilder names = new StringBuilder();
            for (IQDevice device : devices) {
                connectIQ.registerForAppEvents(device, new IQApp(WATCH_APP_ID),
                        (d, app, message, messageStatus) -> {
                            long arrival = SystemClock.elapsedRealtime();
                            main.post(() -> onMessage(message, messageStatus, arrival));
                        });
                connectIQ.registerForDeviceEvents(device,
                        (d, deviceStatus) -> main.post(() -> onDeviceStatus(deviceStatus)));
                names.append(names.length() > 0 ? ", " : "").append(device.getFriendlyName())
                        .append(" (").append(describe(connectIQ.getDeviceStatus(device))).append(")");
            }
            connected = true;
            status = (running ? Lang.tr("Warte auf Daten von ", "Waiting for data from ") : Lang.tr("Bereit, wartet auf Lauf mit ", "Ready, waiting for a run with ")) + names;
        } catch (Exception e) {
            Log.e(TAG, "Registrierung fehlgeschlagen", e);
            status = Lang.tr("Fehler: ", "Error: ") + e;
        }
    }

    private static String describe(IQDevice.IQDeviceStatus deviceStatus) {
        return switch (deviceStatus) {
            case CONNECTED -> Lang.tr("verbunden", "connected");
            case NOT_CONNECTED -> Lang.tr("nicht verbunden", "not connected");
            case NOT_PAIRED -> Lang.tr("nicht gekoppelt", "not paired");
            default -> Lang.tr("Status unbekannt", "status unknown");
        };
    }

    private void onMessage(List<Object> message, ConnectIQ.IQMessageStatus messageStatus, long arrival) {
        if (instance != this || connectIQ == null) {
            return;
        }
        if (messageStatus != ConnectIQ.IQMessageStatus.SUCCESS) {
            status = Lang.tr("Empfangsfehler: ", "Receiving failed: ") + messageStatus;
            return;
        }
        onMessage(message, arrival);
    }

    private void onMessage(List<?> message, long arrival) {
        WatchSample s = WatchSample.parse(message);
        if (s == null) {
            Log.w(TAG, "Unbekannte Nachricht: " + message);
            status = Lang.tr("Unbekannte Nachricht: ", "Unknown message: ") + message;
            return;
        }
        lastSampleAt = arrival;
        boolean runStarted = autoStart.onSample(arrival, s.seq(), s.timerState());
        if (!running) {
            if (!runStarted || !settings.autoStart()) {
                // Nur für die Anzeige der Messwerte; aufgezeichnet wird nichts.
                if (arrival - stats.lastArrivalMs > 60_000) {
                    stats = new LinkStats();
                }
                stats.add(s, arrival);
                latest = s;
                return;
            }
            beginSession(true);
        }
        stats.add(s, arrival);
        latest = s;
        status = live != null ? Lang.tr("Empfange Daten direkt von der Uhr", "Receiving data directly from the watch") : Lang.tr("Empfange Daten", "Receiving data");
        run.onSample(arrival, s.timerState());
        if (!run.paused() && !run.ended()) {
            announce(controller.onSample(arrival, s.speedMmPerS() / 1000.0, s.cadence()));
        }
        finishIfEnded();
        updatePlayer();
        double smooth = controller.smoothSpeed();
        writeLine(System.currentTimeMillis() + "," + arrival + "," + s.seq() + "," + s.watchTimerMs()
                + "," + s.speedMmPerS() + "," + s.cadence() + "," + s.distanceM() + "," + s.timerState()
                + "," + s.lastAckMs() + "," + s.errors() + "," + s.skipped() + "," + stats.extraDelayMs
                + "," + Math.round(settings.targetSpeed() * 1000)
                + "," + (Double.isNaN(smooth) ? "" : Math.round(smooth * 1000))
                + "," + String.format(Locale.ROOT, "%.1f", controller.beat())
                + "," + (beatAudible() ? 1 : 0)
                + "," + (pendingCue == PaceController.Cue.NONE ? "" : pendingCue)
                + "," + (s.heartRate() > 0 ? s.heartRate() : "")
                + "," + (s.extras() == null ? WatchSample.Extras.CSV_EMPTY : s.extras().csv()));
        pendingCue = PaceController.Cue.NONE;
    }

    /** Die Läufe bleiben in der App; nach außen gelangen sie nur über den Export im Verlauf. */
    private void openCsv() {
        String name = "lauftakt_"
                + new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(new Date()) + ".csv";
        File directory = RunRepository.directory(this);
        directory.mkdirs();
        try {
            csv = new OutputStreamWriter(new FileOutputStream(new File(directory, name)), StandardCharsets.UTF_8);
            recording = name;
            writeLine("wall_ms,arrival_ms,seq,watch_timer_ms,speed_mm_s,cadence_raw,distance_m,"
                    + "timer_state,last_ack_ms,errors,skipped,extra_delay_ms,"
                    + "target_mm_s,smooth_mm_s,beat,beat_on,cue,heart_rate," + WatchSample.Extras.CSV_HEADER);
        } catch (IOException e) {
            Log.e(TAG, "CSV", e);
            storageError = Lang.tr("Lauf wird nicht gespeichert: ", "The run is not being saved: ") + e.getMessage();
        }
    }

    private void writeLine(String line) {
        if (csv == null) {
            return;
        }
        try {
            csv.write(line + "\n");
            csv.flush();
        } catch (IOException e) {
            Log.e(TAG, "CSV", e);
            storageError = Lang.tr("Lauf wird nicht weiter gespeichert: ", "The run is no longer being saved: ") + e.getMessage();
            csv = null;
        }
    }

    private Notification notification() {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, Lang.tr("Verbindung zur Uhr", "Connection to the watch"), NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_run)
                .setContentTitle(running ? Lang.tr("Lauftakt läuft", "Lauftakt is running") : fetchAttempt >= 0 ? Lang.tr("Lauf wird von der Uhr geholt", "Fetching run from the watch") : Lang.tr("Lauftakt bereit", "Lauftakt is ready"))
                .setContentText(running ? Lang.tr("Takt und Aufzeichnung aktiv", "Beat and recording active")
                        : !settings.autoStart() ? Lang.tr("Dauert nur einen Moment", "Only takes a moment") : Lang.tr("Startet mit dem Lauf auf der Uhr", "Starts with the run on the watch"))
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }

    private void closeCsv() {
        recording = "";
        if (csv == null) {
            return;
        }
        try {
            csv.close();
        } catch (IOException e) {
            Log.e(TAG, "CSV", e);
        }
        csv = null;
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
            endSession(Lang.tr("Gestoppt", "Stopped"));
            stopFetching();
            main.removeCallbacks(reconnect);
            unregisterReceiver(headphonesGone);
            getSystemService(AudioManager.class).unregisterAudioDeviceCallback(headphonesBack);
            disconnect();
        }
        super.onDestroy();
    }
}
