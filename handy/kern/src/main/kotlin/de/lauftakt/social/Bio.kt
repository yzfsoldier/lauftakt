package de.lauftakt.social

import de.lauftakt.tr
import java.text.Normalizer

/** Kurzer Text, mit dem sich jemand im Profil vorstellt. */
object Bio {
    /** Zeichen, Zeilenumbrüche zählen mit. */
    const val MAX = 150
    // Steuerzeichen außer dem Zeilenumbruch, und solche, die die Schreibrichtung des Texts danach umdrehen.
    private val HIDDEN = Regex("[\\p{Cc}\\u202a-\\u202e\\u2066-\\u2069&&[^\\n]]")

    /** Null, wenn der Text zu lang ist. */
    fun clean(text: String): String? = Normalizer.normalize(text.replace("\r\n", "\n"), Normalizer.Form.NFC).replace('\t', ' ').replace(HIDDEN, "")
        .lines().joinToString("\n") { it.trimEnd() }.replace(Regex("\n{3,}"), "\n\n").trim().takeIf { it.length <= MAX }

    fun tooLong() = tr("Die Bio darf höchstens $MAX Zeichen haben.", "The bio can have at most $MAX characters.")
}
