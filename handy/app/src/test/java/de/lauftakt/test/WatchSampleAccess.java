package de.lauftakt.test;

/** Macht die paketinterne Klasse für Tests des Funkprotokolls erreichbar. */
public final class WatchSampleAccess {
    public static String describe(Object message) {
        WatchSample s = WatchSample.parse(message);
        return s.seq() + " " + s.speedMmPerS() + " " + s.cadence() + " " + s.timerState() + " " + s.heartRate()
                + " " + s.extras().latitude();
    }
}
