package de.lauftakt.social

/** Wer die Läufe eines Kontos sehen darf. [key] steht in der Datenbank und in den Adressen. */
enum class Audience(val key: String) {
    /** Jeder mit einem Konto auf diesem Server, nicht das ganze Internet. */
    EVERYONE("everyone"),
    FOLLOWERS("followers"),
    ME("me");

    companion object { fun of(key: String) = entries.find { it.key == key } }
}

/** Datenschutz eines Kontos. Die Vorgabe ist die strengste, mehr gibt nur der Nutzer selbst frei. */
data class Privacy(val runs: Audience = Audience.ME, /** Jeder darf folgen; sonst muss der Nutzer jede Anfrage annehmen. */ val open: Boolean = false)
