package de.lauftakt.test;

import static org.junit.Assert.*;

import org.junit.Test;

public class RunTrackerTest {
    private final RunTracker t = new RunTracker();
    private long now = 1_000;

    private void samples(int count, int state) {
        for (int i = 0; i < count; i++) {
            now += 1000;
            t.onSample(now, state);
            t.onTick(now);
        }
    }

    @Test public void waitingBeforeStartIsNotTheEnd() {
        samples(300, 0);
        assertFalse(t.ended());
        assertFalse(t.paused());
    }

    /** Ablauf vom 28.12.2026: laufen, 50 s Pause, laufen, stoppen, speichern. */
    @Test public void pauseContinuesAndSavingEnds() {
        samples(185, 3);
        samples(50, 1);
        assertTrue(t.paused());
        assertFalse(t.ended());
        samples(1590, 3);
        assertFalse(t.paused());
        samples(9, 1);
        assertFalse(t.ended());
        samples(1, 0);
        assertTrue(t.ended());
    }

    @Test public void longPauseDoesNotEnd() {
        samples(10, 3);
        samples(1800, 1);
        assertFalse(t.ended());
    }

    @Test public void silenceAfterStopEnds() {
        samples(10, 3);
        samples(2, 1);
        t.onTick(now + 59_000);
        assertFalse(t.ended());
        t.onTick(now + 60_000);
        assertTrue(t.ended());
    }

    @Test public void silenceWhileRunningOrAutoPausedDoesNotEnd() {
        samples(10, 3);
        t.onTick(now + 600_000);
        assertFalse(t.ended());
        samples(1, 2);
        t.onTick(now + 600_000);
        assertFalse(t.ended());
    }
}
