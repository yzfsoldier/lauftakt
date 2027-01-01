package de.lauftakt

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import de.lauftakt.history.RunRecord
import de.lauftakt.history.RunRepository
import de.lauftakt.stats.Statistics
import de.lauftakt.stats.Streak
import de.lauftakt.ui.MIN_DISTANCE_M
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.Executors

/**
 * Die Wochenserie auf dem Startbildschirm. Es merkt sich nur, wann die Läufe begannen: So braucht es beim Wochenwechsel
 * und nach einem Neustart nicht alle Aufzeichnungen zu lesen.
 */
class StreakWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_LOCALE_CHANGED -> Settings(context).applyLanguage()
            ACTION_NEW_WEEK, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> Unit
            else -> return super.onReceive(context, intent)
        }
        draw(context)
    }

    /** Beim Hinzufügen, nach einem Neustart des Handys und nach einem Update der App. */
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        draw(context)
        if (starts(context) == null) {
            val pending = goAsync()
            load(context) { pending?.finish() }
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = draw(context)

    /** Ohne Widget hält niemand die Liste aktuell. */
    override fun onDisabled(context: Context) {
        store(context).edit().clear().apply()
        context.getSystemService(AlarmManager::class.java).cancel(newWeek(context))
    }

    companion object {
        private const val ACTION_NEW_WEEK = "de.lauftakt.NEW_WEEK"
        private const val STARTS = "starts"
        private val PAGE = Uri.parse("lauftakt://statistics")
        internal val background = Executors.newSingleThreadExecutor()

        /** Das angetippte Widget öffnet die Statistik. */
        fun wasTapped(intent: Intent?) = intent?.data == PAGE

        /** Der Verlauf hat sich geändert, während die App vielleicht nicht offen ist. */
        @JvmStatic fun refresh(context: Context) {
            if (ids(context).isNotEmpty()) load(context.applicationContext) {}
        }

        /** Dasselbe mit schon geladenen Läufen. */
        fun update(context: Context, runs: List<RunRecord>) {
            if (ids(context).isEmpty()) return
            store(context).edit().putString(STARTS, runs.filter { it.distanceM >= MIN_DISTANCE_M }.joinToString(",") { "${it.startedAtMs}" }).apply()
            draw(context)
        }

        private fun load(context: Context, done: () -> Unit) = background.execute {
            try {
                update(context, RunRepository.shared(context).load(WatchService.recording.ifEmpty { null }))
            } catch (e: Exception) {
                Log.w("Lauftakt", "Widget nicht aktualisiert", e)
            } finally {
                done()
            }
        }

        fun draw(context: Context) {
            val ids = ids(context)
            if (ids.isEmpty()) return
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val streak = Statistics(zone).streakOf(starts(context).orEmpty().map { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }, today)
            val manager = AppWidgetManager.getInstance(context)
            for (id in ids) manager.updateAppWidget(id, if (Build.VERSION.SDK_INT >= 31) {
                RemoteViews(SIZES.associate { (width, height) -> SizeF(width, height) to views(context, streak, width, height) })
            } else {
                val options = manager.getAppWidgetOptions(id)
                views(context, streak, options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).toFloat(), options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT).toFloat())
            })
            // Ab Montag früh kann die Serie vorbei sein. Ohne das Handy dafür zu wecken, denn bei dunklem Bildschirm sieht es niemand.
            val monday = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).atStartOfDay(zone).toInstant().toEpochMilli()
            context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, monday, newWeek(context))
        }

        /** Breite und Höhe in dp, ab denen mehr hineinpasst. */
        private const val WIDE = 190f
        private const val MEDIUM = 84f
        private const val TALL = 130f
        private val SIZES = listOf(80f to 40f, 80f to MEDIUM, WIDE to 40f, WIDE to MEDIUM, WIDE to TALL)

        internal fun views(context: Context, streak: Streak, width: Float, height: Float) = RemoteViews(context.packageName, R.layout.widget_streak).apply {
            fun show(id: Int, visible: Boolean) = setViewVisibility(id, if (visible) View.VISIBLE else View.GONE)
            setTextViewText(R.id.count, "${streak.weeks}")
            setTextViewText(R.id.unit, streak.unit)
            show(R.id.unit, width >= WIDE)
            // Schmal passt die Einheit nur unter die Zahl.
            setTextViewText(R.id.unit_below, if (streak.weeks == 1) tr("Woche", "week") else tr("Wochen", "weeks"))
            show(R.id.unit_below, width < WIDE && height >= MEDIUM)
            show(R.id.weeks, height >= MEDIUM)
            removeAllViews(R.id.weeks)
            // Schmal passen nur die letzten sechs nebeneinander.
            val recent = if (width >= WIDE) streak.recent else streak.recent.takeLast(6)
            recent.forEachIndexed { i, ran ->
                addView(R.id.weeks, RemoteViews(context.packageName, R.layout.widget_week).apply {
                    setImageViewResource(R.id.week, if (ran) R.drawable.week_ran else if (i == recent.lastIndex) R.drawable.week_open else R.drawable.week_missed)
                })
            }
            show(R.id.hint, width >= WIDE && height >= TALL)
            setTextViewText(R.id.hint, streak.hint)
            setContentDescription(android.R.id.background, "${streak.weeks} ${streak.unit}. ${streak.hint}")
            val open = Intent(context, MainActivity::class.java).setData(PAGE).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
        }

        private fun ids(context: Context): IntArray =
            AppWidgetManager.getInstance(context)?.getAppWidgetIds(ComponentName(context, StreakWidget::class.java)) ?: IntArray(0)

        private fun newWeek(context: Context) =
            PendingIntent.getBroadcast(context, 0, Intent(context, StreakWidget::class.java).setAction(ACTION_NEW_WEEK), PendingIntent.FLAG_IMMUTABLE)

        private fun store(context: Context) = context.getSharedPreferences("streak_widget", Context.MODE_PRIVATE)

        /** Null, solange der Verlauf noch nicht gelesen ist. */
        private fun starts(context: Context): List<Long>? = store(context).getString(STARTS, null)?.split(',')?.mapNotNull { it.toLongOrNull() }
    }
}
