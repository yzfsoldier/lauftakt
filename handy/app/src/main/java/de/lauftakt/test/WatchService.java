package de.lauftakt.test;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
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

/** Empfängt die Daten der Uhr auch bei ausgeschaltetem Bildschirm und schreibt sie als CSV. */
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

    private final Handler main = new Handler(Looper.getMainLooper());
    private ConnectIQ connectIQ;
    private Writer csv;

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

        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        openCsv();
        connect();
        return START_NOT_STICKY;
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
        writeLine(System.currentTimeMillis() + "," + arrival + "," + s.seq() + "," + s.watchTimerMs()
                + "," + s.speedMmPerS() + "," + s.cadence() + "," + s.distanceM() + "," + s.timerState()
                + "," + s.lastAckMs() + "," + s.errors() + "," + s.skipped() + "," + stats.extraDelayMs);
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
                    + "timer_state,last_ack_ms,errors,skipped,extra_delay_ms");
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
                .setContentTitle("Lauftakt Test läuft")
                .setContentText("Empfängt Daten der Uhr")
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        running = false;
        status = "Gestoppt";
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
