package de.lauftakt.server

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.util.DefaultResourceRetriever
import com.nimbusds.jwt.JWT
import com.nimbusds.oauth2.sdk.AuthorizationCode
import com.nimbusds.oauth2.sdk.AuthorizationCodeGrant
import com.nimbusds.oauth2.sdk.ResponseType
import com.nimbusds.oauth2.sdk.Scope
import com.nimbusds.oauth2.sdk.TokenRequest
import com.nimbusds.oauth2.sdk.auth.ClientAuthentication
import com.nimbusds.oauth2.sdk.auth.ClientAuthenticationMethod
import com.nimbusds.oauth2.sdk.auth.ClientSecretBasic
import com.nimbusds.oauth2.sdk.auth.ClientSecretPost
import com.nimbusds.oauth2.sdk.auth.Secret
import com.nimbusds.oauth2.sdk.http.HTTPRequest
import com.nimbusds.oauth2.sdk.http.HTTPResponse
import com.nimbusds.oauth2.sdk.id.ClientID
import com.nimbusds.oauth2.sdk.id.State
import com.nimbusds.oauth2.sdk.pkce.CodeChallengeMethod
import com.nimbusds.oauth2.sdk.pkce.CodeVerifier
import com.nimbusds.oauth2.sdk.token.AccessToken
import com.nimbusds.openid.connect.sdk.AuthenticationRequest
import com.nimbusds.openid.connect.sdk.Nonce
import com.nimbusds.openid.connect.sdk.OIDCTokenResponse
import com.nimbusds.openid.connect.sdk.OIDCTokenResponseParser
import com.nimbusds.openid.connect.sdk.UserInfoRequest
import com.nimbusds.openid.connect.sdk.UserInfoResponse
import com.nimbusds.openid.connect.sdk.claims.ClaimsSet
import com.nimbusds.openid.connect.sdk.op.OIDCProviderMetadata
import com.nimbusds.openid.connect.sdk.validators.IDTokenValidator
import java.net.URI
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap

/** Wer sich beim Anbieter angemeldet hat. [groups] ist null, wenn der Anbieter keine Gruppen nennt. */
data class Person(val issuer: String, val subject: String, val name: String?, val groups: List<String>?)

/** [code] steht nach der Rückkehr in der Adresse, die Texte dazu hat die Weboberfläche. */
enum class OidcProblem(val code: String) {
    DENIED("abgelehnt"), EXPIRED("abgelaufen"), FAILED("fehlgeschlagen"), LOCKED("gesperrt"), NO_ACCOUNT("kein-konto"), TAKEN("vergeben")
}

class OidcException(val problem: OidcProblem, cause: Throwable? = null) : Exception(problem.code, cause)

/** Eine begonnene Anmeldung, bis der Browser vom Anbieter zurückkommt. */
class OidcFlow(
    internal val state: State, internal val nonce: Nonce, internal val verifier: CodeVerifier,
    /** Zeitzone des Browsers, falls ein Konto entsteht. */ val timezone: String,
    /** Zum Verknüpfen: die Sitzung, aus der es begann. */ val linkSession: Long?,
    internal val startedAt: Long,
)

/** Anmeldung über OpenID Connect mit Authorization Code und PKCE. Alle Methoden mit Netzzugriff blockieren. */
class OidcClient(private val config: OidcConfig, origin: String, private val clock: Clock = Clock.systemUTC()) {
    private val redirect = URI("$origin/api/oidc/callback")
    private val clientId = ClientID(config.clientId)
    private val secret = Secret(config.clientSecret)

    @Volatile private var provider: Provider? = null

