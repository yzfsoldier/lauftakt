package de.lauftakt

import android.app.AlarmManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import de.lauftakt.history.RunRepository
import de.lauftakt.stats.Streak
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30], application = Application::class, qualifiers = "de-w360dp-h780dp-xhdpi")
class StreakWidgetTest {
    private val context = RuntimeEnvironment.getApplication()
    private val directory = RunRepository.directory(context)
    private val manager = AppWidgetManager.getInstance(context)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val today = LocalDate.now()

    @Before fun fresh() { RunRepository.shared = null; Lang.default = Language.GERMAN; directory.mkdirs() }
    @After fun reset() { RunRepository.shared = null; Lang.default = Language.GERMAN }

    private fun run(weeksAgo: Long, meters: Int = 1000) = today.minusWeeks(weeksAgo).atTime(0, 1).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        .let { start -> File(directory, "import_$start.csv").apply { writeText(RunSamples.file(meters, start)) } }

    private fun place() = shadowOf(manager).createWidget(StreakWidget::class.java, R.layout.widget_streak).also { settle() }
    private fun send(action: String) = StreakWidget().onReceive(context, Intent(action))
    private fun text(id: Int, view: Int) = shadowOf(manager).getViewFor(id).findViewById<TextView>(view).text.toString()
    /** Der Verlauf wird im Hintergrund gelesen. */
    private fun settle() = StreakWidget.background.submit {}.get()

    @Test fun followsTheHistory() {
        StreakWidget.refresh(context)
        assertFalse("ohne Widget nichts merken", context.getSharedPreferences("streak_widget", 0).contains("starts"))
        run(1); run(2); run(0, meters = 150)
        val id = place()
        assertEquals("2", text(id, R.id.count))
        run(0)
        StreakWidget.refresh(context)
        settle()
        assertEquals("3", text(id, R.id.count))
        StreakWidget.update(context, emptyList())
        assertEquals("0", text(id, R.id.count))
        // Nach einem Neustart reicht das Gemerkte, auch wenn es leer ist.
        StreakWidget().onUpdate(context, manager, intArrayOf(id))
        assertEquals("0", text(id, R.id.count))
    }

    @Test fun newWeekRedrawsAndPlansTheNext() {
        val id = place()
        StreakWidget.update(context, listOf(RunSamples.on(today, 1000)))
        assertEquals("1", text(id, R.id.count))
        // Android kennt nur einen Termin, auch nach mehrmaligem Zeichnen.
        val alarm = shadowOf(alarms).scheduledAlarms.single()
        val next = Instant.ofEpochMilli(alarm.triggerAtTime).atZone(ZoneId.systemDefault())
        assertEquals(DayOfWeek.MONDAY, next.dayOfWeek)
        assertTrue(next.toLocalDate() > today && next.toLocalDate() <= today.plusDays(7))
        // Der letzte Lauf ist zwei Wochen her: gemerkt, aber die Serie ist vorbei.
        context.getSharedPreferences("streak_widget", 0).edit().putString("starts", "${RunSamples.on(today.minusWeeks(2), 1000).startedAtMs}").commit()
        send(shadowOf(alarm.operation).savedIntent.action!!)
        assertEquals("0", text(id, R.id.count))
        StreakWidget().onDisabled(context)
        assertEquals(0, shadowOf(alarms).scheduledAlarms.size)
        assertNull(context.getSharedPreferences("streak_widget", 0).getString("starts", null))
    }

    @Test fun tapOpensTheStatistics() {
        val view = show(Streak(3, 5, false, List(12) { it in 8..10 }), 220f, 84f)
        view.performClick()
        val intent = shadowOf(context).nextStartedActivity
        assertEquals(ComponentName(context, MainActivity::class.java), intent.component)
        assertTrue(StreakWidget.wasTapped(intent))
        assertFalse(StreakWidget.wasTapped(Intent()))
        assertEquals("3 Wochen in Folge. Lauf noch bis Sonntag, damit die Serie weitergeht.", view.contentDescription)
    }

    private fun show(streak: Streak, width: Float, height: Float): View {
        val parent = FrameLayout(context)
        val view = StreakWidget.views(context, streak, width, height).apply(context, parent)
        fun px(dp: Float) = View.MeasureSpec.makeMeasureSpec((dp * 2).toInt(), View.MeasureSpec.EXACTLY)
        view.measure(px(width), px(height))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        return view
    }

    /** Zeichnet alle Größen untereinander und prüft, dass nichts abgeschnitten ist. */
    private fun draw(name: String) {
        val streaks = listOf(Streak(12, 12, true, List(12) { true }), Streak(3, 5, false, List(12) { it in listOf(1, 2, 8, 9, 10) }))
        val sizes = listOf(80f to 40f, 90f to 84f, 190f to 40f, 200f to 84f, 320f to 130f)
        val bitmap = Bitmap.createBitmap(1400, 880, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { drawColor(Color.GRAY) }
        streaks.forEachIndexed { column, streak ->
            var y = 20
            for ((width, height) in sizes) {
                val view = show(streak, width, height)
                for (id in listOf(R.id.count, R.id.unit, R.id.unit_below, R.id.weeks, R.id.hint)) view.findViewById<View>(id).let {
                    if (it.visibility != View.VISIBLE) return@let
                    val bottom = it.bottom + if (it.parent !== view) (it.parent as View).top else 0
                    assertTrue("$name $width×$height unten", bottom <= view.height)
                    if (it is TextView) assertTrue("$name $width×$height: ${it.text} angeschnitten", it.layout.height <= it.height)
                    if (it is TextView) assertEquals("$name $width×$height: ${it.text}", 0, it.layout.getEllipsisCount(it.lineCount - 1))
                }
                assertEquals(if (width < 190) 6 else 12, view.findViewById<LinearLayout>(R.id.weeks).childCount)
                canvas.save()
                canvas.translate(20f + column * 690, y.toFloat())
                view.draw(canvas)
                canvas.restore()
                y += view.height + 20
            }
        }
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun fitsEverySize() = draw("widget-hell")
    @Test @Config(qualifiers = "+night") fun fitsInTheDark() = draw("widget-dunkel")
    @Test fun fitsInEnglish() { Lang.default = Language.ENGLISH; draw("widget-englisch") }

    /** Ab Android 12 wählt der Startbildschirm die Fassung selbst. */
    @Test @Config(sdk = [34]) fun worksOnNewerAndroid() {
        val id = place()
        StreakWidget.update(context, listOf(RunSamples.on(today, 1000)))
        assertEquals("1", text(id, R.id.count))
        assertTrue(View.inflate(context, R.layout.widget_preview, null) != null)
    }
}
