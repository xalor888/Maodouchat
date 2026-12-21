package com.maodouchat.server.auth

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OidcSupportTest {
    private val issuer = "https://auth.example.com/application/o/maodouchat"
    private val clientId = "maodouchat-client"
    private val nonce = "nonce-123456"
    private val nowMs = 1_700_000_000_000L
    private val nowSec = nowMs / 1_000L

    private fun validClaims(overrides: Map<String, Any?> = emptyMap()): Map<String, Any?> {
        val base = linkedMapOf<String, Any?>(
            "iss" to issuer,
            "sub" to "user-sub-001",
            "aud" to clientId,
            "exp" to (nowSec + 300),
            "iat" to (nowSec - 5),
            "nonce" to nonce,
            "email" to "alice@example.com",
            "email_verified" to true,
            "name" to "Alice",
        )
        overrides.forEach { (key, value) ->
            if (value == REMOVE) base.remove(key) else base[key] = value
        }
        return base
    }

    @Test
    fun `pkce matches RFC 7636 Appendix B test vector`() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val expectedChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM"
        assertEquals(expectedChallenge, oidcPkceChallenge(verifier))
    }

    @Test
    fun `pkce accepts min and max lengths and unreserved characters`() {
        val minVerifier = "a".repeat(43)
        val maxVerifier = "AZaz09-._~".repeat(12) + "abcdefgh"
        assertEquals(43, minVerifier.length)
        assertEquals(128, maxVerifier.length)
        assertEquals(43, oidcPkceChallenge(minVerifier).length)
        assertEquals(43, oidcPkceChallenge(maxVerifier).length)
    }

    @Test
    fun `pkce rejects invalid length and disallowed characters`() {
        assertFailsWith<IllegalArgumentException> { oidcPkceChallenge("a".repeat(42)) }
        assertFailsWith<IllegalArgumentException> { oidcPkceChallenge("a".repeat(129)) }
        assertFailsWith<IllegalArgumentException> { oidcPkceChallenge("a".repeat(42) + " ") }
        assertFailsWith<IllegalArgumentException> { oidcPkceChallenge("a".repeat(42) + "+") }
        assertFailsWith<IllegalArgumentException> { oidcPkceChallenge("a".repeat(42) + "/") }
        assertFailsWith<IllegalArgumentException> { oidcPkceChallenge("a".repeat(42) + "=") }
        assertFailsWith<IllegalArgumentException> { oidcPkceChallenge("a".repeat(42) + "中") }
    }

    @Test
    fun `state nonce and code verifier generation are random base64url with expected lengths`() {
        val base64UrlRegex = Regex("^[A-Za-z0-9\\-_]+$")

        val states = (1..20).map { oidcGenerateState() }
        val nonces = (1..20).map { oidcGenerateNonce() }
        val verifiers = (1..20).map { oidcGenerateCodeVerifier() }

        assertEquals(20, states.toSet().size)
        assertEquals(20, nonces.toSet().size)
        assertEquals(20, verifiers.toSet().size)

        states.forEach {
            assertEquals(43, it.length) // 32 bytes base64url no padding
            assertTrue(base64UrlRegex.matches(it))
        }
        nonces.forEach {
            assertEquals(43, it.length) // 32 bytes base64url no padding
            assertTrue(base64UrlRegex.matches(it))
        }
        verifiers.forEach {
            assertEquals(86, it.length) // 64 bytes base64url no padding
            assertTrue(base64UrlRegex.matches(it))
            assertEquals(43, oidcPkceChallenge(it).length)
        }
        assertNotEquals(oidcGenerateState(), oidcGenerateState())
    }

    @Test
    fun `sha256 hex matches known vectors`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            oidcSha256Hex(""),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            oidcSha256Hex("abc"),
        )
    }

    @Test
    fun `sanitizeRedirectTo allows safe relative paths`() {
        assertEquals("/", oidcSanitizeRedirectTo("/"))
        assertEquals("/chats", oidcSanitizeRedirectTo("/chats"))
        assertEquals("/chats/123?tab=files#latest", oidcSanitizeRedirectTo("/chats/123?tab=files#latest"))
        assertEquals("/login?next=/home", oidcSanitizeRedirectTo("/login?next=/home"))

        assertEquals("maodouchat://oidc", oidcSanitizeRedirectTo("maodouchat://oidc"))

        val maxLenPath = "/" + "a".repeat(511)
        assertEquals(512, maxLenPath.length)
        assertEquals(maxLenPath, oidcSanitizeRedirectTo(maxLenPath))
    }

    @Test
    fun `sanitizeRedirectTo rejects open redirects backslashes control chars and oversize paths`() {
        val rejected = listOf(
            null,
            "",
            " ",
            " /chats",
            "//evil.com",
            "///evil.com/path",
            "/\\evil.com",
            "/chats\\..\\admin",
            "https://evil.com",
            "http://evil.com/callback",
            "maodouchat://oidc/",
            "maodouchat://oidc/extra",
            "maodouchat://oidc?next=https://evil.com",
            "maodouchat://oidc#frag",
            "maodouchat://other",
            "maodouchat://u/alice",
            "MAODOUCHAT://oidc",
            "maodouchat://oidc ",
            "javascript:alert(1)",
            "data:text/html,<script>",
            "relative/path",
            "/ok\r\nSet-Cookie: a=b",
            "/ok\nnext",
            "/ok\tnext",
            "/ok\u0000next",
            "/ok\u007fnext",
            "/ok\u2028next",
            "/ok\u2029next",
            "/" + "a".repeat(512), // 513 chars
        )
        for (input in rejected) {
            assertEquals("/", oidcSanitizeRedirectTo(input), "Expected '/' for input=${input?.replace("\n", "\\n")?.replace("\r", "\\r")}")
        }
    }

    @Test
    fun `validateOidcIdTokenClaims succeeds for valid token claims`() {
        val result = validateOidcIdTokenClaims(
            issuer = "$issuer/",
            clientId = clientId,
            expectedNonce = nonce,
            nowMs = nowMs,
            claims = validClaims(),
        )
        val ok = assertIs<OidcClaimsValidation.Ok>(result)
        assertEquals("user-sub-001", ok.subject)
        assertEquals("alice@example.com", ok.email)
        assertTrue(ok.emailVerified)
        assertEquals("Alice", ok.name)
    }

    @Test
    fun `validateOidcIdTokenClaims accepts issuer with trailing slash and aud array`() {
        val result = validateOidcIdTokenClaims(
            issuer = issuer,
            clientId = clientId,
            expectedNonce = nonce,
            nowMs = nowMs,
            claims = validClaims(
                mapOf(
                    "iss" to "$issuer/",
                    "aud" to listOf("other-app", clientId),
                    "azp" to clientId,
                    "iat" to REMOVE,
                    "email" to REMOVE,
                    "name" to REMOVE,
                    "email_verified" to REMOVE,
                ),
            ),
        )
        val ok = assertIs<OidcClaimsValidation.Ok>(result)
        assertEquals("user-sub-001", ok.subject)
        assertNull(ok.email)
        assertFalse(ok.emailVerified)
        assertNull(ok.name)
    }

    @Test
    fun `validateOidcIdTokenClaims enforces strict boolean for email_verified`() {
        for (value in listOf(false, "true", "false", 1, 0, null)) {
            val result = validateOidcIdTokenClaims(
                issuer = issuer,
                clientId = clientId,
                expectedNonce = nonce,
                nowMs = nowMs,
                claims = validClaims(mapOf("email_verified" to value)),
            )
            val ok = assertIs<OidcClaimsValidation.Ok>(result)
            assertFalse(ok.emailVerified, "Expected emailVerified=false for $value")
        }
    }

    @Test
    fun `validateOidcIdTokenClaims checks issuer audience nonce and sub`() {
        assertFailure(OidcClaimsFailureReason.ISSUER_MISSING, validClaims(mapOf("iss" to REMOVE)))
        assertFailure(OidcClaimsFailureReason.ISSUER_MISSING, validClaims(mapOf("iss" to "")))
        assertFailure(OidcClaimsFailureReason.ISSUER_MISSING, validClaims(mapOf("iss" to 123)))
        assertFailure(OidcClaimsFailureReason.ISSUER_MISMATCH, validClaims(mapOf("iss" to "https://evil.example.com")))
        assertFailure(OidcClaimsFailureReason.ISSUER_MISMATCH, validClaims(mapOf("iss" to " $issuer")))

        assertFailure(OidcClaimsFailureReason.AUDIENCE_MISSING, validClaims(mapOf("aud" to REMOVE)))
        assertFailure(OidcClaimsFailureReason.AUDIENCE_MISSING, validClaims(mapOf("aud" to emptyList<String>())))
        assertFailure(OidcClaimsFailureReason.AUDIENCE_MISMATCH, validClaims(mapOf("aud" to "other-client")))
        assertFailure(OidcClaimsFailureReason.AUDIENCE_MISMATCH, validClaims(mapOf("aud" to listOf("a", "b"))))
        assertFailure(OidcClaimsFailureReason.AUDIENCE_MISMATCH, validClaims(mapOf("aud" to 42)))

        assertFailure(OidcClaimsFailureReason.NONCE_MISSING, validClaims(mapOf("nonce" to REMOVE)))
        assertFailure(OidcClaimsFailureReason.NONCE_MISSING, validClaims(mapOf("nonce" to "  ")))
        assertFailure(OidcClaimsFailureReason.NONCE_MISMATCH, validClaims(mapOf("nonce" to "wrong-nonce")))

        assertFailure(OidcClaimsFailureReason.SUBJECT_MISSING, validClaims(mapOf("sub" to REMOVE)))
        assertFailure(OidcClaimsFailureReason.SUBJECT_MISSING, validClaims(mapOf("sub" to "")))
        assertFailure(OidcClaimsFailureReason.SUBJECT_MISSING, validClaims(mapOf("sub" to 99)))
    }

    @Test
    fun `validateOidcIdTokenClaims checks exp iat nbf and clock skew boundaries`() {
        // Default skew = 30s
        assertEquals(30_000L, OIDC_DEFAULT_CLOCK_SKEW_MS)

        // exp missing / invalid
        assertFailure(OidcClaimsFailureReason.EXP_MISSING, validClaims(mapOf("exp" to REMOVE)))
        assertFailure(OidcClaimsFailureReason.EXP_INVALID, validClaims(mapOf("exp" to "not-a-number")))
        assertFailure(OidcClaimsFailureReason.EXP_INVALID, validClaims(mapOf("exp" to true)))
        assertFailure(OidcClaimsFailureReason.EXP_INVALID, validClaims(mapOf("exp" to Double.NaN)))

        // exp within 30s past skew is accepted; at or beyond 30s past is expired
        assertIs<OidcClaimsValidation.Ok>(
            validateOidcIdTokenClaims(issuer, clientId, nonce, nowMs, validClaims(mapOf("exp" to nowSec - 29))),
        )
        assertFailure(OidcClaimsFailureReason.TOKEN_EXPIRED, validClaims(mapOf("exp" to nowSec - 30)))
        assertFailure(OidcClaimsFailureReason.TOKEN_EXPIRED, validClaims(mapOf("exp" to nowSec - 31)))

        // zero skew: exp must be strictly greater than now
        assertFailure(
            OidcClaimsFailureReason.TOKEN_EXPIRED,
            validClaims(mapOf("exp" to nowSec)),
            clockSkewMs = 0L,
        )
        assertIs<OidcClaimsValidation.Ok>(
            validateOidcIdTokenClaims(issuer, clientId, nonce, nowMs, validClaims(mapOf("exp" to nowSec + 1)), clockSkewMs = 0L),
        )

        // iat within 30s future skew is accepted; beyond 30s fails
        assertIs<OidcClaimsValidation.Ok>(
            validateOidcIdTokenClaims(issuer, clientId, nonce, nowMs, validClaims(mapOf("iat" to nowSec + 30))),
        )
        assertFailure(OidcClaimsFailureReason.IAT_IN_FUTURE, validClaims(mapOf("iat" to nowSec + 31)))
        assertFailure(OidcClaimsFailureReason.IAT_INVALID, validClaims(mapOf("iat" to "yesterday")))

        // nbf optional; validated when present
        assertIs<OidcClaimsValidation.Ok>(
            validateOidcIdTokenClaims(issuer, clientId, nonce, nowMs, validClaims(mapOf("nbf" to nowSec + 30))),
        )
        assertFailure(OidcClaimsFailureReason.NBF_NOT_YET_VALID, validClaims(mapOf("nbf" to nowSec + 31)))
        assertFailure(OidcClaimsFailureReason.NBF_INVALID, validClaims(mapOf("nbf" to listOf(1))))
    }

    @Test
    fun `validateOidcIdTokenClaims rejects invalid config arguments without throwing`() {
        assertEquals(
            OidcClaimsValidation.Failure(OidcClaimsFailureReason.INVALID_ISSUER_CONFIG),
            validateOidcIdTokenClaims(" ", clientId, nonce, nowMs, validClaims()),
        )
        assertEquals(
            OidcClaimsValidation.Failure(OidcClaimsFailureReason.INVALID_CLIENT_ID_CONFIG),
            validateOidcIdTokenClaims(issuer, "", nonce, nowMs, validClaims()),
        )
        assertEquals(
            OidcClaimsValidation.Failure(OidcClaimsFailureReason.INVALID_NONCE_CONFIG),
            validateOidcIdTokenClaims(issuer, clientId, " ", nowMs, validClaims()),
        )
        assertEquals(
            OidcClaimsValidation.Failure(OidcClaimsFailureReason.INVALID_CLOCK_SKEW),
            validateOidcIdTokenClaims(issuer, clientId, nonce, nowMs, validClaims(), clockSkewMs = -1L),
        )
    }

    @Test
    fun `verifyOidcIdTokenSignature verifies RS256 and ES256 and extracts typed claims`() {
        val rsaGen = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val rsaPair = rsaGen.generateKeyPair()
        val rsaPub = rsaPair.public as RSAPublicKey
        val rsaPriv = rsaPair.private as RSAPrivateKey

        val ecGen = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val ecPair = ecGen.generateKeyPair()
        val ecPub = ecPair.public as ECPublicKey
        val ecPriv = ecPair.private as ECPrivateKey

        val jwksJson = buildJsonObject {
            put(
                "keys",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("kty", "RSA")
                            put("use", "sig")
                            put("kid", "rsa-1")
                            put("alg", "RS256")
                            put("n", toBase64UrlUnsigned(rsaPub.modulus))
                            put("e", toBase64UrlUnsigned(rsaPub.publicExponent))
                        },
                    )
                    add(
                        buildJsonObject {
                            put("kty", "EC")
                            put("use", "sig")
                            put("kid", "ec-1")
                            put("alg", "ES256")
                            put("crv", "P-256")
                            put("x", toBase64UrlFixed(ecPub.w.affineX, 32))
                            put("y", toBase64UrlFixed(ecPub.w.affineY, 32))
                        },
                    )
                    // Non-sig key should be skipped cleanly
                    add(
                        buildJsonObject {
                            put("kty", "RSA")
                            put("use", "enc")
                            put("kid", "enc-1")
                            put("n", toBase64UrlUnsigned(rsaPub.modulus))
                            put("e", toBase64UrlUnsigned(rsaPub.publicExponent))
                        },
                    )
                },
            )
        }.toString()

        val parsed = parseOidcJwkSet(jwksJson)
        assertEquals(2, parsed.size)

        val rs256Token = JWT.create()
            .withKeyId("rsa-1")
            .withIssuer(issuer)
            .withSubject("rsa-user")
            .withArrayClaim("aud", arrayOf("other", clientId))
            .withClaim("azp", clientId)
            .withClaim("nonce", nonce)
            .withClaim("email", "rsa@example.com")
            .withClaim("email_verified", true)
            .withClaim("iat", nowSec - 1)
            .withClaim("exp", nowSec + 300)
            .sign(Algorithm.RSA256(rsaPub, rsaPriv))

        val rsVerified = assertIs<OidcSignatureVerification.Ok>(
            verifyOidcIdTokenSignature(rs256Token, jwksJson, expectedKid = "rsa-1"),
        )
        val rsClaims = extractOidcJwtClaims(rsVerified.decodedJwt)
        val rsValidated = assertIs<OidcClaimsValidation.Ok>(
            validateOidcIdTokenClaims(issuer, clientId, nonce, nowMs, rsClaims),
        )
        assertEquals("rsa-user", rsValidated.subject)
        assertTrue(rsValidated.emailVerified)

        val es256Token = JWT.create()
            .withKeyId("ec-1")
            .withIssuer(issuer)
            .withSubject("ec-user")
            .withAudience(clientId)
            .withClaim("nonce", nonce)
            .withClaim("email_verified", "true") // string must not be treated as verified
            .withClaim("exp", nowSec + 300)
            .sign(Algorithm.ECDSA256(ecPub, ecPriv))

        val esVerified = assertIs<OidcSignatureVerification.Ok>(
            verifyOidcIdTokenSignature(es256Token, jwksJson, expectedKid = "ec-1"),
        )
        val esValidated = assertIs<OidcClaimsValidation.Ok>(
            validateOidcIdTokenClaims(issuer, clientId, nonce, nowMs, extractOidcJwtClaims(esVerified.decodedJwt)),
        )
        assertEquals("ec-user", esValidated.subject)
        assertFalse(esValidated.emailVerified)

        // kid mismatch
        assertEquals(
            OidcSignatureVerification.Failure(OidcSignatureFailureReason.KID_MISMATCH),
            verifyOidcIdTokenSignature(rs256Token, jwksJson, expectedKid = "other-kid"),
        )

        // tampered payload rejected
        val parts = rs256Token.split('.')
        val tamperedPayload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"sub":"admin","iss":"$issuer","aud":"$clientId","nonce":"$nonce","exp":${nowSec + 300}}""".toByteArray())
        assertEquals(
            OidcSignatureVerification.Failure(OidcSignatureFailureReason.SIGNATURE_INVALID),
            verifyOidcIdTokenSignature("${parts[0]}.$tamperedPayload.${parts[2]}", jwksJson),
        )

        // HS256 and alg=none rejected
        val hsToken = JWT.create()
            .withKeyId("rsa-1")
            .withSubject("attacker")
            .sign(Algorithm.HMAC256("secret-secret-secret-secret-secret"))
        assertEquals(
            OidcSignatureVerification.Failure(OidcSignatureFailureReason.UNSUPPORTED_ALGORITHM),
            verifyOidcIdTokenSignature(hsToken, jwksJson),
        )
        val noneToken = JWT.create()
            .withKeyId("rsa-1")
            .withSubject("attacker")
            .sign(Algorithm.none())
        assertEquals(
            OidcSignatureVerification.Failure(OidcSignatureFailureReason.UNSUPPORTED_ALGORITHM),
            verifyOidcIdTokenSignature(noneToken, jwksJson),
        )

        // malformed token & jwks
        assertEquals(
            OidcSignatureVerification.Failure(OidcSignatureFailureReason.MALFORMED_TOKEN),
            verifyOidcIdTokenSignature("not-a-jwt", jwksJson),
        )
        assertEquals(
            OidcSignatureVerification.Failure(OidcSignatureFailureReason.INVALID_JWKS),
            verifyOidcIdTokenSignature(rs256Token, "{invalid"),
        )
    }

    private fun assertFailure(
        expected: OidcClaimsFailureReason,
        claims: Map<String, Any?>,
        clockSkewMs: Long = OIDC_DEFAULT_CLOCK_SKEW_MS,
    ) {
        val result = validateOidcIdTokenClaims(
            issuer = issuer,
            clientId = clientId,
            expectedNonce = nonce,
            nowMs = nowMs,
            claims = claims,
            clockSkewMs = clockSkewMs,
        )
        assertEquals(OidcClaimsValidation.Failure(expected), result)
    }

    @Test
    fun `validate claims enforces azp for multi audience and rejects invalid subject`() {
        val ok = validateOidcIdTokenClaims(
            issuer = issuer,
            clientId = clientId,
            expectedNonce = nonce,
            nowMs = nowMs,
            claims = validClaims(mapOf("aud" to listOf("other-app", clientId), "azp" to clientId)),
        )
        assertIs<OidcClaimsValidation.Ok>(ok)
        assertFailure(OidcClaimsFailureReason.AZP_MISMATCH, validClaims(mapOf("aud" to listOf("other-app", clientId))))
        assertFailure(
            OidcClaimsFailureReason.AZP_MISMATCH,
            validClaims(mapOf("aud" to listOf("other-app", clientId), "azp" to "other-app")),
        )
        assertFailure(OidcClaimsFailureReason.AZP_MISMATCH, validClaims(mapOf("azp" to "other-app")))
        assertFailure(OidcClaimsFailureReason.SUBJECT_INVALID, validClaims(mapOf("sub" to " padded")))
        assertFailure(OidcClaimsFailureReason.SUBJECT_INVALID, validClaims(mapOf("sub" to "x".repeat(256))))
        assertFailure(OidcClaimsFailureReason.SUBJECT_INVALID, validClaims(mapOf("sub" to "a\u0000b")))
    }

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
        require(start >= 0) { "Value exceeds $sizeBytes bytes" }
        unsigned.copyInto(padded, destinationOffset = start)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(padded)
    }

    private object REMOVE
}
