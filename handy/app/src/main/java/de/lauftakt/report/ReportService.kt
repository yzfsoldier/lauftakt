package de.lauftakt.report

import de.lauftakt.tr
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import de.lauftakt.MainActivity
import de.lauftakt.R

/**
 * Hält die App am Leben, solange [ReportRunner] auf einen Bericht wartet, auch wenn der Nutzer
 * sie verlässt. Die Arbeit selbst macht der ReportRunner.
 */
class ReportService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Muss auch dann geschehen, wenn der Bericht schon fertig ist, sonst beendet Android die App.
        startForeground(PROGRESS_ID, progress(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        active = this
        stopIfIdle()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        active = null
        super.onDestroy()
    }

    private fun stopIfIdle() {
        if (!ReportRunner.busy) stopSelf()
    }

    private fun progress() = builder(this, PROGRESS_CHANNEL, tr("Bericht wird erstellt", "Creating report"), NotificationManager.IMPORTANCE_LOW)
        .setContentTitle(tr("Bericht wird erstellt", "Creating report"))
        .setContentText(tr("Das dauert meist ein bis drei Minuten.", "This usually takes one to three minutes."))
        .setProgress(0, 0, true)
        .setOngoing(true)
        .setContentIntent(open(this, null))
        .setForegroundServiceBehavior31()
        .build()

    /** Sonst zeigt Android 12 und neuer die Benachrichtigung erst nach 10 Sekunden. */
    private fun Notification.Builder.setForegroundServiceBehavior31() = apply {
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
    }

    companion object {
        private const val PROGRESS_ID = 2
        private const val RESULT_ID = 3
        private const val PROGRESS_CHANNEL = "bericht_laeuft"
        private const val RESULT_CHANNEL = "bericht_fertig"

        /** Nur vom Main-Thread verwenden. */
        private var active: ReportService? = null

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, ReportService::class.java))
            } catch (e: IllegalStateException) {
                // Der Bericht entsteht trotzdem, nur ohne Schutz im Hintergrund.
                Log.w("Lauftakt", "Berichtsdienst nicht gestartet", e)
            }
        }

        fun stopWhenIdle() {
            Handler(Looper.getMainLooper()).post { active?.stopIfIdle() }
        }

        /** [error] ist null, wenn der Bericht fertig ist. */
        fun notifyResult(context: Context, runId: Long, error: String?) {
            val notification = builder(context, RESULT_CHANNEL, tr("Fertige Berichte", "Finished reports"), NotificationManager.IMPORTANCE_DEFAULT)
                .setContentTitle(if (error == null) tr("Dein Laufbericht ist fertig", "Your running report is ready") else tr("Bericht nicht erstellt", "Report not created"))
                .setContentText(error ?: tr("Tippe, um ihn zu lesen.", "Tap to read it."))
                .setStyle(Notification.BigTextStyle().bigText(error ?: tr("Tippe, um ihn zu lesen.", "Tap to read it.")))
                .setContentIntent(open(context, runId))
                .setAutoCancel(true)
                .build()
            context.getSystemService(NotificationManager::class.java).notify("$runId", RESULT_ID, notification)
        }

        fun cancelResult(context: Context, runId: Long) =
            context.getSystemService(NotificationManager::class.java).cancel("$runId", RESULT_ID)

        /** Der Lauf, den eine angetippte Benachrichtigung öffnen soll. */
        fun runToOpen(intent: Intent?): Long? =
            intent?.data?.takeIf { it.scheme == "lauftakt" && it.host == "bericht" }?.lastPathSegment?.toLongOrNull()

        private fun open(context: Context, runId: Long?): PendingIntent {
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (runId != null) intent.data = Uri.parse("lauftakt://bericht/$runId")
            return PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_IMMUTABLE)
        }

        private fun builder(context: Context, channel: String, name: String, importance: Int): Notification.Builder {
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(channel, name, importance))
            return Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_run)
        }
    }
}
