package de.lauftakt.test;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

public class MainActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            render();
            handler.postDelayed(this, 500);
        }
    };
    private TextView text;
    private Button button;
    private String lastCrash = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        lastCrash = CrashLog.take(this);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);

        text = new TextView(this);
        text.setTextSize(20);
        text.setTextIsSelectable(true);
        button = new Button(this);
        button.setOnClickListener(v -> toggle());

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(pad, pad, pad, pad);
        layout.addView(button);
        layout.addView(text);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(layout);
        setContentView(scroll);

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private void toggle() {
        Intent service = new Intent(this, WatchService.class);
        if (WatchService.running) {
            stopService(service);
        } else {
            startForegroundService(service);
        }
    }

    private void render() {
        button.setText(WatchService.running ? "Stopp" : "Start");
        StringBuilder sb = new StringBuilder(WatchService.status).append("\n");
        WatchSample s = WatchService.latest;
        LinkStats st = WatchService.stats;
        if (s != null) {
            double step = s.stepLengthM();
            sb.append("\nTempo: ").append(s.pace()).append(" min/km")
                    .append("\nSchrittfrequenz: ").append(s.cadence() < 0 ? "–" : s.cadence())
                    .append("\nSchrittlänge: ")
                    .append(Double.isNaN(step) ? "–" : String.format(Locale.GERMANY, "%.2f m", step))
                    .append("\n\nLetzte Nachricht vor: ")
                    .append(String.format(Locale.GERMANY, "%.1f s",
                            (SystemClock.elapsedRealtime() - st.lastArrivalMs) / 1000.0))
                    .append("\nEmpfangen: ").append(st.received)
                    .append("\nVerloren: ").append(st.lost)
                    .append("\nGrößte Lücke: ").append(st.maxGapMs).append(" ms")
                    .append("\nZusatzverzögerung: ").append(st.extraDelayMs)
                    .append(" ms (max. ").append(st.maxExtraDelayMs).append(")")
                    .append("\nBestätigung an Uhr nach: ").append(s.lastAckMs()).append(" ms")
                    .append("\nSendefehler: ").append(s.errors())
                    .append("\nÜbersprungene Sekunden: ").append(s.skipped()).append("\n");
        }
        if (!WatchService.fileName.isEmpty()) {
            sb.append("\nDatei: ").append(WatchService.fileName);
        }
        if (!lastCrash.isEmpty()) {
            sb.append("\n\nLetzter Absturz:\n").append(lastCrash);
        }
        text.setText(sb);
    }
}
