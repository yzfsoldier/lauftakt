package de.lauftakt.test;

/**
 * Entscheidet in Bereitschaft, ob gerade ein neuer Lauf begonnen hat. Wer die App während eines
 * Laufs von Hand stoppt, soll sie nicht sofort wiederhaben: Dann zählt erst der nächste Lauf.
 */
final class AutoStart {
    private static final int OFF = 0;
    private static final int ON = 3;
    /** Nach so langer Funkstille gehört die nächste Nachricht zu einem neuen Lauf. */
    private static final long NEW_RUN_AFTER_MS = 5 * 60_000;

    private boolean armed = true;
    private int lastState = OFF;
    private int lastSeq;
    private long lastDataAt = -1;

    /** Mit jeder Nachricht aufrufen, auch während der Aufzeichnung. */
    boolean onSample(long now, int seq, int timerState) {
        boolean newActivity = seq <= lastSeq; // Datenfeld wurde neu geladen
        boolean longSilence = lastDataAt >= 0 && now - lastDataAt >= NEW_RUN_AFTER_MS;
        if (timerState == OFF || newActivity || longSilence) {
            armed = true;
        }
        lastState = timerState;
        lastSeq = seq;
        lastDataAt = now;
        return armed && timerState == ON;
    }

    void onManualStop() {
        if (lastState != OFF) {
            armed = false;
        }
    }
}
