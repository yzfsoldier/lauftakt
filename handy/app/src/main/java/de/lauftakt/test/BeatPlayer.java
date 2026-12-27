package de.lauftakt.test;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.util.Log;

/**
 * Spielt den Takt. Fordert bewusst keinen Audiofokus an, damit die Musik weiterläuft und
 * Android beides mischt.
 */
final class BeatPlayer {
    private static final int SAMPLE_RATE = 48_000;
    private static final int BLOCK = SAMPLE_RATE / 50; // 20 ms

    private final Thread thread = new Thread(this::loop, "Takt");
    private volatile boolean active = true;
    private volatile boolean on;
    private volatile double beatsPerMinute;
    private volatile float volume;

    BeatPlayer(double beatsPerMinute, float volume) {
        this.beatsPerMinute = beatsPerMinute;
        this.volume = volume;
    }

    void start() {
        thread.start();
    }

    void update(double beatsPerMinute, boolean on) {
        this.beatsPerMinute = beatsPerMinute;
        this.on = on;
    }

    void setVolume(float volume) {
        this.volume = volume;
    }

    void stop() {
        active = false;
    }

    private void loop() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
        AudioTrack track = null;
        try {
            AudioFormat format = new AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build();
            int minimum = AudioTrack.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build())
                    .setAudioFormat(format)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    // Etwa 200 ms Reserve gegen Aussetzer bei ausgeschaltetem Bildschirm.
                    .setBufferSizeInBytes(Math.max(minimum * 2, SAMPLE_RATE * 2 / 5))
                    .build();
            track.play();
            ClickSynth synth = new ClickSynth(SAMPLE_RATE);
            short[] block = new short[BLOCK];
            while (active) {
                synth.render(block, beatsPerMinute, volume, on);
                int written = track.write(block, 0, block.length);
                if (written < 0) {
                    Log.e("Lauftakt", "Tonausgabe: Fehler " + written);
                    return;
                }
            }
        } catch (RuntimeException e) {
            Log.e("Lauftakt", "Tonausgabe", e);
        } finally {
            if (track != null) {
                track.release();
            }
        }
    }
}
