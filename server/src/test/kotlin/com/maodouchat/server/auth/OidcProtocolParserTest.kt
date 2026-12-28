package com.maodouchat.server.auth

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OidcProtocolParserTest {

    private val issuer = "https://idp.example.com"

    @Test
    fun `parseOidcDiscoveryDocument validates structure issuer and endpoint urls`() {
        val ok = assertIs<OidcProviderResult.Ok<OidcProviderMetadata>>(
            parseOidcDiscoveryDocument(
                body = """
                    {
                      "issuer": "HTTPS://idp.example.com/",
                      "authorization_endpoint": " https://idp.example.com/auth ",
                      "token_endpoint": " https://idp.example.com/token ",
                      "jwks_uri": " https://idp.example.com/jwks "
                    }
                """.trimIndent().toByteArray(Charsets.UTF_8),
                expectedIssuer = issuer,
                allowLoopbackHttp = false,
            ),
        )
        assertEquals(issuer, ok.value.issuer)
        assertEquals("https://idp.example.com/auth", ok.value.authorizationEndpoint)
        assertEquals("https://idp.example.com/token", ok.value.tokenEndpoint)
        assertEquals("https://idp.example.com/jwks", ok.value.jwksUri)

        val missingIssuer = assertIs<OidcProviderResult.Failure>(
            parseOidcDiscoveryDocument("""{}""".toByteArray(), issuer, allowLoopbackHttp = false),
        )
        val issuerErr = assertIs<OidcProviderError.IssuerMismatch>(missingIssuer.error)
        assertEquals(issuer, issuerErr.expected)
        assertNull(issuerErr.actual)

        val invalidDocs = listOf(
            "[]",
            """{"issuer":"$issuer","token_endpoint":"$issuer/t","jwks_uri":"$issuer/j"}""",
            """{"issuer":"$issuer","authorization_endpoint":"$issuer/a","jwks_uri":"$issuer/j"}""",
            """{"issuer":"$issuer","authorization_endpoint":"$issuer/a","token_endpoint":"$issuer/t"}""",
            """{"issuer":"$issuer","authorization_endpoint":123,"token_endpoint":"$issuer/t","jwks_uri":"$issuer/j"}""",
        )
        for (doc in invalidDocs) {
            val failure = assertIs<OidcProviderResult.Failure>(
                parseOidcDiscoveryDocument(doc.toByteArray(), issuer, allowLoopbackHttp = false),
            )
            assertIs<OidcProviderError.InvalidResponse>(failure.error, "Expected InvalidResponse for $doc")
        }
    }

    @Test
    fun `parseOidcTokenResponse handles blank optionals and rejects non-numeric expires_in`() {
        val success = assertIs<OidcTokenExchangeResult.Success>(
            parseOidcTokenResponse(
                """{"id_token":"tok","access_token":" ","token_type":"","expires_in":"600"}""".toByteArray(),
            ),
        )
        assertEquals("tok", success.idToken)
        assertNull(success.accessToken)
        assertNull(success.tokenType)
        assertNull(success.expiresIn)

        val withNumericExpiry = assertIs<OidcTokenExchangeResult.Success>(
            parseOidcTokenResponse(
                """{"id_token":"tok","access_token":"acc","token_type":"Bearer","expires_in":300}""".toByteArray(),
            ),
        )
        assertEquals("acc", withNumericExpiry.accessToken)
        assertEquals("Bearer", withNumericExpiry.tokenType)
        assertEquals(300L, withNumericExpiry.expiresIn)

        for (bad in listOf(
            "{bad",
            """{}""",
            """{"id_token":"  "}""",
            """{"id_token":123}""",
        )) {
            val failure = assertIs<OidcTokenExchangeResult.Failure>(parseOidcTokenResponse(bad.toByteArray()))
            assertIs<OidcProviderError.InvalidResponse>(failure.error, "Expected InvalidResponse for $bad")
        }
    }

    @Test
    fun `extractSafeOAuthErrorCode filters unsafe error values`() {
        assertEquals("invalid_grant", extractSafeOAuthErrorCode("""{"error":"invalid_grant"}""".toByteArray()))
        assertEquals("err.1-a_b", extractSafeOAuthErrorCode("""{"error":"err.1-a_b"}""".toByteArray()))
        assertNull(extractSafeOAuthErrorCode("""{"error":"bad value with space"}""".toByteArray()))
        assertNull(extractSafeOAuthErrorCode("""{"error":"${"a".repeat(65)}"}""".toByteArray()))
        assertNull(extractSafeOAuthErrorCode("""{"error":123}""".toByteArray()))
        assertNull(extractSafeOAuthErrorCode("not-json".toByteArray()))
    }

    @Test
    fun `extractUnverifiedJwtHeaderKid enforces length format and string kid`() {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        fun tokenWithHeader(json: String): String =
            "${encoder.encodeToString(json.toByteArray(Charsets.UTF_8))}.e30.sig"

        assertEquals("key-1", extractUnverifiedJwtHeaderKid(tokenWithHeader("""{"alg":"RS256","kid":"key-1"}""")).getOrThrow())
        assertNull(extractUnverifiedJwtHeaderKid(tokenWithHeader("""{"alg":"RS256"}""")).getOrThrow())
        assertNull(extractUnverifiedJwtHeaderKid(tokenWithHeader("""{"alg":"RS256","kid":null}""")).getOrThrow())

        val rejected = listOf(
            "a".repeat(64 * 1024 + 1),
            "only.two",
            "a..c",
            "!!!.e30.sig",
            tokenWithHeader("[]"),
            tokenWithHeader("""{"alg":"RS256","kid":42}"""),
            tokenWithHeader("""{"alg":"RS256","kid":["k"]}"""),
        )
        for (bad in rejected) {
            assertTrue(extractUnverifiedJwtHeaderKid(bad).isFailure, "Expected failure for malformed token header")
        }
    }
}
