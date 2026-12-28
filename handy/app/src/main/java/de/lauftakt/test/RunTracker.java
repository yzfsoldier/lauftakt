package de.lauftakt.test;

/**
 * Erkennt am Stoppuhr-Status der Uhr, ob der Lauf aktiv, pausiert oder beendet ist.
 * Werte wie Activity.TIMER_STATE_* in Connect IQ. Alle Zeiten in ms (monoton).
 */
final class RunTracker {
    private static final int OFF = 0;
    private static final int STOPPED = 1;
    private static final int PAUSED = 2;
    private static final int ON = 3;

    /**
     * Wird der Lauf sehr schnell gespeichert, kann die Meldung OFF ausbleiben. Bei gestoppter
     * Uhr sendet das Datenfeld sonst weiter, Stille bedeutet daher ebenfalls das Ende.
     */
    private static final long SILENCE_AFTER_STOP_MS = 60_000;

    private boolean started;
    private boolean ended;
    private int state = OFF;
    private long lastDataAt;

    void onSample(long now, int timerState) {
        lastDataAt = now;
        state = timerState;
        if (timerState == ON) {
            started = true;
        } else if (timerState == OFF && started) {
            ended = true;
        }
    }

    void onTick(long now) {
        if (started && state == STOPPED && now - lastDataAt >= SILENCE_AFTER_STOP_MS) {
            ended = true;
        }
    }

    boolean ended() {
        return ended;
    }

    /** Auf der Uhr angehalten, von Hand oder durch Auto Pause. */
    boolean paused() {
        return started && (state == STOPPED || state == PAUSED);
    }
}
