package de.lauftakt

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import de.lauftakt.update.Updater

/** Nimmt das Ergebnis der Installation entgegen und stellt danach die Bereitschaft wieder her. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                Updater.clean(context)
                // Das Update hat den Dienst beendet; ohne ihn würde der nächste Lauf nicht erkannt.
                if (Settings(context).autoStart()) try {
                    context.startForegroundService(Intent(context, WatchService::class.java).setAction(WatchService.ACTION_STANDBY))
                } catch (e: IllegalStateException) {
                    Log.w("Lauftakt", "Bereitschaft nach dem Update nicht möglich", e)
                }
            }
            ACTION_RESULT -> result(context, intent)
        }
    }

    private fun result(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                Updater.confirmationNeeded()
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                // Aus dem Hintergrund lässt Android das nicht zu; dann bleibt der Knopf in den Einstellungen.
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.failed(tr("Installation abgebrochen.", "Installation cancelled."))
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                Updater.failed(tr("Android lehnt das Update ab, vermutlich passt die Signatur nicht.", "Android rejects the update, probably because the signature does not match."))
            PackageInstaller.STATUS_FAILURE_STORAGE -> Updater.failed(tr("Zu wenig Speicherplatz.", "Not enough storage space."))
            else -> Updater.failed(tr("Installation fehlgeschlagen (Status $status).", "Installation failed (status $status)."))
        }
    }

    companion object { const val ACTION_RESULT = "de.lauftakt.UPDATE_ERGEBNIS" }
}
