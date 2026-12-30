package de.lauftakt.test;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.function.ToDoubleFunction;

/**
 * Bestimmt aus den Daten der Uhr den Takt und die passenden Ansagen.
 *
 * Passt das Tempo, gleitet der Takt zur tatsächlichen Schrittfrequenz und merkt sie sich als
 * Anker. Ist das Tempo daneben, liegt er leicht unter oder über diesem Anker, und zwar nur
 * abhängig von der aktuellen Abweichung: So kann er nicht am Limit hängen bleiben, und der
 * Läufer kann ihn einholen. Mehr muss über die Schrittlänge kommen; dafür gibt es Ansagen.
 * Alle Zeiten in ms (monoton).
 */
final class PaceController {
    enum Cue { NONE, FOLLOW_BEAT, SHORTER_STEPS, FASTER, ON_TARGET, NO_DATA }

    /** Tempo, bei dem die gewohnte Schrittfrequenz gemessen wurde (5:28 min/km). */
    private static final double REFERENCE_SPEED = 3.05;
    /** Anteil einer Tempoänderung, der über die Schrittfrequenz läuft, der Rest über die Schrittlänge. */
    private static final double CADENCE_SHARE = 0.35;
    /** Größter Abstand des Takts vom Anker bei falschem Tempo. */
    private static final double MAX_NUDGE = 0.03;
    /** Größter Abstand des Ankers vom Starttakt, als Schutz vor unsinnigen Werten. */
    private static final double MAX_ANCHOR_DRIFT = 0.10;

    private static final double MIN_RUNNING_SPEED = 1.8;
    private static final int MIN_RUNNING_CADENCE = 140;
    /** So lange darf das Laufen unterbrochen sein (Kurve, Abbremsen), ohne neu anzufangen. */
    private static final long BREAK_MS = 10_000;

    private static final long WINDOW_MS = 20_000;
    private static final long MIN_WINDOW_MS = 15_000;
    private static final long ADJUST_EVERY_MS = 5_000;
    private static final double DEADBAND = 0.02;
    private static final double MAX_STEP = 1.0;
    /** Kleinere Unterschiede zur Schrittfrequenz lassen den Takt in Ruhe. */
    private static final double MIN_BEAT_CHANGE = 1.0;

    private static final double TOO_FAST = 0.03;
    private static final double TOO_SLOW = -0.03;
    private static final double OFF_BEAT = 1.03;
    private static final long CUE_AFTER_MS = 20_000;
    private static final long CUE_PAUSE_MS = 45_000;
    private static final long NO_DATA_MS = 15_000;

    private record Point(long time, double speed, double cadence) {}

    private final ArrayDeque<Point> window = new ArrayDeque<>();
    private double targetSpeed;
    private double startBeat;
    private double anchor;
    private double beat;

    private final long startedAt;
    private long lastDataAt;
    private long lastRunningAt = -1;
    private boolean noDataReported;
    private long lastAdjustAt;
    private int deviation; // +1 zu schnell, -1 zu langsam, 0 im Rahmen
    private long deviationSince;
    private long lastCueAt = -CUE_PAUSE_MS;
    private boolean correctionOpen;

    PaceController(long now, double targetSpeed, double usualCadence) {
        startedAt = now;
        lastDataAt = now;
        lastCueAt = now - CUE_PAUSE_MS;
        configure(now, targetSpeed, usualCadence);
    }

    /** Übernimmt neue Einstellungen, auch während des Laufs. */
    void configure(long now, double targetSpeed, double usualCadence) {
        this.targetSpeed = targetSpeed;
        startBeat = startBeat(targetSpeed, usualCadence);
        anchor = startBeat;
        beat = startBeat;
        lastAdjustAt = now;
        deviation = 0;
        deviationSince = now;
        correctionOpen = false;
    }

    static double startBeat(double targetSpeed, double usualCadence) {
        return usualCadence * Math.pow(targetSpeed / REFERENCE_SPEED, CADENCE_SHARE);
    }

