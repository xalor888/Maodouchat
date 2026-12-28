package com.maodouchat.server.auth

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigInteger
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.net.http.HttpTimeoutException
import java.security.KeyPairGenerator
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OidcProviderClientTest {
    private val issuer = "https://auth.example.com/application/o/maodouchat"
    private val authEndpoint = "$issuer/authorize"
    private val tokenEndpoint = "$issuer/token"
    private val jwksUri = "$issuer/jwks"
    private val clientId = "maodouchat-client"
    private val clientSecret = "super-secret-client-value"
    private val redirectUri = "https://chat.example.com/api/auth/oidc/callback"
    private val nonce = "nonce-value-123"
    private val baseNowMs = 1_700_000_000_000L
    private val baseNowSec = baseNowMs / 1_000L

    private fun defaultConfig(
        issuerOverride: String = issuer,
        allowLoopbackHttp: Boolean = false,
        cacheTtlMs: Long = DEFAULT_OIDC_CACHE_TTL_MS,
        timeoutMs: Long = DEFAULT_OIDC_HTTP_TIMEOUT_MS,
        maxResponseBytes: Int = DEFAULT_OIDC_MAX_RESPONSE_BYTES,
        jwksForceRefreshCooldownMs: Long = 0L,
    ) = OidcClientConfig(
        issuer = issuerOverride,
        clientId = clientId,
        clientSecret = clientSecret,
        redirectUri = redirectUri,
        allowLoopbackHttp = allowLoopbackHttp,
        cacheTtlMs = cacheTtlMs,
        timeoutMs = timeoutMs,
        maxResponseBytes = maxResponseBytes,
        jwksForceRefreshCooldownMs = jwksForceRefreshCooldownMs,
    )

    private fun discoveryJson(
        issuerValue: String = issuer,
        authValue: String = authEndpoint,
        tokenValue: String = tokenEndpoint,
        jwksValue: String = jwksUri,
    ): String = buildJsonObject {
        put("issuer", issuerValue)
        put("authorization_endpoint", authValue)
        put("token_endpoint", tokenValue)
        put("jwks_uri", jwksValue)
    }.toString()

    private class FakeTransport(
        private val onGet: (String) -> OidcHttpResponse = { error("Unexpected GET: $it") },
        private val onPostForm: (String, Map<String, String>) -> OidcHttpResponse = { url, _ ->
            error("Unexpected POST: $url")
        },
    ) : OidcHttpTransport {
        val getUrls = mutableListOf<String>()
        val postCalls = mutableListOf<Pair<String, Map<String, String>>>()

        override fun get(url: String): OidcHttpResponse {
            getUrls += url
            return onGet(url)
        }

        override fun postForm(url: String, fields: Map<String, String>): OidcHttpResponse {
            postCalls += url to fields.toMap()
            return onPostForm(url, fields)
        }
    }

    private fun jsonResponse(statusCode: Int, json: String): OidcHttpResponse =
        OidcHttpResponse(
            statusCode = statusCode,
            body = json.toByteArray(Charsets.UTF_8),
            contentType = "application/json",
        )

    private fun generateRsaKeyPair(): Pair<RSAPublicKey, RSAPrivateKey> {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        return pair.public as RSAPublicKey to pair.private as RSAPrivateKey
    }

    private fun generateEcKeyPair(): Pair<ECPublicKey, ECPrivateKey> {
        val pair = KeyPairGenerator.getInstance("EC")
            .apply { initialize(ECGenParameterSpec("secp256r1")) }
            .generateKeyPair()
        return pair.public as ECPublicKey to pair.private as ECPrivateKey
    }

    private fun rsaJwk(kid: String, pub: RSAPublicKey) = buildJsonObject {
        put("kty", "RSA")
        put("use", "sig")
        put("kid", kid)
        put("alg", "RS256")
        put("n", toBase64UrlUnsigned(pub.modulus))
        put("e", toBase64UrlUnsigned(pub.publicExponent))
    }

    private fun ecJwk(kid: String, pub: ECPublicKey) = buildJsonObject {
        put("kty", "EC")
        put("use", "sig")
        put("kid", kid)
        put("alg", "ES256")
        put("crv", "P-256")
        put("x", toBase64UrlFixed(pub.w.affineX, 32))
        put("y", toBase64UrlFixed(pub.w.affineY, 32))
    }

    private fun jwksDoc(vararg keys: kotlinx.serialization.json.JsonObject): String =
        buildJsonObject {
            put("keys", buildJsonArray { keys.forEach(::add) })
        }.toString()

    private fun toBase64UrlUnsigned(value: BigInteger): String {
        val raw = value.toByteArray()
        val unsigned = if (raw.size > 1 && raw[0] == 0.toByte()) raw.copyOfRange(1, raw.size) else raw
        return Base64.getUrlEncoder().withoutPadding().encodeToString(unsigned)
    }

    private fun toBase64UrlFixed(value: BigInteger, sizeBytes: Int): String {
        val raw = value.toByteArray()
        val unsigned = if (raw.size > 1 && raw[0] == 0.toByte()) raw.copyOfRange(1, raw.size) else raw
        val padded = ByteArray(sizeBytes)
        val start = sizeBytes - unsigned.size
        require(start >= 0)
        unsigned.copyInto(padded, destinationOffset = start)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(padded)
    }

    @Test
    fun `discover parses metadata and normalizes trailing slashes and caches with TTL`() {
        var now = baseNowMs
        val transport = FakeTransport(
            onGet = { jsonResponse(200, discoveryJson(issuerValue = "$issuer/")) },
        )
        val client = OidcProviderClient(
            config = defaultConfig(issuerOverride = "HTTPS://auth.example.com/application/o/maodouchat///"),
            http = transport,
            clockMs = { now },
        )

        val first = assertIs<OidcProviderResult.Ok<OidcProviderMetadata>>(client.discover())
        assertEquals(issuer, first.value.issuer)
        assertEquals(authEndpoint, first.value.authorizationEndpoint)
        assertEquals(tokenEndpoint, first.value.tokenEndpoint)
        assertEquals(jwksUri, first.value.jwksUri)
        assertEquals(listOf("$issuer/.well-known/openid-configuration"), transport.getUrls)

        // Within 1h TTL: cache hit
        now += DEFAULT_OIDC_CACHE_TTL_MS - 1
        assertIs<OidcProviderResult.Ok<OidcProviderMetadata>>(client.discover())
        assertEquals(1, transport.getUrls.size)

        // At TTL boundary: refetch
        now += 1
        assertIs<OidcProviderResult.Ok<OidcProviderMetadata>>(client.discover())
        assertEquals(2, transport.getUrls.size)

        // Force refresh bypasses cache
        assertIs<OidcProviderResult.Ok<OidcProviderMetadata>>(client.discover(force = true))
        assertEquals(3, transport.getUrls.size)

        // Clock moving backward invalidates cache instead of pinning forever
        now -= 5_000
        assertIs<OidcProviderResult.Ok<OidcProviderMetadata>>(client.discover())
        assertEquals(4, transport.getUrls.size)
    }

    @Test
    fun `discover rejects issuer mismatch`() {
        val transport = FakeTransport(
            onGet = { jsonResponse(200, discoveryJson(issuerValue = "https://other.example.com")) },
        )
        val client = OidcProviderClient(defaultConfig(), transport)

        val result = assertIs<OidcProviderResult.Failure>(client.discover())
        val err = assertIs<OidcProviderError.IssuerMismatch>(result.error)
        assertEquals(issuer, err.expected)
        assertEquals("https://other.example.com", err.actual)
    }

    @Test
    fun `discover rejects non-https issuer and endpoints when loopback mode is disabled`() {
        val insecureIssuerClient = OidcProviderClient(
            config = defaultConfig(issuerOverride = "http://localhost:8080/oidc"),
            http = FakeTransport(),
        )
        val issuerErr = assertIs<OidcProviderResult.Failure>(insecureIssuerClient.discover())
        assertEquals("issuer", assertIs<OidcProviderError.InvalidUrl>(issuerErr.error).field)

        val queryIssuerClient = OidcProviderClient(
            config = defaultConfig(issuerOverride = "$issuer?foo=bar"),
            http = FakeTransport(),
        )
        val queryErr = assertIs<OidcProviderResult.Failure>(queryIssuerClient.discover())
        assertEquals("issuer", assertIs<OidcProviderError.InvalidUrl>(queryErr.error).field)

        val badEndpoints = listOf(
            "authorization_endpoint" to discoveryJson(authValue = "http://auth.example.com/authorize"),
            "token_endpoint" to discoveryJson(tokenValue = "http://127.0.0.1:8080/token"),
            "jwks_uri" to discoveryJson(jwksValue = "ftp://auth.example.com/jwks"),
            "token_endpoint" to discoveryJson(tokenValue = "https://user:pass@auth.example.com/token"),
            "jwks_uri" to discoveryJson(jwksValue = "https://auth.example.com/jwks#frag"),
            "authorization_endpoint" to discoveryJson(authValue = "/relative/authorize"),
        )
        for ((expectedField, doc) in badEndpoints) {
            val client = OidcProviderClient(
                config = defaultConfig(),
                http = FakeTransport(onGet = { jsonResponse(200, doc) }),
            )
            val result = assertIs<OidcProviderResult.Failure>(client.discover())
            val err = assertIs<OidcProviderError.InvalidUrl>(result.error)
            assertEquals(expectedField, err.field, "Expected failure for $expectedField in $doc")
        }
    }

    @Test
    fun `discover rejects literal private loopback and metadata IP endpoints`() {
        val metadataIssuer = OidcProviderClient(
            config = defaultConfig(issuerOverride = "https://169.254.169.254/latest"),
            http = FakeTransport(),
        )
        assertIs<OidcProviderResult.Failure>(metadataIssuer.discover())

        for ((field, doc) in listOf(
            "token_endpoint" to discoveryJson(tokenValue = "https://10.0.0.5/token"),
            "jwks_uri" to discoveryJson(jwksValue = "https://192.168.1.10/jwks"),
            "authorization_endpoint" to discoveryJson(authValue = "https://[fd00::1]/authorize"),
        )) {
            val client = OidcProviderClient(
                config = defaultConfig(),
                http = FakeTransport(onGet = { jsonResponse(200, doc) }),
            )
            val result = assertIs<OidcProviderResult.Failure>(client.discover())
            val err = assertIs<OidcProviderError.InvalidUrl>(result.error)
            assertEquals(field, err.field)
        }
    }

    @Test
    fun `jdk transport rejects hostname resolving to loopback before connecting`() {
        val transport = JdkOidcHttpTransport(timeoutMs = 500L, allowLoopbackHttp = false)
        assertFailsWith<IllegalArgumentException> {
            transport.get("https://localhost:1/.well-known/openid-configuration")
        }
    }

    @Test
    fun `discover rejects redirects and non-2xx and invalid json`() {
        for (status in listOf(302, 404, 500)) {
            val client = OidcProviderClient(
                config = defaultConfig(),
                http = FakeTransport(onGet = { jsonResponse(status, """{"error":"nope"}""") }),
            )
            val err = assertIs<OidcProviderResult.Failure>(client.discover())
            assertEquals(status, assertIs<OidcProviderError.HttpStatus>(err.error).statusCode)
        }

        val badJsonClient = OidcProviderClient(
            config = defaultConfig(),
            http = FakeTransport(onGet = { jsonResponse(200, "{not-json") }),
        )
        val err = assertIs<OidcProviderResult.Failure>(badJsonClient.discover())
        assertIs<OidcProviderError.InvalidResponse>(err.error)
    }

    @Test
    fun `force refresh obeys cooldown to prevent JWKS fetch amplification`() {
        var now = baseNowMs
        val (rsaPub, _) = generateRsaKeyPair()
        val jwks = jwksDoc(rsaJwk("rsa-1", rsaPub))
        val hits = AtomicInteger(0)
        val transport = FakeTransport(
            onGet = { url ->
                when (url) {
                    "$issuer/.well-known/openid-configuration" -> jsonResponse(200, discoveryJson())
                    jwksUri -> {
                        hits.incrementAndGet()
                        jsonResponse(200, jwks)
                    }
                    else -> error("Unexpected GET: $url")
                }
            },
        )
        val client = OidcProviderClient(
            defaultConfig(jwksForceRefreshCooldownMs = 30_000L),
            transport,
            clockMs = { now },
        )
        assertIs<OidcProviderResult.Ok<String>>(client.fetchJwks())
        assertEquals(1, hits.get())
        assertIs<OidcProviderResult.Ok<String>>(client.fetchJwks(force = true))
        assertEquals(1, hits.get(), "冷却期内 force 应返回缓存，不得打 IdP")
        now += 29_999L
        assertIs<OidcProviderResult.Ok<String>>(client.fetchJwks(force = true))
        assertEquals(1, hits.get())
        now += 1L
        assertIs<OidcProviderResult.Ok<String>>(client.fetchJwks(force = true))
        assertEquals(2, hits.get(), "冷却结束后才允许真正强制刷新")
    }

    @Test
    fun `fetchJwks caches for TTL supports force refresh and invalidates when jwks_uri changes`() {
        var now = baseNowMs
        val (rsaPub, _) = generateRsaKeyPair()
        val jwks = jwksDoc(rsaJwk("rsa-1", rsaPub))
        val jwksUri1 = "$issuer/jwks-v1"
        val jwksUri2 = "$issuer/jwks-v2"
        val currentJwksUri = AtomicReference(jwksUri1)
        val jwksHits = AtomicInteger(0)

        val transport = FakeTransport(
            onGet = { url ->
                when (url) {
                    "$issuer/.well-known/openid-configuration" ->
                        jsonResponse(200, discoveryJson(jwksValue = currentJwksUri.get()))
                    jwksUri1, jwksUri2 -> {
                        jwksHits.incrementAndGet()
                        jsonResponse(200, jwks)
                    }
                    else -> error("Unexpected GET: $url")
                }
            },
        )
        val client = OidcProviderClient(defaultConfig(), transport, clockMs = { now })

        assertIs<OidcProviderResult.Ok<String>>(client.fetchJwks())
        assertEquals(1, jwksHits.get())

        // Cached hit
        now += 60_000
        assertIs<OidcProviderResult.Ok<String>>(client.fetchJwks())
        assertEquals(1, jwksHits.get())

        // Force refresh
        assertIs<OidcProviderResult.Ok<String>>(client.fetchJwks(force = true))
        assertEquals(2, jwksHits.get())

        // Discovery expires and points to a new jwks_uri -> JWKS cache invalidated
        currentJwksUri.set(jwksUri2)
        now += DEFAULT_OIDC_CACHE_TTL_MS
        assertIs<OidcProviderResult.Ok<String>>(client.fetchJwks())
        assertEquals(3, jwksHits.get())
    }

    @Test
    fun `fetchJwks rejects malformed jwks json`() {
        val transport = FakeTransport(
            onGet = { url ->
                when (url) {
                    "$issuer/.well-known/openid-configuration" -> jsonResponse(200, discoveryJson())
                    jwksUri -> jsonResponse(200, """{"not_keys":[]}""")
                    else -> error("Unexpected GET: $url")
                }
            },
        )
        val client = OidcProviderClient(defaultConfig(), transport)
        val failure = assertIs<OidcProviderResult.Failure>(client.fetchJwks())
        assertIs<OidcProviderError.InvalidResponse>(failure.error)
    }

    @Test
    fun `verifyIdToken verifies RS256 and ES256 and returns identity`() {
        val (rsaPub, rsaPriv) = generateRsaKeyPair()
        val (ecPub, ecPriv) = generateEcKeyPair()
        val jwks = jwksDoc(rsaJwk("rsa-1", rsaPub), ecJwk("ec-1", ecPub))

        val transport = FakeTransport(
            onGet = { url ->
                when (url) {
                    "$issuer/.well-known/openid-configuration" -> jsonResponse(200, discoveryJson())
                    jwksUri -> jsonResponse(200, jwks)
                    else -> error("Unexpected GET: $url")
                }
            },
        )
        val client = OidcProviderClient(defaultConfig(), transport, clockMs = { baseNowMs })

        val rsToken = JWT.create()
            .withKeyId("rsa-1")
            .withIssuer(issuer)
            .withSubject("user-rsa")
            .withAudience(clientId)
            .withClaim("nonce", nonce)
            .withClaim("email", "alice@example.com")
            .withClaim("email_verified", true)
            .withClaim("name", "Alice")
            .withClaim("iat", baseNowSec - 5)
            .withClaim("exp", baseNowSec + 300)
            .sign(Algorithm.RSA256(rsaPub, rsaPriv))

        val rsOk = assertIs<OidcIdTokenVerificationResult.Ok>(
            client.verifyIdToken(rsToken, expectedNonce = nonce, nowMs = baseNowMs),
        )
        assertEquals(
            OidcVerifiedIdentity("user-rsa", "alice@example.com", true, "Alice"),
            rsOk.identity,
        )

        val esToken = JWT.create()
            .withKeyId("ec-1")
            .withIssuer(issuer)
            .withSubject("user-ec")
            .withArrayClaim("aud", arrayOf("other-client", clientId))
            .withClaim("azp", clientId)
            .withClaim("nonce", nonce)
            .withClaim("email", "bob@example.com")
            .withClaim("email_verified", "true")
            .withClaim("exp", baseNowSec + 300)
            .sign(Algorithm.ECDSA256(ecPub, ecPriv))

        val esOk = assertIs<OidcIdTokenVerificationResult.Ok>(
            client.verifyIdToken(esToken, expectedNonce = nonce, nowMs = baseNowMs),
        )
        assertEquals("user-ec", esOk.identity.subject)
        assertFalse(esOk.identity.emailVerified)
        assertNull(esOk.identity.name)
    }

    @Test
    fun `verifyIdToken refreshes JWKS once on kid miss and on rotated key material`() {
        val (pub1, priv1) = generateRsaKeyPair()
        val (pub2, priv2) = generateRsaKeyPair()
        val (pubReused, privReused) = generateRsaKeyPair()
        val jwksState = AtomicReference(jwksDoc(rsaJwk("rsa-1", pub1)))
        val jwksHits = AtomicInteger(0)

        val transport = FakeTransport(
            onGet = { url ->
                when (url) {
                    "$issuer/.well-known/openid-configuration" -> jsonResponse(200, discoveryJson())
                    jwksUri -> {
                        jwksHits.incrementAndGet()
                        jsonResponse(200, jwksState.get())
                    }
                    else -> error("Unexpected GET: $url")
                }
            },
        )
        val client = OidcProviderClient(defaultConfig(), transport, clockMs = { baseNowMs })

        // Warm cache with rsa-1 (pub1)
        assertIs<OidcProviderResult.Ok<String>>(client.fetchJwks())
        assertEquals(1, jwksHits.get())

        // Rotate to rsa-2 (pub2): kid miss triggers one refresh
        jwksState.set(jwksDoc(rsaJwk("rsa-2", pub2)))
        val rotatedKidToken = JWT.create()
            .withKeyId("rsa-2")
            .withIssuer(issuer)
            .withSubject("rotated-kid-user")
            .withAudience(clientId)
            .withClaim("nonce", nonce)
            .withClaim("exp", baseNowSec + 300)
            .sign(Algorithm.RSA256(pub2, priv2))

        val ok1 = assertIs<OidcIdTokenVerificationResult.Ok>(client.verifyIdToken(rotatedKidToken, nonce, baseNowMs))
        assertEquals("rotated-kid-user", ok1.identity.subject)
        assertEquals(2, jwksHits.get())

        // Reuse kid rsa-2 with new key material: SIGNATURE_INVALID triggers one refresh
        jwksState.set(jwksDoc(rsaJwk("rsa-2", pubReused)))
        val reusedKidToken = JWT.create()
            .withKeyId("rsa-2")
            .withIssuer(issuer)
            .withSubject("reused-kid-user")
            .withAudience(clientId)
            .withClaim("nonce", nonce)
            .withClaim("exp", baseNowSec + 300)
            .sign(Algorithm.RSA256(pubReused, privReused))

        val ok2 = assertIs<OidcIdTokenVerificationResult.Ok>(client.verifyIdToken(reusedKidToken, nonce, baseNowMs))
        assertEquals("reused-kid-user", ok2.identity.subject)
        assertEquals(3, jwksHits.get())

        // Unknown kid that never appears refreshes exactly once then fails
        val unknownKidToken = JWT.create()
            .withKeyId("rsa-missing")
            .withIssuer(issuer)
            .withSubject("attacker")
            .withAudience(clientId)
            .withClaim("nonce", nonce)
            .withClaim("exp", baseNowSec + 300)
            .sign(Algorithm.RSA256(pub1, priv1))

        val sigFail = assertIs<OidcIdTokenVerificationResult.SignatureFailure>(
            client.verifyIdToken(unknownKidToken, nonce, baseNowMs),
        )
        assertEquals(OidcSignatureFailureReason.KEY_NOT_FOUND, sigFail.reason)
        assertEquals(4, jwksHits.get())
    }

    @Test
    fun `verifyIdToken does not refresh JWKS for unsupported alg or malformed token`() {
        val (rsaPub, _) = generateRsaKeyPair()
        val jwksHits = AtomicInteger(0)
        val transport = FakeTransport(
            onGet = { url ->
                when (url) {
                    "$issuer/.well-known/openid-configuration" -> jsonResponse(200, discoveryJson())
                    jwksUri -> {
                        jwksHits.incrementAndGet()
                        jsonResponse(200, jwksDoc(rsaJwk("rsa-1", rsaPub)))
                    }
                    else -> error("Unexpected GET: $url")
                }
            },
        )
        val client = OidcProviderClient(defaultConfig(), transport, clockMs = { baseNowMs })

        // Warm cache
        assertIs<OidcProviderResult.Ok<String>>(client.fetchJwks())
        assertEquals(1, jwksHits.get())

        val hsToken = JWT.create().withKeyId("rsa-1").withSubject("x").sign(Algorithm.HMAC256("a".repeat(32)))
        val hsFail = assertIs<OidcIdTokenVerificationResult.SignatureFailure>(
            client.verifyIdToken(hsToken, nonce, baseNowMs),
        )
        assertEquals(OidcSignatureFailureReason.UNSUPPORTED_ALGORITHM, hsFail.reason)
        assertEquals(1, jwksHits.get())

        val malformedFail = assertIs<OidcIdTokenVerificationResult.SignatureFailure>(
            client.verifyIdToken("not-a-jwt", nonce, baseNowMs),
        )
        assertEquals(OidcSignatureFailureReason.MALFORMED_TOKEN, malformedFail.reason)
        assertEquals(1, jwksHits.get())
    }

    @Test
    fun `verifyIdToken reports claim validation failures after valid signature`() {
        val (rsaPub, rsaPriv) = generateRsaKeyPair()
        val transport = FakeTransport(
            onGet = { url ->
                when (url) {
                    "$issuer/.well-known/openid-configuration" -> jsonResponse(200, discoveryJson())
                    jwksUri -> jsonResponse(200, jwksDoc(rsaJwk("rsa-1", rsaPub)))
                    else -> error("Unexpected GET: $url")
                }
            },
        )
        val client = OidcProviderClient(defaultConfig(), transport, clockMs = { baseNowMs })

        val badNonceToken = JWT.create()
            .withKeyId("rsa-1")
            .withIssuer(issuer)
            .withSubject("user-1")
            .withAudience(clientId)
            .withClaim("nonce", "wrong-nonce")
            .withClaim("exp", baseNowSec + 300)
            .sign(Algorithm.RSA256(rsaPub, rsaPriv))

        val nonceFail = assertIs<OidcIdTokenVerificationResult.ClaimsFailure>(
            client.verifyIdToken(badNonceToken, expectedNonce = nonce, nowMs = baseNowMs),
        )
        assertEquals(OidcClaimsFailureReason.NONCE_MISMATCH, nonceFail.reason)

        val expiredToken = JWT.create()
            .withKeyId("rsa-1")
            .withIssuer(issuer)
            .withSubject("user-1")
            .withAudience(clientId)
            .withClaim("nonce", nonce)
            .withClaim("exp", baseNowSec - 120)
            .sign(Algorithm.RSA256(rsaPub, rsaPriv))

        val expFail = assertIs<OidcIdTokenVerificationResult.ClaimsFailure>(
            client.verifyIdToken(expiredToken, expectedNonce = nonce, nowMs = baseNowMs),
        )
        assertEquals(OidcClaimsFailureReason.TOKEN_EXPIRED, expFail.reason)
    }

    @Test
    fun `exchangeAuthorizationCode posts required form fields and parses response safely`() {
        val transport = FakeTransport(
            onGet = { jsonResponse(200, discoveryJson()) },
            onPostForm = { _, _ ->
                jsonResponse(
                    200,
                    """{"id_token":"id-tok-secret","access_token":"acc-tok-secret","token_type":"Bearer","expires_in":3600}""",
                )
            },
        )
        val client = OidcProviderClient(defaultConfig(), transport)

        val result = assertIs<OidcTokenExchangeResult.Success>(
            client.exchangeAuthorizationCode(code = "auth-code-1", codeVerifier = "verifier-1"),
        )
        assertEquals("id-tok-secret", result.idToken)
        assertEquals("acc-tok-secret", result.accessToken)
        assertEquals("Bearer", result.tokenType)
        assertEquals(3600L, result.expiresIn)

        val redacted = result.toString()
        assertFalse(redacted.contains("id-tok-secret"))
        assertFalse(redacted.contains("acc-tok-secret"))
        assertFalse(defaultConfig().toString().contains(clientSecret))

        assertEquals(1, transport.postCalls.size)
        val (postedUrl, postedFields) = transport.postCalls.single()
        assertEquals(tokenEndpoint, postedUrl)
        assertEquals(
            mapOf(
                "grant_type" to "authorization_code",
                "code" to "auth-code-1",
                "redirect_uri" to redirectUri,
                "client_id" to clientId,
                "client_secret" to clientSecret,
                "code_verifier" to "verifier-1",
            ),
            postedFields,
        )
    }

    @Test
    fun `exchangeAuthorizationCode maps errors without leaking sensitive details and validates inputs`() {
        val transport = FakeTransport(
            onGet = { jsonResponse(200, discoveryJson()) },
            onPostForm = { _, _ ->
                jsonResponse(
                    400,
                    """{"error":"invalid_grant","error_description":"leak-$clientSecret-code"}""",
                )
            },
        )
        val client = OidcProviderClient(defaultConfig(), transport)

        val failure = assertIs<OidcTokenExchangeResult.Failure>(
            client.exchangeAuthorizationCode("code-1", "verifier-1"),
        )
        val httpErr = assertIs<OidcProviderError.HttpStatus>(failure.error)
        assertEquals(400, httpErr.statusCode)
        assertEquals("invalid_grant", httpErr.oauthError)
        assertFalse(failure.toString().contains(clientSecret))

        // Blank inputs rejected before hitting network
        val blankCode = assertIs<OidcTokenExchangeResult.Failure>(
            client.exchangeAuthorizationCode(" ", "verifier-1"),
        )
        assertIs<OidcProviderError.InvalidRequest>(blankCode.error)
        val blankVerifier = assertIs<OidcTokenExchangeResult.Failure>(
            client.exchangeAuthorizationCode("code-1", ""),
        )
        assertIs<OidcProviderError.InvalidRequest>(blankVerifier.error)
        assertEquals(1, transport.postCalls.size)
    }

    @Test
    fun `enforces response size limit and timeout mapping`() {
        val maxBytes = 1024
        val oversizedTransport = FakeTransport(
            onGet = {
                OidcHttpResponse(200, ByteArray(maxBytes + 1) { 'a'.code.toByte() })
            },
        )
        val sizeClient = OidcProviderClient(
            config = defaultConfig(maxResponseBytes = maxBytes),
            http = oversizedTransport,
        )
        val sizeFail = assertIs<OidcProviderResult.Failure>(sizeClient.discover())
        assertEquals(maxBytes, assertIs<OidcProviderError.ResponseTooLarge>(sizeFail.error).maxBytes)

        val timeoutTransport = FakeTransport(
            onGet = { throw HttpTimeoutException("timed out") },
        )
        val timeoutClient = OidcProviderClient(defaultConfig(), timeoutTransport)
        val timeoutFail = assertIs<OidcProviderResult.Failure>(timeoutClient.discover())
        assertIs<OidcProviderError.Timeout>(timeoutFail.error)
    }

    @Test
    fun `readInputStreamLimited accepts exact limit and rejects overflow`() {
        val exact = ByteArray(100) { it.toByte() }
        assertEquals(100, readInputStreamLimited(exact.inputStream(), 100).size)

        val overflow = ByteArray(101) { it.toByte() }
        assertFailsWith<OidcResponseTooLargeException> {
            readInputStreamLimited(overflow.inputStream(), 100)
        }
    }

    @Test
    fun `JdkOidcHttpTransport works end to end against loopback HttpServer and blocks redirects and oversized bodies`() {
        val (rsaPub, rsaPriv) = generateRsaKeyPair()
        val capturedForm = AtomicReference<Map<String, String>>(emptyMap())

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val localIssuer = "http://127.0.0.1:$port/oidc"

        server.createContext("/oidc/.well-known/openid-configuration") { ex ->
            val body = discoveryJson(
                issuerValue = localIssuer,
                authValue = "$localIssuer/authorize",
                tokenValue = "$localIssuer/token",
                jwksValue = "$localIssuer/jwks",
            ).toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/oidc/jwks") { ex ->
            val body = jwksDoc(rsaJwk("local-1", rsaPub)).toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/oidc/token") { ex ->
            val rawForm = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val parsed = rawForm.split('&').filter { it.isNotBlank() }.associate { pair ->
                val idx = pair.indexOf('=')
                val key = URLDecoder.decode(pair.substring(0, idx), Charsets.UTF_8)
                val value = URLDecoder.decode(pair.substring(idx + 1), Charsets.UTF_8)
                key to value
            }
            capturedForm.set(parsed)
            val idToken = JWT.create()
                .withKeyId("local-1")
                .withIssuer(localIssuer)
                .withSubject("local-user")
                .withAudience(clientId)
                .withClaim("nonce", nonce)
                .withClaim("email", "local@example.com")
                .withClaim("email_verified", true)
                .withClaim("exp", baseNowSec + 300)
                .sign(Algorithm.RSA256(rsaPub, rsaPriv))
            val body = """{"id_token":"$idToken","token_type":"Bearer","expires_in":600}""".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/redirect/.well-known/openid-configuration") { ex ->
            ex.responseHeaders.add("Location", "$localIssuer/.well-known/openid-configuration")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/big/.well-known/openid-configuration") { ex ->
            val body = ByteArray(2048) { 'x'.code.toByte() }
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val client = OidcProviderClient(
                config = defaultConfig(
                    issuerOverride = localIssuer,
                    allowLoopbackHttp = true,
                    timeoutMs = 5_000L,
                ),
                clockMs = { baseNowMs },
            )
            val exchanged = assertIs<OidcTokenExchangeResult.Success>(
                client.exchangeAuthorizationCode("c-123", "v-456"),
            )
            assertEquals("authorization_code", capturedForm.get()["grant_type"])
            assertEquals("c-123", capturedForm.get()["code"])
            assertEquals("v-456", capturedForm.get()["code_verifier"])
            assertEquals(clientSecret, capturedForm.get()["client_secret"])

            val verified = assertIs<OidcIdTokenVerificationResult.Ok>(
                client.verifyIdToken(exchanged.idToken, expectedNonce = nonce, nowMs = baseNowMs),
            )
            assertEquals("local-user", verified.identity.subject)
            assertTrue(verified.identity.emailVerified)

            // 302 redirect is NOT followed
            val redirectClient = OidcProviderClient(
                config = defaultConfig(
                    issuerOverride = "http://127.0.0.1:$port/redirect",
                    allowLoopbackHttp = true,
                ),
            )
            val redirFail = assertIs<OidcProviderResult.Failure>(redirectClient.discover())
            assertEquals(302, assertIs<OidcProviderError.HttpStatus>(redirFail.error).statusCode)

            // Oversized response rejected by JdkOidcHttpTransport
            val bigClient = OidcProviderClient(
                config = defaultConfig(
                    issuerOverride = "http://127.0.0.1:$port/big",
                    allowLoopbackHttp = true,
                    maxResponseBytes = 512,
                ),
            )
            val bigFail = assertIs<OidcProviderResult.Failure>(bigClient.discover())
            assertEquals(512, assertIs<OidcProviderError.ResponseTooLarge>(bigFail.error).maxBytes)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `config validates bounds and models redact sensitive fields`() {
        assertFailsWith<IllegalArgumentException> { defaultConfig().copy(cacheTtlMs = -1L) }
        assertFailsWith<IllegalArgumentException> { defaultConfig().copy(timeoutMs = 0L) }
        assertFailsWith<IllegalArgumentException> { defaultConfig().copy(maxResponseBytes = 0) }
        assertFailsWith<IllegalArgumentException> { defaultConfig().copy(clockSkewMs = -1L) }
        assertFailsWith<IllegalArgumentException> { defaultConfig().copy(jwksForceRefreshCooldownMs = -1L) }

        val configText = defaultConfig().toString()
        assertFalse(configText.contains(clientSecret))
        assertTrue(configText.contains("[REDACTED]"))

        val exchangeText = OidcTokenExchangeResult.Success(
            idToken = "secret-id-token",
            accessToken = "secret-access-token",
            tokenType = "Bearer",
            expiresIn = 60L,
        ).toString()
        assertFalse(exchangeText.contains("secret-id-token"))
        assertFalse(exchangeText.contains("secret-access-token"))
        assertTrue(exchangeText.contains("[REDACTED]"))
    }

    @Test
    fun `client maps transport exceptions safely and preserves thread interrupt flag`() {
        val tooLargeClient = OidcProviderClient(
            config = defaultConfig(maxResponseBytes = 512),
            http = FakeTransport(onGet = { throw OidcResponseTooLargeException(512) }),
        )
        val tooLargeErr = assertIs<OidcProviderResult.Failure>(tooLargeClient.discover()).error
        assertEquals(512, assertIs<OidcProviderError.ResponseTooLarge>(tooLargeErr).maxBytes)

        val invalidUrlClient = OidcProviderClient(
            config = defaultConfig(),
            http = FakeTransport(onGet = { throw IllegalArgumentException("secret-internal-host") }),
        )
        val urlErr = assertIs<OidcProviderError.InvalidUrl>(
            assertIs<OidcProviderResult.Failure>(invalidUrlClient.discover()).error,
        )
        assertEquals("Rejected URL.", urlErr.reason)

        val ioClient = OidcProviderClient(
            config = defaultConfig(),
            http = FakeTransport(onGet = { throw IOException("connection reset") }),
        )
        val ioErr = assertIs<OidcProviderError.NetworkError>(
            assertIs<OidcProviderResult.Failure>(ioClient.discover()).error,
        )
        assertTrue(ioErr.message.contains("IOException"))

        val genericClient = OidcProviderClient(
            config = defaultConfig(),
            http = FakeTransport(onGet = { throw IllegalStateException("boom") }),
        )
        val genericErr = assertIs<OidcProviderError.NetworkError>(
            assertIs<OidcProviderResult.Failure>(genericClient.discover()).error,
        )
        assertTrue(genericErr.message.contains("IllegalStateException"))

        val interruptedClient = OidcProviderClient(
            config = defaultConfig(),
            http = FakeTransport(onGet = { throw InterruptedException("stopped") }),
        )
        try {
            val interruptedErr = assertIs<OidcProviderError.NetworkError>(
                assertIs<OidcProviderResult.Failure>(interruptedClient.discover()).error,
            )
            assertEquals("OIDC request interrupted.", interruptedErr.message)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `fetchJwks bypasses cooldown on clock rewind and skips invalid jwks cache entry`() {
        var now = baseNowMs
        val (rsaPub, _) = generateRsaKeyPair()
        val currentJwks = AtomicReference(jwksDoc(rsaJwk("rsa-1", rsaPub)))
        val jwksHits = AtomicInteger(0)
        val transport = FakeTransport(
            onGet = { url ->
                when (url) {
                    "$issuer/.well-known/openid-configuration" -> jsonResponse(200, discoveryJson())
                    jwksUri -> {
                        jwksHits.incrementAndGet()
                        jsonResponse(200, currentJwks.get())
                    }
                    else -> error("Unexpected GET: $url")
                }
            },
        )
        val client = OidcProviderClient(
            defaultConfig(jwksForceRefreshCooldownMs = 30_000L),
            transport,
            clockMs = { now },
        )
        assertIs<OidcProviderResult.Ok<String>>(client.fetchJwks())
        assertEquals(1, jwksHits.get())

        now -= 1_000L
        assertIs<OidcProviderResult.Ok<String>>(client.fetchJwks(force = true))
        assertEquals(2, jwksHits.get())

        // Advancing past cooldown and returning malformed JWKS must fail without replacing valid cache.
        now += 30_000L
        currentJwks.set("""{"not_keys":[]}""")
        val failedRefresh = assertIs<OidcProviderResult.Failure>(client.fetchJwks(force = true))
        assertIs<OidcProviderError.InvalidResponse>(failedRefresh.error)
        assertEquals(3, jwksHits.get())
        assertEquals(
            jwksDoc(rsaJwk("rsa-1", rsaPub)),
            assertIs<OidcProviderResult.Ok<String>>(client.fetchJwks(force = false)).value,
        )
    }
}
