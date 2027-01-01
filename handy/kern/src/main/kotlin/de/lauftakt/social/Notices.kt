package de.lauftakt.social

/** Wie ein Konto von etwas erfährt. [key] steht in der Datenbank und in den Adressen. */
enum class Notice(val key: String, /** Die App auf dem Handy meldet es. */ val app: Boolean, /** Der Server schickt eine Mail. */ val email: Boolean) {
    OFF("off", false, false), APP("app", true, false), EMAIL("email", false, true), BOTH("both", true, true);

    companion object { fun of(key: String) = entries.find { it.key == key } }
}

/** Benachrichtigungen eines Kontos. [follow] gilt für Anfragen zum Folgen. */
data class Notices(val follow: Notice = Notice.APP, /** Dorthin gehen Mails. */ val address: String? = null, /** Weshalb keine Mails gehen, sonst null. */ val blocked: MailBlock? = null)

enum class MailBlock(val key: String) {
    /** Der Server kann keine Mails verschicken. */ SERVER("server"),
    /** Es fehlt nur die Adresse. */ ADDRESS("address"),
    /** Konten ohne Passwort können keine Adresse hinterlegen. */ PASSWORD("password");

    companion object { fun of(key: String) = entries.find { it.key == key } }
}
