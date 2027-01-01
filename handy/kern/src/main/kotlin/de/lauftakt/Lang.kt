package de.lauftakt

import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class Language(val code: String, /** Für Zahlen und Datum. */ val locale: Locale, /** In der Sprache selbst. */ val ownName: String) {
    GERMAN("de", Locale.GERMANY, "Deutsch"),
    // Britisches Englisch: Tag vor Monat, Kilometer und 24 Stunden.
    ENGLISH("en", Locale.UK, "English");

    companion object {
        /** Passt zu „de“, „de-AT“ oder „de_DE“, sonst null. */
        fun of(tag: String?): Language? = tag?.trim()?.lowercase()?.split('-', '_')?.first()?.let { code -> entries.find { it.code == code } }
    }
}

/**
 * Sprache der Texte. Jeder Text steht im Code mit [tr] in beiden Sprachen nebeneinander, so kann keine Übersetzung fehlen.
 * Texte deshalb nie in Konstanten oder Feldern ablegen, sie blieben sonst beim Wechsel in der alten Sprache.
 */
object Lang {
    /** Auf dem Handy die gewählte Sprache, auf dem Server die für Konsole und Anfragen ohne Angabe. */
    @JvmStatic @Volatile var default = Language.GERMAN

    /** Auf dem Server die Sprache der laufenden Anfrage. */
    val thread = ThreadLocal<Language?>()

    @JvmStatic val current: Language get() = thread.get() ?: default

    @JvmStatic fun tr(de: String, en: String): String = if (current == Language.ENGLISH) en else de

    private val formats = ConcurrentHashMap<Pair<String, Language>, DateTimeFormatter>()

    fun date(de: String, en: String): DateTimeFormatter =
        formats.getOrPut(tr(de, en) to current) { DateTimeFormatter.ofPattern(tr(de, en), current.locale) }

    @JvmStatic fun number(format: String, vararg values: Any?): String = String.format(current.locale, format, *values)
}

fun tr(de: String, en: String): String = Lang.tr(de, en)
