package de.lauftakt.test;

import static org.junit.Assert.*;

import de.lauftakt.test.PaceController.Cue;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class PaceControllerTest {
    private static final double SIX_MIN = 1000.0 / 360;
    private long now = 1_000_000;
    private final List<Cue> cues = new ArrayList<>();

    private PaceController start() {
        return new PaceController(now, SIX_MIN, 168);
    }

    private void run(PaceController c, int seconds, double speed, int cadence) {
        for (int i = 0; i < seconds; i++) {
            now += 1000;
            Cue cue = c.onSample(now, speed, cadence);
            if (cue != Cue.NONE) {
                cues.add(cue);
            }
        }
    }

    @Test public void startBeatIsOnlySlightlyBelowUsualCadence() {
        assertEquals(162.6, start().beat(), 0.5);
    }

    @Test public void onTargetLeavesBeatAloneAndStaysQuiet() {
        PaceController c = start();
        double before = c.beat();
        run(c, 600, SIX_MIN * 1.015, 163);
        assertEquals(before, c.beat(), 0);
        assertTrue(cues.isEmpty());
    }

    @Test public void tooFastLowersBeatWithinLimitAndLimitsCues() {
        PaceController c = start();
        double before = c.beat();
        run(c, 600, SIX_MIN * 1.10, 168);
        assertEquals(before * 0.97, c.beat(), 1);
        assertEquals(Cue.FOLLOW_BEAT, cues.get(0));
        assertTrue("zu viele Ansagen: " + cues.size(), cues.size() <= 14);
    }

    @Test public void tooFastOnBeatAsksForShorterSteps() {
        PaceController c = start();
        run(c, 60, SIX_MIN * 1.10, 162);
        assertEquals(List.of(Cue.SHORTER_STEPS), cues);
    }

    @Test public void slightlyTooSlowIsAnnounced() {
        PaceController c = start();
        run(c, 60, SIX_MIN * 0.975, 162);
        assertTrue(cues.isEmpty());
        run(c, 60, SIX_MIN * 0.96, 162);
        assertEquals(List.of(Cue.FASTER), cues);
    }

    @Test public void beatMovesToActualCadenceWhenOnTarget() {
        PaceController c = start();
        run(c, 120, SIX_MIN, 156);
        assertEquals(156, c.beat(), 1);
        run(c, 180, SIX_MIN, 168);
        assertEquals(168, c.beat(), 1);
    }

    /** Lauf vom 28.12.2026: Nach einer langsamen Phase blieb der Takt 20 Minuten zu hoch. */
    @Test public void beatReturnsAfterSlowPhase() {
        PaceController c = start();
        run(c, 60, SIX_MIN, 163);
        run(c, 120, SIX_MIN * 0.93, 160);
        double raised = c.beat();
        assertTrue("Takt " + raised, raised > 165 && raised <= 163 * 1.03 + 0.01);
        run(c, 90, SIX_MIN, 163);
        assertEquals(163, c.beat(), 1);
    }

    @Test public void beatCanBeCaughtWhileTooFast() {
        PaceController c = start();
        run(c, 60, SIX_MIN, 168);
        run(c, 60, SIX_MIN * 1.06, 168);
        double low = c.beat();
        // Läufer folgt dem Takt, bleibt aber zu schnell: Der Takt darf nicht weiter weglaufen.
        run(c, 300, SIX_MIN * 1.06, (int) Math.round(low));
        assertEquals(low, c.beat(), 1);
    }

    @Test public void shortBrakingChangesNothing() {
        PaceController c = start();
        double before = c.beat();
        run(c, 60, SIX_MIN, 163);
        // Verlauf wie beim echten Abbremsen im Testlauf vom 27.12.2026
        for (double v : new double[]{0.78, 0.78, 0.87, 0.91, 0.94}) {
            run(c, 1, SIX_MIN * v, 163);
        }
        run(c, 60, SIX_MIN, 163);
        assertEquals(before, c.beat(), 0);
        assertTrue(cues.isEmpty());
    }

    @Test public void beatPausesWhenStandingAndResumes() {
        PaceController c = start();
        assertTrue(c.beatOn());
        run(c, 30, SIX_MIN, 163);
        run(c, 8, 0, 0);
        assertTrue(c.beatOn());
        run(c, 5, 0, 0);
        assertFalse(c.beatOn());
        run(c, 1, SIX_MIN, 163);
        assertTrue(c.beatOn());
        assertTrue(Double.isNaN(c.smoothSpeed()));
    }

    @Test public void missingDataIsReportedOnceAndBeatContinues() {
        PaceController c = start();
        run(c, 30, SIX_MIN, 163);
        assertEquals(Cue.NONE, c.onTick(now + 14_000));
        assertEquals(Cue.NO_DATA, c.onTick(now + 15_000));
        assertEquals(Cue.NONE, c.onTick(now + 60_000));
        assertTrue(c.beatOn());
    }

    @Test public void confirmsOnceWhenBackOnTarget() {
        PaceController c = start();
        run(c, 60, SIX_MIN * 1.10, 162);
        run(c, 120, SIX_MIN, 162);
        assertEquals(List.of(Cue.SHORTER_STEPS, Cue.ON_TARGET), cues);
    }

    /** Läufer mit fester Schrittlänge, der dem Takt folgt: Die Regelung darf nicht schwingen. */
    @Test public void closedLoopSettles() {
        PaceController c = start();
        double step = SIX_MIN * 1.03 * 60 / c.beat(); // anfangs 3 % zu schnell
        double cadence = c.beat();
        double min = 1e9;
        double max = 0;
        for (int s = 0; s < 900; s++) {
            cadence += (c.beat() - cadence) * 0.2;
            run(c, 1, cadence * step / 60, (int) Math.round(cadence));
            if (s > 600) {
                min = Math.min(min, c.beat());
                max = Math.max(max, c.beat());
            }
        }
        assertTrue("schwingt: " + min + "–" + max, max - min < 0.5);
        assertEquals(1, c.smoothSpeed() / SIX_MIN, 0.021);
    }

    @Test public void settingsChangeRestartsFromNewBeat() {
        PaceController c = start();
        run(c, 200, SIX_MIN * 1.10, 168);
        c.configure(now, 1000.0 / 330, 168);
        assertEquals(PaceController.startBeat(1000.0 / 330, 168), c.beat(), 0);
    }
}
