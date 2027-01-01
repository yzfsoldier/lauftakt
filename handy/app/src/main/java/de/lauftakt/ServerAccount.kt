package de.lauftakt

import de.lauftakt.social.Audience
import de.lauftakt.social.Privacy
import de.lauftakt.sync.RemoteProfile
import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import de.lauftakt.social.MailBlock
import de.lauftakt.social.Notice
import de.lauftakt.social.Notices
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

/** Verschlüsselt den Schlüssel für den Server. In Tests ersetzbar, dort gibt es keinen Android Keystore. */
internal interface Vault {
    fun encrypt(text: String): String
    /** Null, wenn der Keystore den Schlüssel dazu verloren hat. */
    fun decrypt(text: String): String?
}

internal object KeystoreVault : Vault {
    private const val ALIAS = "lauftakt-server"
    private const val IV_BYTES = 12

    override fun encrypt(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key() ?: create()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    override fun decrypt(text: String): String? = try {
        val bytes = Base64.decode(text, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
    } catch (e: GeneralSecurityException) {
        Log.w("Lauftakt", "Schlüssel für den Server nicht lesbar", e)
        null
    }

    private fun key() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(ALIAS, null) as SecretKey?

    private fun create(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
        init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
        )
    }.generateKey()
}

/** Anmeldung am eigenen Server, dauerhaft gespeichert. */
internal class ServerAccount(context: Context, private val vault: Vault) {
    /** Eine im Browser begonnene Anmeldung. */
    class Login(val address: String, val verifier: String, val state: String)

    private val prefs = context.getSharedPreferences("server", Context.MODE_PRIVATE)

    /** Bleibt nach dem Abmelden stehen, um das erneute Anmelden zu erleichtern. */
    val address: String get() = prefs.getString("adresse", "").orEmpty()
    val user: String get() = prefs.getString("nutzer", "").orEmpty()
    /** Vorname vom Server, sonst der Benutzername. Nur zum Anzeigen: Das Konto erkennt die App an [user]. */
    val shownName: String get() = prefs.getString("vorname", "").orEmpty().ifEmpty { user }
    /** Zuletzt vom Server erhalten; null, wenn er kein Profil kennt. */
    val profile: RemoteProfile?
        get() = if (confirmed && prefs.contains("profil_bild")) RemoteProfile(user, prefs.getString("vorname", "").orEmpty(), prefs.getString("nachname", "").orEmpty(), prefs.getLong("profil_bild", 0), prefs.getString("zeitzone", "").orEmpty(),
            prefs.getString("run_audience", null)?.let(Audience::of)?.let { Privacy(it, prefs.getBoolean("open_account", false), prefs.getString("picture_audience", null)?.let(Audience::of), prefs.getString("bio_audience", null)?.let(Audience::of)) }, prefs.getString("bio", null)) else null

    /** Server vor 0.13 kennen nur den Vornamen. */
    fun setProfile(profile: RemoteProfile?, firstName: String = profile?.firstName.orEmpty()) = prefs.edit().apply {
        putString("vorname", firstName)
        val privacy = profile?.privacy
        putString("bio", profile?.bio).putString("bio_audience", privacy?.bio?.key)
        privacy?.picture.let { if (it == null) remove("picture_audience") else putString("picture_audience", it.key) }
        if (privacy == null) remove("run_audience").remove("open_account") else putString("run_audience", privacy.runs.key).putBoolean("open_account", privacy.open)
        if (profile == null) remove("nachname").remove("profil_bild").remove("zeitzone") else putString("nachname", profile.lastName).putLong("profil_bild", profile.picture).putString("zeitzone", profile.timezone)
    }.apply()
    val connected: Boolean get() = prefs.contains("schluessel")
    /** Der Nutzer hat dem Hochladen nach der Vorschau zugestimmt. */
    val confirmed: Boolean get() = connected && prefs.getBoolean("bestaetigt", false)
    /** Er hat auch dem Abgleich in beide Richtungen zugestimmt (ab App 0.35). */
    val twoWay: Boolean get() = confirmed && prefs.getBoolean("beide_richtungen", false)
    /** Konto, in das die Läufe dieses Handys zuletzt hochgeladen wurden. */
    // App 0.41 hat ihn auf Englisch anders geschrieben. Namen enthalten keine Leerzeichen, der Ersatz trifft also nur das Bindewort.
    val owner: String get() = prefs.getString("besitzer", "").orEmpty().replace(" on ", " auf ")
    /** Wird gespeichert und verglichen, hängt deshalb nicht von der Sprache ab. */
    val account: String get() = "$user auf ${address.removePrefix("https://")}"

    /** Schlüssel für die Karte von CARTO, leer für OpenStreetMap. Ihn liefert nur der Server. */
    var mapKey: String
        get() = if (connected) prefs.getString("karte", "").orEmpty() else ""
        set(value) = prefs.edit().putString("karte", value).apply()

