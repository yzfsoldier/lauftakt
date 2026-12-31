package de.lauftakt.test;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/** Einstellungen des Läufers, dauerhaft gespeichert. */
final class Settings {
    static final int MIN_PACE = 210;
    static final int MAX_PACE = 540;

    private final SharedPreferences prefs;

    Settings(Context context) {
        prefs = context.getSharedPreferences("einstellungen", Context.MODE_PRIVATE);
    }

    /** Zieltempo in Sekunden pro km. */
    int paceSeconds() {
        return prefs.getInt("tempo", 360);
    }

    void changePace(int delta) {
        put("tempo", clamp(paceSeconds() + delta, MIN_PACE, MAX_PACE));
    }

    double targetSpeed() {
        return 1000.0 / paceSeconds();
    }

    /** Gewohnte Schrittfrequenz; Vorgabe aus dem Testlauf vom 28.12.2026. */
    int usualCadence() {
        return prefs.getInt("schrittfrequenz", 164);
    }

    void changeCadence(int delta) {
        put("schrittfrequenz", clamp(usualCadence() + delta, 145, 200));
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

    /** Dunkle Karte, wenn die App dunkel ist; sonst bleibt sie immer hell. */
    boolean darkMap() {
        return prefs.getBoolean("karte_dunkel", false);
    }

    void setDarkMap(boolean on) {
        prefs.edit().putBoolean("karte_dunkel", on).apply();
    }

    void setMap(boolean on) {
        prefs.edit().putBoolean("karte", on).apply();
    }

    /** Schlüssel für die Karten von CARTO, leer für OpenStreetMap. */
    String mapKey() {
        return prefs.getString("karte_schluessel", "");
    }

    void setMapKey(String key) {
        prefs.edit().putString("karte_schluessel", key).apply();
    }

    /** Schlüssel zum Lesen der Veröffentlichungen auf GitHub. */
    String updateKey() {
        return prefs.getString("update_schluessel", "");
    }

    void setUpdateKey(String key) {
        prefs.edit().putString("update_schluessel", key).apply();
    }

    boolean autoUpdate() {
        return prefs.getBoolean("update_automatisch", true);
    }

    void setAutoUpdate(boolean on) {
        prefs.edit().putBoolean("update_automatisch", on).apply();
    }

    /** Adresse des Servers für KI-Berichte, leer wenn nicht eingerichtet. */
    String reportServer() {
        return prefs.getString("bericht_server", "");
    }

    String reportKey() {
        return prefs.getString("bericht_schluessel", "");
    }

    /** Ziel des Läufers in eigenen Worten. */
    String goal() {
        return prefs.getString("ziel", "");
    }

    String reportKeyFor(String server, String entered) {
        if (!entered.isEmpty()) {
            return entered;
        }
        return server.equals(reportServer()) ? reportKey() : "";
    }

    /** Ein leerer Schlüssel lässt den alten stehen, aber nur solange die Adresse gleich bleibt. */
    void saveReport(String server, String key, String goal) {
        prefs.edit().putString("bericht_server", server)
                .putString("bericht_schluessel", reportKeyFor(server, key))
                .putString("ziel", goal).apply();
    }

    static String formatPace(double secondsPerKm) {
        long s = Math.round(secondsPerKm);
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    private void put(String key, int value) {
        prefs.edit().putInt(key, value).apply();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