    double beat() {
        return beat;
    }

    /** Takt beim Start kurz zur Probe, danach nur beim Laufen. Bei Datenausfall läuft er weiter. */
    boolean beatOn() {
        long since = lastRunningAt >= 0 ? lastRunningAt : startedAt;
        return lastDataAt - since < BREAK_MS;
    }

    /** Geglättetes Tempo in m/s oder NaN, solange zu wenig Daten vorliegen. */
    double smoothSpeed() {
        return ready() ? median(Point::speed) : Double.NaN;
    }

    Cue onSample(long now, double speed, int cadence) {
        lastDataAt = now;
        noDataReported = false;
        if (speed < MIN_RUNNING_SPEED || cadence < MIN_RUNNING_CADENCE) {
            return Cue.NONE;
        }
        if (lastRunningAt < 0 || now - lastRunningAt >= BREAK_MS) {
            window.clear();
            lastAdjustAt = now;
            deviation = 0;
            deviationSince = now;
        }
        lastRunningAt = now;
        window.addLast(new Point(now, speed, cadence));
        while (now - window.peekFirst().time() > WINDOW_MS) {
            window.removeFirst();
        }
        if (!ready()) {
            return Cue.NONE;
        }
        double error = median(Point::speed) / targetSpeed - 1;
        adjustBeat(now, error);
        return chooseCue(now, error);
    }

    /** Regelmäßig aufrufen, damit ein Ausfall der Uhr auffällt. */
    Cue onTick(long now) {
        if (!noDataReported && now - lastDataAt >= NO_DATA_MS) {
            noDataReported = true;
            return Cue.NO_DATA;
        }
        return Cue.NONE;
    }

    private void adjustBeat(long now, double error) {
        if (now - lastAdjustAt < ADJUST_EVERY_MS) {
            return;
        }
        lastAdjustAt = now;
        double wanted;
        if (Math.abs(error) <= DEADBAND) {
            anchor = clamp(median(Point::cadence),
                    startBeat * (1 - MAX_ANCHOR_DRIFT), startBeat * (1 + MAX_ANCHOR_DRIFT));
            wanted = anchor;
        } else {
            wanted = anchor * (1 - clamp(error, -MAX_NUDGE, MAX_NUDGE));
        }
        if (Math.abs(wanted - beat) >= MIN_BEAT_CHANGE) {
            beat += clamp(wanted - beat, -MAX_STEP, MAX_STEP);
        }
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private Cue chooseCue(long now, double error) {
        int current = error > TOO_FAST ? 1 : error < TOO_SLOW ? -1 : 0;
        if (current != deviation) {
            deviation = current;
            deviationSince = now;
        }
        if (now - deviationSince < CUE_AFTER_MS) {
            return Cue.NONE;
        }
        if (current == 0) {
            if (correctionOpen && Math.abs(error) <= TOO_FAST) {
                correctionOpen = false;
                return Cue.ON_TARGET;
            }
            return Cue.NONE;
        }
        if (now - lastCueAt < CUE_PAUSE_MS) {
            return Cue.NONE;
        }
        lastCueAt = now;
        correctionOpen = true;
        if (current < 0) {
            return Cue.FASTER;
        }
        return median(Point::cadence) > beat * OFF_BEAT ? Cue.FOLLOW_BEAT : Cue.SHORTER_STEPS;
    }

    private boolean ready() {
        return !window.isEmpty() && window.peekLast().time() - window.peekFirst().time() >= MIN_WINDOW_MS;
    }

    // Der Median ignoriert kurzes Abbremsen, z. B. an einer Kurve.
    private double median(ToDoubleFunction<Point> field) {
        double[] v = window.stream().mapToDouble(field).toArray();
        Arrays.sort(v);
        int mid = v.length / 2;
        return v.length % 2 == 1 ? v[mid] : (v[mid - 1] + v[mid]) / 2;
    }
}
