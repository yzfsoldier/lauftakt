package de.lauftakt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import de.lauftakt.sync.Person

/** Benachrichtigungen über Freundschaftsanfragen. Welche neu sind, weiß ServerSync. */
internal object FriendNotices {
    private const val CHANNEL = "friend_requests"
    private const val ID = 4
    private val PAGE = Uri.parse("lauftakt://friends")

    fun show(context: Context, person: Person) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Freundschaftsanfragen", "Friend requests"), NotificationManager.IMPORTANCE_DEFAULT))
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).setData(PAGE)
        manager.notify(
            "${person.id}", ID,
            Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_people)
                .setContentTitle(tr("Neue Freundschaftsanfrage", "New friend request"))
                .setContentText(tr("${person.name} (@${person.username}) möchte dir folgen.", "${person.name} (@${person.username}) wants to follow you."))
                .setContentIntent(PendingIntent.getActivity(context, 2, intent, PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true).build(),
        )
    }

    fun cancel(context: Context, person: String) = context.getSystemService(NotificationManager::class.java).cancel(person, ID)

    /** Die angetippte Benachrichtigung öffnet den Bereich „Freunde“. */
    fun wasTapped(intent: Intent?) = intent?.data == PAGE
}

/** Fragt den Server regelmäßig nach neuen Anfragen, auch wenn die App nicht offen ist. */
class FriendNoticeJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        ServerSync.checkRequests(this) { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val JOB_ID = 2
        private const val EVERY_MS = 30 * 60_000L

        /** Richtet die Nachfrage ein oder beendet sie. */
        internal fun plan(context: Context, wanted: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!wanted) scheduler.cancel(JOB_ID)
            // Neu einrichten würde die Wartezeit jedes Mal von vorn beginnen.
            else if (scheduler.getPendingJob(JOB_ID) == null) scheduler.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, FriendNoticeJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(EVERY_MS).setPersisted(true).build(),
            )
        }
    }
}
