package de.lauftakt.test;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;

import com.garmin.android.connectiq.ConnectIQ;
import com.garmin.android.connectiq.IQApp;
import com.garmin.android.connectiq.IQDevice;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Empfängt die Daten der Uhr, spielt den Takt, sagt Korrekturen an und schreibt alles als CSV. */
public class WatchService extends Service {
    /** Muss mit der id in uhr/manifest.xml übereinstimmen. */
    private static final String WATCH_APP_ID = "42fd7e57e7f450cab9ea7319fb5af5af";
    private static final String TAG = "Lauftakt";
    private static final String CHANNEL = "link";

    /** Zustand für die Anzeige; wird nur auf dem Main-Thread gelesen und geschrieben. */
    static boolean running;
    static String status = "Gestoppt";
    static String fileName = "";
    static WatchSample latest;
    static LinkStats stats = new LinkStats();
    static PaceController controller;
    static String lastCue = "";
    static boolean muted;
    static boolean speechReady;
    static RunTracker run = new RunTracker();
    private static WatchService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private ConnectIQ connectIQ;
    private Writer csv;
    private Settings settings;
    private BeatPlayer player;
    private Speaker speaker;
    private PowerManager.WakeLock wakeLock;
    private boolean finishing;
    private final Runnable finish = this::stopSelf;
    private PaceController.Cue pendingCue = PaceController.Cue.NONE;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            speechReady = speaker.ready();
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
    /** Ohne Kopfhörer soll der Takt nicht plötzlich aus dem Lautsprecher kommen. */
    private final BroadcastReceiver headphonesGone = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            setMuted(true);
        }
    };

    /** Übernimmt geändertes Tempo oder geänderte Schrittfrequenz sofort. */
    static void applyPaceSettings() {
        if (instance != null) {
            controller.configure(SystemClock.elapsedRealtime(),
                    instance.settings.targetSpeed(), instance.settings.usualCadence());
            instance.updatePlayer();
        }
    }

    static void applyVolume() {
        if (instance != null) {
            instance.player.setVolume(instance.settings.volume() / 100f);
        }
    }

    static void setMuted(boolean value) {
        muted = value;
        if (instance != null) {
            instance.updatePlayer();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (running) {
            return START_NOT_STICKY;
        }
        running = true;
        status = "Verbinde mit Garmin Connect …";
        fileName = "";
        latest = null;
        stats = new LinkStats();
        run = new RunTracker();

        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                | ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        openCsv();
        startBeat();
        connect();
        return START_NOT_STICKY;
    }

    private void startBeat() {
        settings = new Settings(this);
        controller = new PaceController(SystemClock.elapsedRealtime(),
                settings.targetSpeed(), settings.usualCadence());
        lastCue = "";
        muted = false;
        speaker = new Speaker(this);
        player = new BeatPlayer(controller.beat(), settings.volume() / 100f);
        instance = this;
        updatePlayer();
        player.start();
        registerReceiver(headphonesGone, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        wakeLock = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lauftakt:takt");
        wakeLock.acquire(6 * 60 * 60 * 1000L);
        main.post(tick);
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
        lastCue = "Lauf beendet.";
        if (settings.speech() && !muted) {
            speaker.say(lastCue);
        }
        // Zeit für die Ansage lassen, bevor der Dienst endet.
        main.postDelayed(finish, 4000);
    }

    private void announce(PaceController.Cue cue) {
        String text = switch (cue) {
            case NONE -> "";
            case FOLLOW_BEAT -> "Etwas langsamer. Folge dem Takt.";
            case SHORTER_STEPS -> "Etwas langsamer. Kürzere Schritte.";
            case FASTER -> "Etwas schneller.";
            case ON_TARGET -> "Tempo passt.";
            case NO_DATA -> "Keine Daten von der Uhr.";
        };
        if (text.isEmpty()) {
            return;
        }
        pendingCue = cue;
        lastCue = text;
        if (settings.speech() && !muted) {
            speaker.say(text);
        }
    }

    private void connect() {
        connectIQ = ConnectIQ.getInstance(this, ConnectIQ.IQConnectType.WIRELESS);
        connectIQ.initialize(this, false, new ConnectIQ.ConnectIQListener() {
            @Override
            public void onSdkReady() {
                main.post(WatchService.this::registerDevices);
            }

            @Override
            public void onInitializeError(ConnectIQ.IQSdkErrorStatus error) {
                main.post(() -> status = "Garmin Connect nicht bereit: " + error.name());
            }

            @Override
            public void onSdkShutDown() {
                main.post(() -> {
                    if (running) {
                        status = "Verbindung zu Garmin Connect beendet";
                    }
                });
            }
        });
    }

    private void registerDevices() {
        if (!running) {
            return;
        }
        try {
            List<IQDevice> devices = connectIQ.getKnownDevices();
            if (devices == null || devices.isEmpty()) {
                status = "Keine Uhr in Garmin Connect gefunden";
                return;
            }
            StringBuilder names = new StringBuilder();
            for (IQDevice device : devices) {
                connectIQ.registerForAppEvents(device, new IQApp(WATCH_APP_ID),
                        (d, app, message, messageStatus) -> {
                            long arrival = SystemClock.elapsedRealtime();
                            main.post(() -> onMessage(message, messageStatus, arrival));
                        });
                names.append(names.length() > 0 ? ", " : "").append(device.getFriendlyName())
                        .append(" (").append(connectIQ.getDeviceStatus(device)).append(")");
            }
            status = "Warte auf Daten von " + names;
        } catch (Exception e) {
            Log.e(TAG, "Registrierung fehlgeschlagen", e);
            status = "Fehler: " + e;
        }
    }

    private void onMessage(List<Object> message, ConnectIQ.IQMessageStatus messageStatus, long arrival) {
        if (!running) {
            return;
        }
        if (messageStatus != ConnectIQ.IQMessageStatus.SUCCESS) {
            status = "Empfangsfehler: " + messageStatus;
            return;
        }
        WatchSample s = WatchSample.parse(message);
        if (s == null) {
            Log.w(TAG, "Unbekannte Nachricht: " + message);
            status = "Unbekannte Nachricht: " + message;
            return;
        }
        stats.add(s, arrival);
        latest = s;
        status = "Empfange Daten";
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
                + "," + (pendingCue == PaceController.Cue.NONE ? "" : pendingCue));
        pendingCue = PaceController.Cue.NONE;
    }

    private void openCsv() {
        String name = "lauftakt_"
                + new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(new Date()) + ".csv";
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, name);
        values.put(MediaStore.Downloads.MIME_TYPE, "text/csv");
        values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Lauftakt");
        try {
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                throw new IOException("Datei konnte nicht angelegt werden");
            }
            csv = new OutputStreamWriter(getContentResolver().openOutputStream(uri), StandardCharsets.UTF_8);
            fileName = "Download/Lauftakt/" + name;
            writeLine("wall_ms,arrival_ms,seq,watch_timer_ms,speed_mm_s,cadence_raw,distance_m,"
                    + "timer_state,last_ack_ms,errors,skipped,extra_delay_ms,"
                    + "target_mm_s,smooth_mm_s,beat,beat_on,cue");
        } catch (Exception e) {
            Log.e(TAG, "CSV", e);
            fileName = "Speichern nicht möglich: " + e.getMessage();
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
            fileName = "Schreibfehler: " + e.getMessage();
            csv = null;
        }
    }

    private Notification notification() {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Verbindung zur Uhr", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Lauftakt läuft")
                .setContentText("Takt und Aufzeichnung aktiv")
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        running = false;
        status = finishing ? "Lauf auf der Uhr beendet, Aufzeichnung gespeichert" : "Gestoppt";
        if (instance == this) {
            instance = null;
            main.removeCallbacks(tick);
            main.removeCallbacks(finish);
            unregisterReceiver(headphonesGone);
            player.stop();
            speaker.shutdown();
            if (wakeLock.isHeld()) {
                wakeLock.release();
            }
        }
        try {
            connectIQ.unregisterAllForEvents();
            connectIQ.shutdown(this);
        } catch (Exception e) {
            Log.w(TAG, "SDK war bereits beendet", e);
        }
        if (csv != null) {
            try {
                csv.close();
            } catch (IOException e) {
                Log.e(TAG, "CSV", e);
            }
        }
        super.onDestroy();
    }
}
