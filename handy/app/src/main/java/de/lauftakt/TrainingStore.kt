package de.lauftakt

import android.content.Context
import de.lauftakt.sync.SettingsStore
import de.lauftakt.sync.SharedSetting
import de.lauftakt.sync.Training

/** Die Einstellungen aus [Settings], die der Abgleich auf allen Geräten gleich hält. */
internal class TrainingStore(context: Context) : SettingsStore {
    private val prefs = context.getSharedPreferences("einstellungen", Context.MODE_PRIVATE)

    override fun read(): Map<String, SharedSetting> = KEYS.filterValues(prefs::contains).mapValues { (name, key) ->
        val value = if (name == Training.GOAL) prefs.getString(key, "").orEmpty() else "${prefs.getInt(key, 0)}"
        SharedSetting(value, prefs.getLong(key + Settings.CHANGED, 0))
    }.filterValues { it.value.isNotEmpty() || it.at > 0 }

    override fun take(name: String, setting: SharedSetting): Boolean {
        val key = KEYS[name] ?: return false
        val value = Training.clean(name, setting.value) ?: return false
        // Mitten im Lauf soll sich das Tempo nicht von selbst ändern, und gerade Verstelltes gilt.
        if (WatchService.running || prefs.getLong(key + Settings.CHANGED, 0) > setting.at) return false
        val edit = prefs.edit().putLong(key + Settings.CHANGED, setting.at)
        if (name == Training.GOAL) edit.putString(key, value) else edit.putInt(key, value.toInt())
        edit.apply()
        return true
    }

    private companion object {
        val KEYS = mapOf(Training.GOAL to "ziel", Training.PACE to "tempo", Training.CADENCE to "schrittfrequenz")
    }
}
