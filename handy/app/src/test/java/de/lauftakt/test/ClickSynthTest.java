package de.lauftakt.test;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class ClickSynthTest {
    private static final int RATE = 48_000;

    /** Beginn jedes Klicks: erster Ausschlag nach mindestens 100 ms Stille. */
    private static List<Integer> clicks(short[] audio) {
        List<Integer> starts = new ArrayList<>();
        int silent = RATE;
        for (int i = 0; i < audio.length; i++) {
            if (audio[i] != 0) {
                if (silent > RATE / 10) {
                    starts.add(i);
                }
                silent = 0;
            } else {
                silent++;
            }
        }
        return starts;
    }

    private static short[] render(ClickSynth synth, int seconds, double bpm, float volume, boolean on) {
        short[] all = new short[RATE * seconds];
        short[] block = new short[960];
        for (int i = 0; i < all.length; i += block.length) {
            synth.render(block, bpm, volume, on);
            System.arraycopy(block, 0, all, i, block.length);
        }
        return all;
    }

    @Test public void keepsExactTempoAcrossBuffers() {
        List<Integer> c = clicks(render(new ClickSynth(RATE), 60, 162.5, 1f, true));
        assertEquals(163, c.size());
        double interval = (c.get(162) - c.get(0)) / 162.0;
        assertEquals(RATE * 60 / 162.5, interval, 0.05);
    }

    @Test public void isSilentWhenOff() {
        assertTrue(clicks(render(new ClickSynth(RATE), 2, 160, 1f, false)).isEmpty());
    }

    @Test public void volumeScalesWithoutClipping() {
        int peak = 0;
        for (short s : render(new ClickSynth(RATE), 2, 160, 0.5f, true)) {
            peak = Math.max(peak, Math.abs(s));
        }
        assertTrue("Spitze " + peak, peak > 8_000 && peak <= 16_384);
    }
}
