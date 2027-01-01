package de.lauftakt.social

/** Wer etwas von einem Konto sehen darf. [key] steht in der Datenbank und in den Adressen. */
enum class Audience(val key: String) {
    /** Jeder mit einem Konto auf diesem Server, nicht das ganze Internet. */
    EVERYONE("everyone"),
    FOLLOWERS("followers"),
    ME("me");

    companion object { fun of(key: String) = entries.find { it.key == key } }
}

/** Datenschutz eines Kontos. Die Vorgabe ist die strengste, mehr gibt nur der Nutzer selbst frei. */
data class Privacy(
    val runs: Audience = Audience.ME, /** Jeder darf folgen; sonst muss der Nutzer jede Anfrage annehmen. */ val open: Boolean = false,
    /** Profilbild; null nur in der App bei Servern vor 0.26. */ val picture: Audience? = Audience.ME,
    /** Text im Profil; null nur in der App bei Servern vor 0.27. */ val bio: Audience? = Audience.ME,
)
