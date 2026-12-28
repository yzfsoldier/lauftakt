package de.lauftakt.test;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Gravity;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;
import java.util.function.IntConsumer;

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
    private Button mute;
    private TextView pace;
    private TextView cadence;
    private Settings settings;
    private String lastCrash = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        lastCrash = CrashLog.take(this);
        settings = new Settings(this);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);

        text = new TextView(this);
        text.setTextSize(18);
        text.setTextIsSelectable(true);
        button = new Button(this);
        button.setOnClickListener(v -> toggle());

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(pad, pad, pad, pad);
        pace = label();
        cadence = label();
        layout.addView(stepper(pace, delta -> settings.changePace(5 * delta)));
        layout.addView(stepper(cadence, settings::changeCadence));

        TextView volumeLabel = new TextView(this);
        volumeLabel.setText("Lautstärke des Takts");
        layout.addView(volumeLabel);
        SeekBar volume = new SeekBar(this);
        volume.setMax(100);
        volume.setProgress(settings.volume());
        volume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                settings.setVolume(value);
                WatchService.applyVolume();
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {}

            @Override
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        layout.addView(volume);

        CheckBox speech = new CheckBox(this);
        speech.setText("Ansagen");
        speech.setChecked(settings.speech());
        speech.setOnCheckedChangeListener((v, checked) -> settings.setSpeech(checked));
        layout.addView(speech);

        CheckBox autoStart = new CheckBox(this);
        autoStart.setText("Automatisch mit dem Lauf auf der Uhr starten");
        autoStart.setChecked(settings.autoStart());
        autoStart.setOnCheckedChangeListener((v, checked) -> {
            settings.setAutoStart(checked);
            if (checked) {
                startService(WatchService.ACTION_STANDBY);
            } else {
                WatchService.leaveStandby();
            }
            render();
        });
        layout.addView(autoStart);

        mute = new Button(this);
        mute.setOnClickListener(v -> {
            WatchService.setMuted(!WatchService.muted);
            render();
        });
        layout.addView(button);
        layout.addView(mute);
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
        // Nach einem Neustart des Handys genügt es, die App einmal zu öffnen.
        if (settings.autoStart() && !WatchService.alive()) {
            startService(WatchService.ACTION_STANDBY);
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private TextView label() {
        TextView view = new TextView(this);
        view.setTextSize(20);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    /** Zeile mit − Wert +. */
    private LinearLayout stepper(TextView value, IntConsumer change) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(stepButton("−", "verringern", () -> change.accept(-1)));
        row.addView(value, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row.addView(stepButton("+", "erhöhen", () -> change.accept(1)));
        return row;
    }

    private Button stepButton(String sign, String description, Runnable action) {
        Button b = new Button(this);
        b.setText(sign);
        b.setContentDescription(description);
        b.setOnClickListener(v -> {
            action.run();
            WatchService.applyPaceSettings();
            render();
        });
        return b;
    }

    private void toggle() {
        if (WatchService.running) {
            WatchService.stopByUser();
        } else {
            startService(WatchService.ACTION_START);
        }
        render();
    }

    private void startService(String action) {
        startForegroundService(new Intent(this, WatchService.class).setAction(action));
    }

    private void render() {
        button.setText(WatchService.running ? "Stopp" : "Start");
        mute.setEnabled(WatchService.running);
        mute.setText(WatchService.muted ? "Ton einschalten" : "Ton stummschalten");
        pace.setText("Zieltempo\n" + Settings.formatPace(settings.paceSeconds()) + " min/km");
        cadence.setText("Gewohnte Schritte/min\n" + settings.usualCadence());
        StringBuilder sb = new StringBuilder(WatchService.status).append("\n");
        WatchSample s = WatchService.latest;
        LinkStats st = WatchService.stats;
        PaceController c = WatchService.controller;
        if (WatchService.running && c != null) {
            double smooth = c.smoothSpeed();
            sb.append(String.format(Locale.GERMANY, "\nTakt: %.0f/min", c.beat()))
                    .append(WatchService.muted ? " (stumm)" : WatchService.run.paused()
                            ? " (Uhr angehalten)" : c.beatOn() ? "" : " (Pause, bis du läufst)")
                    .append("\nTempo, 20 s geglättet: ")
                    .append(Double.isNaN(smooth) ? "–" : Settings.formatPace(1000 / smooth));
            if (!WatchService.lastCue.isEmpty()) {
                sb.append("\nLetzte Ansage: ").append(WatchService.lastCue);
            }
            if (!WatchService.speechReady) {
                sb.append("\nKeine deutsche Sprachausgabe verfügbar");
            }
            sb.append("\n");
        }
        if (settings.autoStart() && !getSystemService(PowerManager.class)
                .isIgnoringBatteryOptimizations(getPackageName())) {
            sb.append("\nTipp: Für zuverlässiges automatisches Starten in den App-Einstellungen "
                    + "den Akkuverbrauch auf „Nicht eingeschränkt“ stellen.\n");
        }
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
