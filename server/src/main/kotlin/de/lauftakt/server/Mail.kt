package de.lauftakt.server

import de.lauftakt.tr
import jakarta.activation.DataHandler
import jakarta.mail.Authenticator
import jakarta.mail.Message
import jakarta.mail.MessagingException
import jakarta.mail.Part
import jakarta.mail.PasswordAuthentication
import jakarta.mail.Session
import jakarta.mail.Transport
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import jakarta.mail.util.ByteArrayDataSource
import org.slf4j.LoggerFactory
import java.util.Date
import java.util.Properties

class MailException(cause: Exception) : Exception(cause)

/** Verschickt Mails als Text und gestaltet über den eingestellten SMTP-Server. Blockiert, höchstens wenige Sekunden je Schritt. */
class Mailer(private val config: MailConfig, private val origin: String) {
    private val session = Session.getInstance(
        Properties().apply {
            put("mail.transport.protocol", "smtp")
            put("mail.smtp.host", config.host)
            put("mail.smtp.port", "${config.port}")
            put("mail.smtp.auth", "${config.user != null}")
            put("mail.smtp.ssl.enable", "${config.encryption == Encryption.TLS}")
            // Verschlüsselung nicht nur anbieten: Ohne sie geht keine Mail und kein Passwort hinaus.
            put("mail.smtp.starttls.enable", "${config.encryption == Encryption.STARTTLS}")
            put("mail.smtp.starttls.required", "${config.encryption == Encryption.STARTTLS}")
            put("mail.smtp.ssl.checkserveridentity", "true")
            for (step in listOf("connectiontimeout", "timeout", "writetimeout")) put("mail.smtp.$step", "10000")
            // Sonst stünden Nutzer- und Rechnername des Containers in der Mail.
            put("mail.from", config.from.address)
            put("mail.smtp.localhost", origin.substringAfter("://").substringBefore(':'))
        },
        object : Authenticator() {
            override fun getPasswordAuthentication() = PasswordAuthentication(config.user, config.password)
        },
    )

    fun send(to: String, letter: Letter) {
        try {
            val message = MimeMessage(session)
            message.setFrom(config.from)
            message.setRecipient(Message.RecipientType.TO, InternetAddress(to, true))
            message.setSubject(letter.subject, "UTF-8")
            // Das Mailprogramm nimmt die letzte Fassung, die es versteht.
            message.setContent(MimeMultipart("alternative", MimeBodyPart().apply { setText(letter.text(origin), "UTF-8") }, MimeBodyPart().apply { setContent(designed(letter)) }))
            message.setHeader("Auto-Submitted", "auto-generated")
            message.sentDate = Date()
            Transport.send(message)
        } catch (e: MessagingException) {
            // Ohne Empfänger; der steht teils in der Meldung selbst.
            log.warn("Mail nicht verschickt: {}: {}", e.javaClass.simpleName, e.message?.replace(to, "…"))
            throw MailException(e)
        }
    }

    private fun designed(letter: Letter) = MimeMultipart(
        "related",
        MimeBodyPart().apply { setText(letter.html(origin), "UTF-8", "html") },
        MimeBodyPart().apply {
            dataHandler = DataHandler(ByteArrayDataSource(LOGO, "image/png"))
            contentID = "<${Letter.LOGO}>"
            disposition = Part.INLINE
            fileName = "logo.png"
        },
    )

    companion object {
        private val LOGO = Mailer::class.java.getResource("/mail/logo.png")!!.readBytes()
        private val log = LoggerFactory.getLogger(Mailer::class.java)
        private val ADDRESS = Regex("[^\\s@<>\"(),:;\\[\\]\\\\]{1,64}@[^\\s@<>\"(),:;\\[\\]\\\\]+\\.[^\\s@<>\"(),:;.\\[\\]\\\\]{2,}")

        /** Groß- und Kleinschreibung zählt nicht, damit jede Adresse nur zu einem Konto gehört. */
        fun address(text: String): String = Accounts.normalize(text).takeIf { it.length <= 254 && ADDRESS.matches(it) }
            ?: throw InvalidInput(tr("Das ist keine gültige E-Mail-Adresse.", "This is not a valid email address."))
    }
}
