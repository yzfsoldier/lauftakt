package de.lauftakt.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.os.Build
import android.util.Log
import de.lauftakt.UpdateReceiver
import de.lauftakt.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Hält die App ohne Store aktuell. Android tauscht sie nur gegen eine Datei mit demselben
 * Signaturschlüssel aus. Gehört auf den Main-Thread.
 */
object Updater {
    private const val TAG = "Lauftakt"
    private const val CHECK_EVERY_MS = 6 * 60 * 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var status = ""
        private set
    var busy = false
        private set
    /** Neuere Version, sobald bekannt. */
    var available: Release? = null
        private set
    /** Geladen und geprüft. */
    var ready = false
        private set
    private var checkedAt = 0L
    /** Android hat eine Bestätigung verlangt; dann nicht von selbst weiter versuchen. */
    private var needsUser = false

    /** Beim Öffnen der App; [now] nach der Wanduhr. */
    fun checkIfDue(context: Context, key: String, now: Long) {
        if (ready || now - checkedAt in 0 until CHECK_EVERY_MS && (available == null || metered(context))) return
        check(context, key, now, manual = false)
    }

    fun check(context: Context, key: String, now: Long, manual: Boolean) {
        if (busy || key.isEmpty()) return
        val app = context.applicationContext
        busy = true
        status = "Suche nach Updates …"
        scope.launch {
            status = try {
                val client = ReleaseClient(key)
                val release = withContext(Dispatchers.IO) { client.latest() }
                checkedAt = now
                available = release.takeIf { it.code > BuildConfig.VERSION_CODE }
                val file = file(app, release.code)
                ready = false
                when {
                    available == null -> "Die App ist aktuell."
                    !manual && metered(app) -> "Version ${release.name} ist da und wird im WLAN geladen."
                    else -> {
                        status = "Lade Version ${release.name} …"
                        withContext(Dispatchers.IO) {
                            file.parentFile!!.run { deleteRecursively(); mkdirs() }
                            client.download(release, file)
                            verify(app, release, file)
                        }
                        ready = true
                        "Version ${release.name} ist bereit."
                    }
                }
            } catch (e: UpdateException) {
                e.message.orEmpty()
            } catch (e: IOException) {
                Log.w(TAG, "Update: ${e.javaClass.simpleName}")
                "GitHub ist nicht erreichbar."
            } catch (e: Exception) {
                Log.e(TAG, "Update", e)
                "Die Suche nach Updates ist fehlgeschlagen."
            }
            busy = false
        }
    }

    /** Nach dem Abmelden vom Server, der den Schlüssel geliefert hat. */
    fun reset() {
        available = null
        ready = false
        checkedAt = 0
        status = ""
    }

    /** Ohne Rückfrage geht es erst, wenn die App sich schon einmal selbst aktualisiert hat. */
    fun canInstallSilently(context: Context): Boolean = ready && !needsUser && Build.VERSION.SDK_INT >= 31 &&
        context.packageManager.canRequestPackageInstalls() &&
        context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName == context.packageName

    /** Beendet die App, wenn es klappt. Darf deshalb nicht während eines Laufs geschehen. */
    fun install(context: Context) {
        val release = available ?: return
        if (busy || !ready) return
        val app = context.applicationContext
        busy = true
        status = "Installiere Version ${release.name} …"
        scope.launch {
            try {
                withContext(Dispatchers.IO) { commit(app, file(app, release.code)) }
            } catch (e: Exception) {
                Log.e(TAG, "Installation", e)
                failed("Die Installation ließ sich nicht starten.")
            }
        }
    }

    private fun commit(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("lauftakt.apk", 0, file.length()).use { output ->
                    file.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                // Android ergänzt das Ergebnis, der Intent muss deshalb veränderbar sein.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val result = Intent(context, UpdateReceiver::class.java).setAction(UpdateReceiver.ACTION_RESULT)
                session.commit(PendingIntent.getBroadcast(context, id, result, flags).intentSender)
            }
        } catch (e: Exception) {
            installer.abandonSession(id)
            throw e
        }
    }

    internal fun confirmationNeeded() {
        needsUser = true
        busy = false
        status = "Bitte die Installation bestätigen."
    }

    internal fun failed(reason: String) {
        busy = false
        status = reason
    }

    internal fun clean(context: Context) {
        directory(context).deleteRecursively()
    }

    @Suppress("DEPRECATION")
    private fun verify(context: Context, release: Release, file: File) {
        val info = context.packageManager.getPackageArchiveInfo(file.path, 0)
        if (info?.packageName != context.packageName || info.longVersionCode != release.code.toLong()) {
            file.delete()
            throw UpdateException("Die geladene Datei gehört nicht zu dieser App.")
        }
    }

    private fun metered(context: Context) = context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
    private fun directory(context: Context) = File(context.cacheDir, "update")
    private fun file(context: Context, code: Int) = File(directory(context), "lauftakt-$code.apk")
}