    /** Begonnene Anmeldungen je Browser. Die Obergrenze schützt den Speicher. */
    private val flows = object : LinkedHashMap<String, OidcFlow>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, OidcFlow>) = size > 1000
    }

    /** Liefert den Schlüssel für das Cookie des Browsers und die Adresse beim Anbieter. */
    fun start(timezone: String, linkSession: Long?): Pair<String, String> {
        val metadata = provider().metadata
        val flow = OidcFlow(State(), Nonce(), CodeVerifier(), timezone, linkSession, clock.millis())
        val url = AuthenticationRequest.Builder(ResponseType.CODE, scope(metadata), clientId, redirect)
            .endpointURI(metadata.authorizationEndpointURI).state(flow.state).nonce(flow.nonce)
            .codeChallenge(flow.verifier, CodeChallengeMethod.S256).build().toURI().toString()
        val key = Passwords.randomToken()
        synchronized(flows) { flows[key] = flow }
        return key to url
    }

    /** Manche Anbieter nennen Gruppen nur auf Nachfrage, andere lehnen unbekannte Wünsche ab. Gebraucht werden sie nur für die Admins. */
    private fun scope(metadata: OIDCProviderMetadata) = Scope("openid", "profile").apply {
        if (config.adminGroup != null && metadata.scopes?.contains("groups") == true) add("groups")
    }

    /** Ohne Angabe gilt laut Standard die Übergabe im Kopf der Anfrage. */
    private fun authentication(metadata: OIDCProviderMetadata): ClientAuthentication {
        val methods = metadata.tokenEndpointAuthMethods
        return if (methods.isNullOrEmpty() || ClientAuthenticationMethod.CLIENT_SECRET_BASIC in methods || ClientAuthenticationMethod.CLIENT_SECRET_POST !in methods) ClientSecretBasic(clientId, secret)
        else ClientSecretPost(clientId, secret)
    }

    /** Gilt nur einmal, nur im selben Browser und nur kurz. */
    fun take(key: String?, state: String?): OidcFlow? {
        val flow = key?.let { synchronized(flows) { flows.remove(it) } } ?: return null
        return flow.takeIf { clock.millis() - it.startedAt < FLOW_LIFETIME_S * 1000L && state != null && it.state == State(state.ifEmpty { "-" }) }
    }

    /** Tauscht den Code gegen die Angaben zur Person und prüft Unterschrift, Anbieter, Empfänger, Ablauf und Nonce. */
    fun finish(flow: OidcFlow, code: String): Person {
        val provider = provider()
        try {
            val grant = AuthorizationCodeGrant(AuthorizationCode(code), redirect, flow.verifier)
            val request = TokenRequest.Builder(provider.metadata.tokenEndpointURI, authentication(provider.metadata), grant).build()
            val response = OIDCTokenResponseParser.parse(request.toHTTPRequest().sendSafely(follow = false))
            if (!response.indicatesSuccess()) error("Der Anbieter lehnt den Code ab: ${response.toErrorResponse().errorObject?.code}")
            val tokens = (response.toSuccessResponse() as OIDCTokenResponse).oidcTokens
            val claims = provider.validate(tokens.idToken, flow.nonce)
            // Je nach Einstellung beim Anbieter stehen Name und Gruppen nur in den Nutzerdaten.
            val more = if (claims.groups() != null && claims.username() != null) null else provider.details(tokens.accessToken, claims.subject.value)
            return Person(claims.issuer.value, claims.subject.value, claims.username() ?: more?.username() ?: claims.otherName() ?: more?.otherName(), claims.groups() ?: more?.groups())
        } catch (e: Exception) {
            throw OidcException(OidcProblem.FAILED, e)
        }
    }

    private fun provider(): Provider {
        provider?.takeIf { clock.millis() - it.loadedAt < 3_600_000 }?.let { return it }
        return try {
            Provider(load(), clock.millis()).also { provider = it }
        } catch (e: Exception) {
            throw OidcException(OidcProblem.FAILED, e)
        }
    }

    private fun load(): OIDCProviderMetadata {
        val response = HTTPRequest(HTTPRequest.Method.GET, URI("${config.issuer}/.well-known/openid-configuration")).sendSafely()
        response.ensureStatusCode(200)
        val metadata = OIDCProviderMetadata.parse(response.body)
        // Manche Anbieter, etwa Authentik, können für alle Anwendungen denselben Namen nennen, etwa https://auth.example.de/.
        check(config.issuer == metadata.issuer.value.trimEnd('/') || config.issuer.startsWith(metadata.issuer.value.trimEnd('/') + "/")) {
            "OIDC_ISSUER ist ${config.issuer}, der Anbieter nennt sich ${metadata.issuer}"
        }
        checkNotNull(metadata.authorizationEndpointURI)
        checkNotNull(metadata.tokenEndpointURI)
        return metadata
    }

    private inner class Provider(val metadata: OIDCProviderMetadata, val loadedAt: Long) {
        /** Hält auch die Schlüssel des Anbieters vor. */
        private val validators = ConcurrentHashMap<JWSAlgorithm, IDTokenValidator>()

        fun validate(token: JWT, nonce: Nonce) = validators.computeIfAbsent(JWSAlgorithm.parse(token.header.algorithm.name)) { algorithm ->
            when (algorithm) {
                // Ohne Signaturschlüssel unterschreibt etwa Authentik mit dem Client Secret.
                in JWSAlgorithm.Family.HMAC_SHA -> IDTokenValidator(metadata.issuer, clientId, algorithm, secret)
                in JWSAlgorithm.Family.RSA, in JWSAlgorithm.Family.EC ->
                    IDTokenValidator(metadata.issuer, clientId, algorithm, metadata.jwkSetURI.toURL(), DefaultResourceRetriever(TIMEOUT_MS, TIMEOUT_MS, 100_000))
                else -> error("Signatur $algorithm wird nicht angenommen")
            }
        }.validate(token, nonce)

        fun details(token: AccessToken, subject: String): ClaimsSet? {
            val uri = metadata.userInfoEndpointURI ?: return null
            val response = UserInfoResponse.parse(UserInfoRequest(uri, token).toHTTPRequest().sendSafely(follow = false))
            return response.takeIf { it.indicatesSuccess() }?.toSuccessResponse()?.userInfo?.takeIf { it.subject.value == subject }
        }
    }

    private fun ClaimsSet.text(claim: String): String? = getStringClaim(claim)?.takeIf { it.isNotBlank() }
    private fun ClaimsSet.username() = text("preferred_username")

    /** Nicht jeder Anbieter kennt Benutzernamen. */
    private fun ClaimsSet.otherName() = text("nickname") ?: text("name")

    /** Eine einzelne Gruppe kommt mancherorts ohne Liste. */
    private fun ClaimsSet.groups(): List<String>? = when (val groups = getClaim("groups")) {
        is List<*> -> groups.filterIsInstance<String>()
        is String -> listOf(groups)
        else -> null
    }

    private fun HTTPRequest.sendSafely(follow: Boolean = true): HTTPResponse {
        connectTimeout = TIMEOUT_MS
        readTimeout = TIMEOUT_MS
        followRedirects = follow
        return send()
    }

    companion object {
        const val FLOW_LIFETIME_S = 600
        private const val TIMEOUT_MS = 8_000
    }
}
