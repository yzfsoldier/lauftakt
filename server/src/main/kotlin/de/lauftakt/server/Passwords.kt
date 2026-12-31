package de.lauftakt.server

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Semaphore

/** Passwörter als Argon2id-Hash, mit den von OWASP empfohlenen Mindestwerten. */
object Passwords {
    const val MIN_LENGTH = 10
    const val MAX_LENGTH = 200
    private const val MEMORY_KB = 19_456
    private const val ROUNDS = 2
    private const val HASH_BYTES = 32
    private val random = SecureRandom()
    private val encoder = Base64.getEncoder().withoutPadding()

    /** Jede Berechnung braucht 19 MB; viele gleichzeitige Anmeldungen sollen den Speicher nicht füllen. */
    private val slots = Semaphore(4)

    /** Damit unbekannte Namen genauso lange dauern wie falsche Passwörter. */
    private val dummy by lazy { hash(randomToken()) }

    fun hash(password: String): String {
        val salt = ByteArray(16).also(random::nextBytes)
        val hash = compute(password, salt, MEMORY_KB, ROUNDS)
        return "\$argon2id\$v=19\$m=$MEMORY_KB,t=$ROUNDS,p=1\$${encoder.encodeToString(salt)}\$${encoder.encodeToString(hash)}"
    }

    /** Ohne [hash] immer false, braucht aber dieselbe Zeit. */
    fun verify(password: String, hash: String?): Boolean {
        val parts = (hash ?: dummy).split('$')
        val (memory, rounds) = parts[3].split(',').map { it.substringAfter('=').toInt() }
        val expected = Base64.getDecoder().decode(parts[5])
        val actual = compute(password, Base64.getDecoder().decode(parts[4]), memory, rounds)
        return MessageDigest.isEqual(expected, actual) && hash != null
    }

    /** 256 Bit Zufall, auch für Sitzungen. */
    fun randomToken(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

    /** Gut abzutippen: ohne Zeichen, die sich verwechseln lassen; rund 79 Bit Zufall. */
    fun randomCode(): String =
        (1..16).map { "abcdefghjkmnpqrstuvwxyz23456789"[random.nextInt(31)] }.chunked(4).joinToString("-") { it.joinToString("") }

    private fun compute(password: String, salt: ByteArray, memory: Int, rounds: Int): ByteArray {
        val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt).withMemoryAsKB(memory).withIterations(rounds).withParallelism(1).build()
        slots.acquire()
        try {
            return ByteArray(HASH_BYTES).also { Argon2BytesGenerator().apply { init(parameters) }.generateBytes(password.toCharArray(), it) }
        } finally {
            slots.release()
        }
    }
}
