package de.lauftakt.test

import android.Manifest
import android.content.Intent
import de.lauftakt.test.update.Release
import de.lauftakt.test.update.ReleaseClient
import de.lauftakt.test.update.UpdateException
import de.lauftakt.test.update.Updater
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class UpdateTest {
    private val content = ByteArray(200_000) { (it * 7).toByte() }
    private val sum = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
    private val asset = "https://api.github.com/repos/yzfsoldier/lauftakt/releases/assets/5"

    private fun json(name: String = "lauftakt-99.apk", url: String = asset, digest: String = "sha256:$sum") =
        """{"tag_name":"v1.2","body":"- Neu","assets":[{"name":"liesmich.txt","url":"x","size":1},
            {"name":"$name","url":"$url","size":${content.size},"digest":"$digest"}]}"""

    private class Answer(url: URL, val status: Int, val body: ByteArray, val location: String?) : HttpURLConnection(url) {
        val sent = HashMap<String, String>()
        override fun setRequestProperty(key: String, value: String) { sent[key] = value }
        override fun getResponseCode() = status
        override fun getHeaderField(name: String) = if (name == "Location") location else null
        override fun getInputStream() = ByteArrayInputStream(body)
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
    }

    private val requests = ArrayList<Answer>()
    private fun client(vararg answers: Triple<Int, ByteArray, String?>): ReleaseClient {
        val left = ArrayDeque(answers.toList())
        return ReleaseClient("geheim") { url -> left.removeFirst().let { Answer(url, it.first, it.second, it.third) }.also { requests += it } }
    }

    @Test fun releaseIsRead() {
        val release = client(Triple(200, json().toByteArray(), null)).latest()
        assertEquals(Release(99, "1.2", "- Neu", asset, content.size.toLong(), sum), release)
        assertEquals("Bearer geheim", requests.single().sent["Authorization"])
        for (bad in listOf(json(name = "andere.apk"), json(url = "https://example.org/a"), json(digest = ""), "{}", "x")) {
            assertThrows(UpdateException::class.java) { ReleaseClient.parse(bad) }
        }
    }

    @Test fun keyIsNotSentToTheFileServer() {
        val target = File.createTempFile("update", ".apk")
        val release = ReleaseClient.parse(json())
        client(Triple(302, ByteArray(0), "https://files.example/x?sig=1"), Triple(200, content, null)).download(release, target)
        assertArrayEquals(content, target.readBytes())
        assertEquals("Bearer geheim", requests[0].sent["Authorization"])
        assertNull(requests[1].sent["Authorization"])
        target.delete()
    }

    @Test fun damagedOrInsecureDownloadsAreRejected() {
        val target = File.createTempFile("update", ".apk")
        val release = ReleaseClient.parse(json())
        for (bad in listOf(content.copyOf(1000), content + 1, content.clone().also { it[5] = 0 })) {
            assertThrows(UpdateException::class.java) { client(Triple(200, bad, null)).download(release, target) }
            assertFalse(target.exists())
        }
        assertThrows(UpdateException::class.java) {
            client(Triple(302, ByteArray(0), "http://files.example/x")).download(release, target)
        }
    }

    @Test fun problemsAreExplained() {
        for ((status, text) in mapOf(401 to "abgelaufen", 403 to "Read-only", 404 to "Keine Veröffentlichung", 500 to "500")) {
            val e = assertThrows(UpdateException::class.java) { client(Triple(status, ByteArray(0), null)).latest() }
            assertTrue(e.message, text in e.message!!)
        }
    }

    @Test fun standbyReturnsAfterUpdate() {
        val context = RuntimeEnvironment.getApplication()
        val replaced = Intent(Intent.ACTION_MY_PACKAGE_REPLACED)
        Settings(context).setAutoStart(false)
        UpdateReceiver().onReceive(context, replaced)
        assertNull(shadowOf(context).nextStartedService)
        Settings(context).setAutoStart(true)
        UpdateReceiver().onReceive(context, replaced)
        assertEquals(WatchService.ACTION_STANDBY, shadowOf(context).nextStartedService.action)
    }

    @Test fun nothingIsInstalledWithoutUpdate() {
        val context = RuntimeEnvironment.getApplication()
        assertFalse(Updater.canInstallSilently(context))
        Updater.install(context)
        assertFalse(Updater.busy)
        assertTrue(Manifest.permission.REQUEST_INSTALL_PACKAGES in context.packageManager
            .getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions!!)
    }
}
