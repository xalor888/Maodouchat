package com.maodouchat.server.plugins

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.maodouchat.server.config.ServerConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Fuzz block 248, cluster C: developer session tokens.
 * Covers mintDevSessionToken + devSessionVerifier round-trip, tamper
 * rejection, wrong-secret rejection, wrong-issuer/expiry rejection, and
 * the (deliberate) fact that the verifier does not enforce token_use —
 * that check lives in devSessionUserId. Tests set JWT_SECRET as a system
 * property (ServerConfig.env reads properties after real env vars); the
 * wrong-secret case is skipped when a real JWT_SECRET /
 * DEVELOPER_SESSION_SECRET env var is set, since properties cannot
 * override real env vars. Never touch JwtConfig here: it caches its
 * algorithm in a val at first access and would poison the JVM.
 */
class DeveloperSessionTokenFuzzTest {

    private inline fun withSecret248(secret: String, block: () -> Unit) {
        val prev = System.getProperty("JWT_SECRET")
        val prevDev = System.getProperty("DEVELOPER_SESSION_SECRET")
        System.setProperty("JWT_SECRET", secret)
        System.clearProperty("DEVELOPER_SESSION_SECRET")
        try {
            block()
        } finally {
            if (prev == null) System.clearProperty("JWT_SECRET") else System.setProperty("JWT_SECRET", prev)
            if (prevDev == null) System.clearProperty("DEVELOPER_SESSION_SECRET") else System.setProperty("DEVELOPER_SESSION_SECRET", prevDev)
        }
    }

    private fun noRealSecret248(): Boolean =
        System.getenv("JWT_SECRET").isNullOrBlank() && System.getenv("DEVELOPER_SESSION_SECRET").isNullOrBlank()

    @Test
    fun `minted token verifies with matching claims`() {
        withSecret248("fuzz248-test-master-secret-long-enough") {
            val token = mintDevSessionToken("alice", 7L)
            val decoded = devSessionVerifier().verify(token)
            assertEquals("alice", decoded.subject)
            assertEquals(7L, decoded.getClaim("token_version").asLong())
            assertEquals("dev_session", decoded.getClaim("token_use").asString())
            assertEquals("maodouchat", decoded.issuer)
            assertTrue(decoded.id.isNotBlank())
            val span = decoded.expiresAt.time / 1000 - decoded.issuedAt.time / 1000
            assertTrue(span in 7199..7200, "exp-iat must be 7199..7200, was $span")
        }
    }

    @Test
    fun `tampered signature is rejected`() {
        withSecret248("fuzz248-test-master-secret-long-enough") {
            val token = mintDevSessionToken("bob", 1L)
            val parts = token.split(".")
            assertEquals(3, parts.size)
            // Flip a middle char of the signature: flipping the last char
            // can only change padding bits, so flip the middle instead.
            val sig = parts[2]
            val mid = sig.length / 2
            val flipped = sig.substring(0, mid) + (if (sig[mid] == 'A') 'B' else 'A') + sig.substring(mid + 1)
            assertFailsWith<Exception> { devSessionVerifier().verify(parts[0] + "." + parts[1] + "." + flipped) }
            // A flipped payload char must fail too.
            val payload = parts[1]
            val pmid = payload.length / 2
            val pflipped = payload.substring(0, pmid) + (if (payload[pmid] == 'A') 'B' else 'A') + payload.substring(pmid + 1)
            assertFailsWith<Exception> { devSessionVerifier().verify(parts[0] + "." + pflipped + "." + parts[2]) }
        }
    }

    @Test
    fun `token from another secret is rejected`() {
        if (!noRealSecret248()) return
        val secretA = "fuzz248-secret-A-long-enough"
        val secretB = "fuzz248-secret-B-long-enough"
        var token = ""
        withSecret248(secretA) { token = mintDevSessionToken("carol", 2L) }
        check(token.isNotEmpty())
        withSecret248(secretB) {
            assertFailsWith<Exception> { devSessionVerifier().verify(token) }
        }
    }

    @Test
    fun `wrong issuer and expired tokens are rejected`() {
        withSecret248("fuzz248-test-master-secret-long-enough") {
            val secret = ServerConfig.developerSessionSecret
            val alg = Algorithm.HMAC256(secret)
            val wrongIssuer = JWT.create()
                .withSubject("dave")
                .withIssuer("someone-else")
                .withClaim("token_version", 1L)
                .withClaim("token_use", "dev_session")
                .withIssuedAt(java.util.Date())
                .withExpiresAt(java.util.Date(System.currentTimeMillis() + 3_600_000))
                .sign(alg)
            assertFailsWith<Exception> { devSessionVerifier().verify(wrongIssuer) }
            val expired = JWT.create()
                .withSubject("dave")
                .withIssuer("maodouchat")
                .withClaim("token_version", 1L)
                .withClaim("token_use", "dev_session")
                .withIssuedAt(java.util.Date(System.currentTimeMillis() - 7_200_000))
                .withExpiresAt(java.util.Date(System.currentTimeMillis() - 3_600_000))
                .sign(alg)
            assertFailsWith<Exception> { devSessionVerifier().verify(expired) }
        }
    }

    @Test
    fun `verifier does not enforce token_use`() {
        withSecret248("fuzz248-test-master-secret-long-enough") {
            val secret = ServerConfig.developerSessionSecret
            val alg = Algorithm.HMAC256(secret)
            // Same signature, issuer and lifetime as a dev token, but the
            // wrong use: the verifier still accepts it. Callers must check
            // token_use themselves (devSessionUserId does).
            val wrongUse = JWT.create()
                .withSubject("erin")
                .withIssuer("maodouchat")
                .withClaim("token_version", 1L)
                .withClaim("token_use", "access")
                .withIssuedAt(java.util.Date())
                .withExpiresAt(java.util.Date(System.currentTimeMillis() + 3_600_000))
                .sign(alg)
            val decoded = devSessionVerifier().verify(wrongUse)
            assertNotNull(decoded)
            assertEquals("access", decoded.getClaim("token_use").asString())
        }
    }
}
