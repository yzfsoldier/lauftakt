package de.lauftakt.test;

import java.util.List;

/** Eine Nachricht der Uhr. Die Feldreihenfolge entspricht LauftaktField.mc. */
record WatchSample(int seq, int watchTimerMs, int speedMmPerS, int cadence, int distanceM,
                   int timerState, int lastAckMs, int errors, int skipped, int heartRate) {

    /** Das Datenfeld auf der Uhr ist älter als Version 0.2 und sendet noch keinen Puls. */
    static final int HEART_RATE_UNSUPPORTED = -2;
    private static final int FIELDS_V1 = 10;
    private static final int FIELDS_V2 = 11;

    /** Liefert null, wenn die Nachricht nicht dem erwarteten Format entspricht. */
    static WatchSample parse(Object message) {
        // Das SDK verpackt die gesendeten Objekte in einer Liste.
        while (message instanceof List<?> outer && outer.size() == 1) {
            message = outer.get(0);
        }
        if (!(message instanceof List<?> list) || list.size() < FIELDS_V1) {
            return null;
        }
        int[] v = new int[list.size()];
        for (int i = 0; i < v.length; i++) {
            if (!(list.get(i) instanceof Number n)) {
                return null;
            }
            v[i] = n.intValue();
        }
        boolean v1 = v[0] == 1 && v.length == FIELDS_V1;
        boolean v2 = v[0] == 2 && v.length == FIELDS_V2;
        if (!v1 && !v2) {
            return null;
        }
        return new WatchSample(v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9],
                v2 ? v[10] : HEART_RATE_UNSUPPORTED);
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
