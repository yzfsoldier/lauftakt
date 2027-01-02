package de.lauftakt

import android.content.Context
import de.lauftakt.sync.SettingsStore
import de.lauftakt.sync.SharedSetting
import de.lauftakt.sync.Training

/** Die Einstellungen aus [Settings], die der Abgleich auf allen Geräten gleich hält. */
internal class TrainingStore(context: Context) : SettingsStore {
    private val prefs = context.getSharedPreferences(Settings.FILE, Context.MODE_PRIVATE)

    override fun read(): Map<String, SharedSetting> = KEYS.filterValues(prefs::contains).mapValues { (name, key) ->
        val value = when (name) {
            Training.GOAL -> prefs.getString(key, "").orEmpty()
            Training.DARK_MAP -> if (prefs.getBoolean(key, false)) Training.ON else Training.OFF
            else -> "${prefs.getInt(key, 0)}"
        }
        SharedSetting(value, prefs.getLong(key + Settings.CHANGED, 0))
    }.filterValues { it.value.isNotEmpty() || it.at > 0 }

    override fun take(name: String, setting: SharedSetting): Boolean {
        val key = KEYS[name] ?: return false
        val value = Training.clean(name, setting.value) ?: return false
        // Mitten im Lauf soll sich das Tempo nicht von selbst ändern, und gerade Verstelltes gilt.
        if (WatchService.running || prefs.getLong(key + Settings.CHANGED, 0) > setting.at) return false
        val edit = prefs.edit().putLong(key + Settings.CHANGED, setting.at)
        when (name) {
            Training.GOAL -> edit.putString(key, value)
            Training.DARK_MAP -> edit.putBoolean(key, value == Training.ON)
            else -> edit.putInt(key, value.toInt())
        }
        edit.apply()
        return true
    }

    private companion object {
        val KEYS = mapOf(Training.GOAL to "ziel", Training.PACE to "tempo", Training.CADENCE to "schrittfrequenz", Training.DARK_MAP to "karte_dunkel")
    }
}
