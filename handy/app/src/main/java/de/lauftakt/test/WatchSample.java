package de.lauftakt.test;

import java.util.List;

/** Eine Nachricht der Uhr. Die Feldreihenfolge entspricht LauftaktField.mc. */
record WatchSample(int seq, int watchTimerMs, int speedMmPerS, int cadence, int distanceM,
                   int timerState, int lastAckMs, int errors, int skipped) {

    static final int PROTOCOL_VERSION = 1;
    private static final int FIELD_COUNT = 10;

    /** Liefert null, wenn die Nachricht nicht dem erwarteten Format entspricht. */
    static WatchSample parse(Object message) {
        // Das SDK verpackt die gesendeten Objekte in einer Liste.
        while (message instanceof List<?> outer && outer.size() == 1) {
            message = outer.get(0);
        }
        if (!(message instanceof List<?> list) || list.size() != FIELD_COUNT) {
            return null;
        }
        int[] v = new int[FIELD_COUNT];
        for (int i = 0; i < FIELD_COUNT; i++) {
            if (!(list.get(i) instanceof Number n)) {
                return null;
            }
            v[i] = n.intValue();
        }
        if (v[0] != PROTOCOL_VERSION) {
            return null;
        }
        return new WatchSample(v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9]);
    }

    /** Tempo als "m:ss" pro km, oder "–" im Stand. */
    String pace() {
        if (speedMmPerS < 500) {
            return "–";
        }
        int seconds = Math.round(1_000_000f / speedMmPerS);
        return String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    /** Schrittlänge in m, falls die Uhr Schritte pro Minute liefert; sonst NaN. */
    double stepLengthM() {
        return speedMmPerS > 0 && cadence > 0 ? speedMmPerS * 60 / 1000.0 / cadence : Double.NaN;
    }
}
