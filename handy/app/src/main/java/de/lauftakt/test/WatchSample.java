package de.lauftakt.test;

import java.util.List;

/** Eine Nachricht der Uhr. Die Feldreihenfolge entspricht LauftaktField.mc. */
record WatchSample(int seq, int watchTimerMs, int speedMmPerS, int cadence, int distanceM,
                   int timerState, int lastAckMs, int errors, int skipped, int heartRate, Extras extras) {

    private static final int FIELDS_V1 = 10;
    private static final int FIELDS_V2 = 11;

    /**
     * Zusatzwerte ab Datenfeld 0.3; null, wo die Uhr gerade nichts liefert. Bei älteren
     * Datenfeldern fehlt das ganze Objekt.
     */
    record Extras(Integer timerMs, Double altitudeM, Integer ascentM, Integer descentM,
                  Double latitude, Double longitude, Integer gpsQuality,
                  Integer calories, Integer powerW, Double trainingEffect) {
        private static final int MISSING = 999_999_999;
        static final String CSV_HEADER = "timer_ms,altitude_m,ascent_m,descent_m,latitude,longitude,"
                + "gps_quality,calories,power_w,training_effect";
        static final String CSV_EMPTY = ",,,,,,,,,";

        private static Extras parse(int[] v) {
            Integer quality = at(v, 17);
            Double latitude = scaled(v, 15, 1e6);
            Double longitude = scaled(v, 16, 1e6);
            // Ohne Empfang melden Uhren keine oder eine unmögliche Position.
            boolean located = latitude != null && longitude != null && Math.abs(latitude) <= 90
                    && Math.abs(longitude) < 180 && (quality == null || quality > 0);
            return new Extras(at(v, 11), scaled(v, 12, 10), at(v, 13), at(v, 14),
                    located ? latitude : null, located ? longitude : null, quality,
                    at(v, 18), at(v, 19), scaled(v, 20, 10));
        }

        private static Integer at(int[] v, int index) {
            return index < v.length && v[index] != MISSING ? (Integer) v[index] : null;
        }

        private static Double scaled(int[] v, int index, double divisor) {
            Integer raw = at(v, index);
            return raw == null ? null : (Double) (raw / divisor);
        }

        String csv() {
            return text(timerMs) + "," + text("%.1f", altitudeM) + "," + text(ascentM) + "," + text(descentM)
                    + "," + text("%.6f", latitude) + "," + text("%.6f", longitude) + "," + text(gpsQuality)
                    + "," + text(calories) + "," + text(powerW) + "," + text("%.1f", trainingEffect);
        }

        private static String text(Integer value) {
            return value == null ? "" : value.toString();
        }

        private static String text(String format, Double value) {
            return value == null ? "" : String.format(java.util.Locale.ROOT, format, value);
        }
    }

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
        // Ab Version 3 kommen neue Felder nur hinten dazu, unbekannte werden ignoriert.
        boolean v3 = v[0] >= 3 && v.length >= FIELDS_V2;
        if (!v1 && !v2 && !v3) {
            return null;
        }
        return new WatchSample(v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9],
                v1 ? -1 : v[10], v3 ? Extras.parse(v) : null);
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
