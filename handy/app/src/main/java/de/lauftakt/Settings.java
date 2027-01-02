package de.lauftakt;

import android.content.Context;
import android.content.SharedPreferences;

import de.lauftakt.sync.Training;

import java.util.Locale;

/** Einstellungen des Läufers, dauerhaft gespeichert. */
final class Settings {
    static final int MIN_PACE = Training.MIN_PACE;
    static final int MAX_PACE = Training.MAX_PACE;
    /** Hängt am Namen einer Einstellung und nennt den Zeitpunkt der letzten Änderung, siehe TrainingStore. */
    static final String CHANGED = "_geaendert";

    static final String FILE = "settings";

    private final SharedPreferences prefs;

    Settings(Context context) {
        prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        // Bis App 0.35 trug man Karte und Sprachmodell hier ein, jetzt gehören sie zum Server.
        for (String old : new String[] {"karte_schluessel", "bericht_server", "bericht_schluessel"}) {
            if (prefs.contains(old)) {
                prefs.edit().remove(old).apply();
            }
        }
    }

    /** Zieltempo in Sekunden pro km. */
    int paceSeconds() {
        return prefs.getInt("tempo", 360);
    }

    void changePace(int delta) {
        putShared("tempo", clamp(paceSeconds() + delta, MIN_PACE, MAX_PACE));
    }

    double targetSpeed() {
        return 1000.0 / paceSeconds();
    }

    /** Gewohnte Schrittfrequenz; Vorgabe aus dem Testlauf vom 28.12.2026. */
    int usualCadence() {
        return prefs.getInt("schrittfrequenz", 164);
    }

    void changeCadence(int delta) {
        putShared("schrittfrequenz", clamp(usualCadence() + delta, Training.MIN_CADENCE, Training.MAX_CADENCE));
    }

    /** 0–100 */
    int volume() {
        return prefs.getInt("lautstaerke", 50);
    }

    void setVolume(int value) {
        put("lautstaerke", clamp(value, 0, 100));
    }

    boolean speech() {
        return prefs.getBoolean("ansagen", true);
    }

    void setSpeech(boolean on) {
        prefs.edit().putBoolean("ansagen", on).apply();
    }

    /** Kürzel der gewählten Sprache; leer heißt: wie das Handy. */
    String language() {
        return prefs.getString("sprache", "");
    }

    void setLanguage(String code) {
        prefs.edit().putString("sprache", code).apply();
        applyLanguage();
    }

    /** Ist das Handy weder auf Deutsch noch auf Englisch gestellt, gilt Englisch. */
    void applyLanguage() {
        Language chosen = Language.Companion.of(language());
        if (chosen == null) {
            chosen = Language.Companion.of(android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0).getLanguage());
        }
        Lang.setDefault(chosen == null ? Language.ENGLISH : chosen);
    }

    boolean autoStart() {
        return prefs.getBoolean("autostart", false);
    }

    void setAutoStart(boolean on) {
        prefs.edit().putBoolean("autostart", on).apply();
    }

    /** Läufe nach dem Speichern direkt per Bluetooth von der Uhr holen. */
    boolean watchFetch() {
        return prefs.getBoolean("uhr_abruf", false);
    }

    /** Merkt sich beim ersten Einschalten den Zeitpunkt; Älteres bleibt auf der Uhr. */
    void setWatchFetch(boolean on, long nowMs) {
        SharedPreferences.Editor edit = prefs.edit().putBoolean("uhr_abruf", on);
        if (on && watchFetchSince() == 0) {
            edit.putLong("uhr_abruf_seit", nowMs);
        }
        edit.apply();
    }

    long watchFetchSince() {
        return prefs.getLong("uhr_abruf_seit", 0);
    }

    /** Live-Daten direkt von der Uhr statt über Garmin Connect. */
    boolean liveDirect() {
        return prefs.getBoolean("live_direkt", false);
    }

    void setLiveDirect(boolean on) {
        prefs.edit().putBoolean("live_direkt", on).apply();
    }

    boolean weather() {
        return prefs.getBoolean("wetter", true);
    }

    void setWeather(boolean on) {
        prefs.edit().putBoolean("wetter", on).apply();
    }

    boolean places() {
        return prefs.getBoolean("orte", true);
    }

    void setPlaces(boolean on) {
        prefs.edit().putBoolean("orte", on).apply();
    }

    boolean map() {
        return prefs.getBoolean("karte", true);
    }

    /** Dunkle Karte, im hellen wie im dunklen Design. */
    boolean darkMap() {
        return prefs.getBoolean("karte_dunkel", false);
    }

    void setDarkMap(boolean on) {
        prefs.edit().putBoolean("karte_dunkel", on).putLong("karte_dunkel" + CHANGED, System.currentTimeMillis()).apply();
    }

    void setMap(boolean on) {
        prefs.edit().putBoolean("karte", on).apply();
    }

    /** Bis App 0.35 hier eingetragener Schlüssel für Updates. Er gilt, bis der Server einen liefert, sonst gäbe es keine Updates mehr. */
    String oldUpdateKey() {
        return prefs.getString("update_schluessel", "");
    }

    void forgetOldUpdateKey() {
        prefs.edit().remove("update_schluessel").apply();
    }

    boolean autoUpdate() {
        return prefs.getBoolean("update_automatisch", true);
    }

    void setAutoUpdate(boolean on) {
        prefs.edit().putBoolean("update_automatisch", on).apply();
    }

    /** Ziel des Läufers in eigenen Worten. */
    String goal() {
        return prefs.getString("ziel", "");
    }

    void saveGoal(String goal) {
        if (!goal.equals(goal())) {
            prefs.edit().putString("ziel", goal).putLong("ziel" + CHANGED, System.currentTimeMillis()).apply();
        }
    }

    static String formatPace(double secondsPerKm) {
        long s = Math.round(secondsPerKm);
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    private void put(String key, int value) {
        prefs.edit().putInt(key, value).apply();
    }

    /** Für Einstellungen, die der Server mit anderen Geräten abgleicht. */
    private void putShared(String key, int value) {
        prefs.edit().putInt(key, value).putLong(key + CHANGED, System.currentTimeMillis()).apply();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