    /** Der Server erstellt KI-Berichte. */
    var reports: Boolean
        get() = confirmed && prefs.getBoolean("berichte", false)
        set(value) = prefs.edit().putBoolean("berichte", value).apply()

    /** Schlüssel für Updates von GitHub, leer ohne. Er kann das private Repository lesen, liegt also verschlüsselt. */
    var updateKey: String
        get() = prefs.getString("updates", null)?.let(vault::decrypt).orEmpty()
        set(value) {
            if (value == updateKey) return
            prefs.edit().apply { if (value.isEmpty()) remove("updates") else putString("updates", vault.encrypt(value)) }.apply()
        }
    /** Ohne zu entschlüsseln, für die laufende Anzeige. */
    val hasUpdateKey: Boolean get() = prefs.contains("updates")

    /** Der Server zeigt der App seinen Papierkorb. */
    var trash: Boolean
        get() = confirmed && prefs.getBoolean("papierkorb", false)
        set(value) = prefs.edit().putBoolean("papierkorb", value).apply()

    /** null bei Servern vor 0.26. */
    var notices: Notices?
        get() = if (confirmed) prefs.getString("follow_notice", null)?.let(Notice::of)?.let { Notices(it, prefs.getString("notice_address", null), prefs.getString("notice_blocked", null)?.let(MailBlock::of)) } else null
        set(value) = prefs.edit().putString("follow_notice", value?.follow?.key).putString("notice_address", value?.address).putString("notice_blocked", value?.blocked?.key).apply()

    /** Wem ein Lauf gefällt, nach seiner Kennung. */
    var likes: Map<Long, List<String>>
        get() = prefs.getString("likes", null)?.takeIf { confirmed }?.let(::JSONObject)?.let { o -> o.keys().asSequence().associate { run -> run.toLong() to o.getJSONArray(run).let { a -> (0 until a.length()).map(a::getString) } } }.orEmpty()
        set(value) = prefs.edit().putString("likes", JSONObject(value.entries.associate { (run, names) -> "$run" to JSONArray(names) }).toString().takeIf { value.isNotEmpty() }).apply()

    /** Kennungen der Anfragen, von denen der Nutzer schon weiß. */
    var knownRequests: Set<String>
        get() = prefs.getStringSet("known_requests", null).orEmpty().toSet()
        set(value) = prefs.edit().putStringSet("known_requests", value).apply()

    /** Offene Anfragen zum Folgen; null, wenn der Server keine anderen Leute zeigt. */
    var requests: Int?
        get() = if (confirmed && prefs.contains("follow_requests")) prefs.getInt("follow_requests", 0) else null
        set(value) = prefs.edit().apply { if (value == null) remove("follow_requests") else putInt("follow_requests", value) }.apply()

    /** Der Server kennt den Feed. */
    var feed: Boolean
        get() = confirmed && prefs.getBoolean("feed", false)
        set(value) = prefs.edit().putBoolean("feed", value).apply()

    /** Der Server kann Läufe per Link teilen. */
    var sharing: Boolean
        get() = confirmed && prefs.getBoolean("teilen", false)
        set(value) = prefs.edit().putBoolean("teilen", value).apply()

    fun token(): String? = prefs.getString("schluessel", null)?.let(vault::decrypt)

    /** Merkt sich die Anfrage, denn Android kann die App beenden, während der Browser offen ist. Liefert dessen Adresse. */
    fun begin(address: String, device: String): Uri {
        val verifier = random()
        val state = random()
        prefs.edit().putString("adresse", address).putString("anmeldung_geheimnis", verifier).putString("anmeldung_kennung", state).apply()
        val challenge = encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        return Uri.parse("$address/app").buildUpon().appendQueryParameter("challenge", challenge)
            .appendQueryParameter("state", state).appendQueryParameter("device", device).build()
    }

    /** Gilt nur einmal. */
    fun takeLogin(): Login? {
        val login = Login(address, prefs.getString("anmeldung_geheimnis", null) ?: return null, prefs.getString("anmeldung_kennung", null) ?: return null)
        prefs.edit().remove("anmeldung_geheimnis").remove("anmeldung_kennung").apply()
        return login
    }

    fun connect(token: String, user: String) {
        prefs.edit().putString("schluessel", vault.encrypt(token)).putString("nutzer", user).remove("vorname").remove("nachname").remove("profil_bild").putBoolean("bestaetigt", false).remove("beide_richtungen").apply()
    }

    fun confirm() {
        prefs.edit().putBoolean("bestaetigt", true).putBoolean("beide_richtungen", true).putString("besitzer", account).apply()
    }

    fun disconnect() {
        prefs.edit().remove("schluessel").remove("bestaetigt").remove("beide_richtungen").remove("karte").remove("berichte").remove("updates").remove("teilen").remove("vorname").remove("nachname").remove("profil_bild")
            .remove("follow_requests").remove("follow_notice").remove("notice_address").remove("notice_blocked").remove("known_requests").remove("likes").remove("feed").apply()
    }

    private fun random() = encode(ByteArray(32).also(SecureRandom()::nextBytes))
    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
}
