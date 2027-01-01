package de.lauftakt.server

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.Date

/** Anbieter für OpenID Connect, der verschiedene Eigenheiten nachahmen kann. Er bestätigt jede Anmeldung sofort. */
class FakeProvider(port: Int = 0) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("localhost", port), 0)
    private val key: RSAKey = RSAKeyGenerator(2048).keyID("1").generate()
    val issuer = "http://localhost:${server.address.port}/application/o/lauftakt/"
    val config = OidcConfig(issuer.trimEnd('/'), "lauftakt", SECRET)

    var subject = "1"
    var name: String? = "Alex"
    var groups: Any? = emptyList<String>()
    /** Statt preferred_username. */ var nameClaim = "preferred_username"
    /** Weitere Angaben in der Beschreibung des Anbieters, mit Komma am Anfang. */ var extra = ""
    var scope = ""
    /** Nimmt das Client Secret nur im Inhalt der Anfrage an. */ var secretInBody = false
    var claimsInToken = true
    var signingKey = key
    var algorithm: JWSAlgorithm = JWSAlgorithm.RS256
    var announced = issuer
    var tamper: (JWTClaimsSet.Builder) -> Unit = {}

    private val codes = mutableMapOf<String, Map<String, String>>()

    init {
        val path = "/application/o/lauftakt"
        route("$path/.well-known/openid-configuration") {
            json(
                """{"issuer":"$announced","authorization_endpoint":"${issuer}authorize","token_endpoint":"${issuer}token","userinfo_endpoint":"${issuer}userinfo",
                   "jwks_uri":"${issuer}jwks","subject_types_supported":["public"],"response_types_supported":["code"],"id_token_signing_alg_values_supported":["RS256"]$extra}""",
            )
        }
        route("$path/jwks") { json(JWKSet(key.toPublicJWK()).toString()) }
        route("$path/authorize") {
            val request = parameters(requestURI.rawQuery)
            responseHeaders.add("Location", "${request["redirect_uri"]}?code=${authorize(request)}&state=${request["state"]}")
            sendResponseHeaders(302, -1)
        }
        route("$path/token") {
            val body = parameters(requestBody.readBytes().decodeToString())
            val request = codes.remove(body["code"])
            val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(body["code_verifier"].orEmpty().toByteArray()))
            val login = "Basic " + Base64.getEncoder().encodeToString("lauftakt:$SECRET".toByteArray())
            if (request == null || request["code_challenge"] != challenge || request["code_challenge_method"] != "S256" ||
                request["redirect_uri"] != body["redirect_uri"] || (if (secretInBody) body["client_id"] != "lauftakt" || body["client_secret"] != SECRET || "Authorization" in requestHeaders else requestHeaders.getFirst("Authorization") != login)
            ) {
                json("""{"error":"invalid_grant"}""", 400)
            } else {
                json("""{"access_token":"zugang","token_type":"Bearer","expires_in":300,"id_token":"${token(request["nonce"])}"}""")
            }
        }
        route("$path/userinfo") { json(claims(JWTClaimsSet.Builder().subject(subject)).build().toString()) }
        server.start()
    }

    /** Was der Browser beim Anbieter erledigt; liefert den Code. */
    fun authorize(request: Map<String, String>): String {
        check(request["client_id"] == "lauftakt" && request["response_type"] == "code" && "openid" in request["scope"]!!.split(' '))
        scope = request["scope"]!!
        return "code-${codes.size}-${System.nanoTime()}".also { codes[it] = request }
    }

    private fun token(nonce: String?): String {
        val now = System.currentTimeMillis()
        val claims = JWTClaimsSet.Builder().issuer(announced).subject(subject).audience("lauftakt").claim("nonce", nonce)
            .issueTime(Date(now)).expirationTime(Date(now + 300_000))
        if (claimsInToken) claims(claims)
        tamper(claims)
        val withSecret = algorithm == JWSAlgorithm.HS256
        val signer = if (withSecret) MACSigner(SECRET) else RSASSASigner(signingKey)
        return SignedJWT(JWSHeader.Builder(algorithm).keyID(if (withSecret) null else "1").build(), claims.build()).apply { sign(signer) }.serialize()
    }

    private fun claims(builder: JWTClaimsSet.Builder) = builder.claim(nameClaim, name).claim("groups", groups)

    private fun route(path: String, answer: HttpExchange.() -> Unit) {
        server.createContext(path) { exchange -> exchange.use { it.answer() } }
    }

    private fun HttpExchange.json(text: String, status: Int = 200) {
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, text.toByteArray().size.toLong())
        responseBody.write(text.toByteArray())
    }

    override fun close() = server.stop(0)

    companion object {
        const val SECRET = "nur-zum-testen-nur-zum-testen-nur-zum-testen"

        fun parameters(query: String) = query.split('&').associate { part ->
            part.substringBefore('=') to URLDecoder.decode(part.substringAfter('=', ""), Charsets.UTF_8)
        }

        /** Zum Ausprobieren der Weboberfläche im Browser. */
        @JvmStatic fun main(args: Array<String>) {
            FakeProvider(args[0].toInt()).groups = listOf("lauftakt-admins")
        }
    }
}
