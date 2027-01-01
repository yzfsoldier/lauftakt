package de.lauftakt

import de.lauftakt.history.RunFilter
import de.lauftakt.history.RunParser
import de.lauftakt.place.RunName
import de.lauftakt.rating.Feeling
import de.lauftakt.report.ReportRequest
import de.lauftakt.report.RunReport
import de.lauftakt.stats.Period
import de.lauftakt.stats.Span
import de.lauftakt.stats.Statistics
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class LangTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val run = RunParser.parse(RunSamples.sensorRun().lineSequence())!!

    @After fun reset() { Lang.default = Language.GERMAN }

    @Test fun tagsAreRecognized() {
        assertEquals(listOf(Language.GERMAN, Language.GERMAN, Language.ENGLISH, null, null, null), listOf("de", "de-AT", "EN_us", "fr", "", null).map(Language::of))
    }

    @Test fun everythingSwitchesAtOnce() {
        fun texts() = listOf(
            RunName.of(run.startedAtMs, "Bottrop", zone), Feeling.GOOD.label, Period.WEEK.label, RunFilter.Length.SHORT.label,
            Statistics(zone).title(Period.WEEK, Span(LocalDate.of(2026, 12, 28), LocalDate.of(2027, 1, 4))), Lang.number("%.2f", 1.5),
        )
        val german = texts()
        assertEquals(listOf("Nachmittagslauf in Bottrop", "Gut", "Woche", "unter 5 km", "28. Dez. – 3. Jan.", "1,50"), german)
        Lang.default = Language.ENGLISH
        assertEquals(listOf("Afternoon run in Bottrop", "Good", "Week", "under 5 km", "28 Dec – 3 Jan", "1.50"), texts())
        // Die Anfrage geht vor, und nur in ihrem eigenen Thread.
        Lang.thread.set(Language.GERMAN)
        try { assertEquals(german, texts()) } finally { Lang.thread.remove() }
    }

    @Test fun filterUnderstandsEnglishDates() {
        Lang.default = Language.ENGLISH
        assertTrue(RunFilter("december rain").matches(run, "Afternoon run", "Light rain", null, zone))
        assertFalse(RunFilter("dezember").matches(run, "Afternoon run", null, null, zone))
    }

    @Test fun reportIsRequestedInEnglish() {
        Lang.default = Language.ENGLISH
        val data = ReportRequest.data(zone, run, null, "")
        assertTrue(data, "\"1.80 km\"" in data && "slower than the target pace" in data)
        for (german in listOf("Schläge", "Hälfte", "schneller", "keine")) assertFalse(german, german in data)
        assertTrue("schreibst auf Englisch" in ReportRequest.build("test", data))
        val answer = """{"fazit":"You ran 1.80 km.","punkte":[{"titel":"Pace","text":"About 1,800 m in total, then 9.99."}],"vorschlaege":[]}"""
        assertEquals(listOf("9.99"), RunReport.fromAnswer(answer, "test", "$data 1800")!!.unknownNumbers)
        Lang.default = Language.GERMAN
        assertTrue("schreibst auf Deutsch" in ReportRequest.build("test", data))
    }
}
