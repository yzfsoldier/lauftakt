package de.lauftakt.test;

import static org.junit.Assert.*;

import org.junit.Test;

public class AutoStartTest {
    private final AutoStart a = new AutoStart();
    private long now = 1_000;
    private int seq;

    private boolean sample(int state) {
        now += 1000;
        return a.onSample(now, ++seq, state);
    }

    @Test public void startsWithTheRunNotBefore() {
        assertFalse(sample(0));
        assertFalse(sample(0));
        assertTrue(sample(3));
    }

    @Test public void joinsRunAlreadyInProgress() {
        seq = 500;
        assertTrue(sample(3));
    }

    @Test public void manualStopWaitsForNextRun() {
        sample(3);
        a.onManualStop();
        assertFalse(sample(3));
        assertFalse(sample(1));
        assertFalse("Weiterlaufen nach Pause ist kein neuer Lauf", sample(3));
        assertFalse(sample(0));
        assertTrue(sample(3));
    }

    @Test public void reloadedDataFieldCountsAsNewRun() {
        seq = 800;
        sample(3);
        a.onManualStop();
        seq = 0;
        assertTrue(sample(3));
    }

    @Test public void longSilenceCountsAsNewRun() {
        sample(3);
        a.onManualStop();
        now += 60_000;
        assertFalse(sample(3));
        now += 5 * 60_000;
        assertTrue(sample(3));
    }

    @Test public void manualStopAfterEndDoesNotBlockNextRun() {
        sample(3);
        sample(0);
        a.onManualStop();
        assertTrue(sample(3));
    }
}
