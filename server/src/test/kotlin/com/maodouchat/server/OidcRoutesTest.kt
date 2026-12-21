package com.maodouchat.server

import com.maodouchat.server.auth.OidcProviderError
import com.maodouchat.server.auth.OidcProviderMetadata
import com.maodouchat.server.auth.OidcProviderResult
import com.maodouchat.server.auth.OidcSecretCipher
import com.maodouchat.server.auth.oidcPkceChallenge
import com.maodouchat.server.auth.oidcSha256Hex
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.buildOidcAuthorizationUrl
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureOidcRoutes
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.OidcAuthRepository
import com.maodouchat.server.repository.OidcLoginMode
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.jetbrains.exposed.sql.Database
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OidcRoutesTest : ServerAuthzMatrixSupport() {

    private fun withOidcProps(props: Map<String, String?>, block: () -> Unit) {
        val keys = listOf(
            "OIDC_ENABLED",
            "OIDC_ISSUER",
            "OIDC_CLIENT_ID",
            "OIDC_CLIENT_SECRET",
            "OIDC_REDIRECT_URI",
            "OIDC_SCOPES",
            "OIDC_ALLOW_REGISTRATION",
        )
        val previous = keys.associateWith { System.getProperty(it) }
        try {
            keys.forEach { key ->
                if (props.containsKey(key)) {
                    val value = props[key]
                    if (value == null) System.clearProperty(key) else System.setProperty(key, value)
                }
            }
            block()
        } finally {
            previous.forEach { (key, value) ->
                if (value == null) System.clearProperty(key) else System.setProperty(key, value)
            }
        }
    }

    private fun enabledOidcProps(allowRegistration: Boolean = false): Map<String, String?> = mapOf(
        "OIDC_ENABLED" to "true",
        "OIDC_ISSUER" to "https://idp.example.com",
        "OIDC_CLIENT_ID" to "maodou-client",
        "OIDC_CLIENT_SECRET" to "super-secret-client-value",
        "OIDC_REDIRECT_URI" to "https://app.example.com/api/auth/oidc/callback",
        "OIDC_SCOPES" to "openid email profile",
        "OIDC_ALLOW_REGISTRATION" to allowRegistration.toString(),
    )

    private fun Application.oidcIsolatedModule(
        repo: OidcAuthRepository,
        limiter: BoundedRateLimiter = BoundedRateLimiter(),
        discover: suspend () -> OidcProviderResult<OidcProviderMetadata>,
    ) {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:oidc-routes-${dbCounter.incrementAndGet()};DB_CLOSE_DELAY=-1",
        )
        System.setProperty("DATABASE_DRIVER", "org.h2.Driver")
        System.setProperty("JWT_SECRET", TEST_JWT_SECRET)
        Database.connect(ServerConfig.databaseUrl, driver = ServerConfig.databaseDriver)
        initDatabase()
        configureSerialization()
        configureStatusPages()
        configureAuthentication()
        routing {
            configureOidcRoutes(
                oidcStartRateLimiter = limiter,
                oidcAuthRepo = repo,
                discover = discover,
            )
        }
    }

    private fun parseQueryParams(url: String): Map<String, String> {
        val rawQuery = URI(url).rawQuery ?: return emptyMap()
        return rawQuery.split('&')
            .filter { it.isNotBlank() }
            .associate { pair ->
                val idx = pair.indexOf('=')
                if (idx < 0) {
                    URLDecoder.decode(pair, Charsets.UTF_8) to ""
                } else {
                    URLDecoder.decode(pair.substring(0, idx), Charsets.UTF_8) to
                        URLDecoder.decode(pair.substring(idx + 1), Charsets.UTF_8)
                }
            }
    }

    private val fakeMetadata = OidcProviderMetadata(
        authorizationEndpoint = "https://idp.example.com/oauth2/authorize",
        tokenEndpoint = "https://idp.example.com/oauth2/token",
        jwksUri = "https://idp.example.com/oauth2/jwks",
        issuer = "https://idp.example.com",
    )

    @Test
    fun `disabled by default returns status false and start 404 on full module`() {
        withOidcProps(mapOf("OIDC_ENABLED" to "false", "OIDC_ALLOW_REGISTRATION" to "false")) {
            testApplication {
                application { moduleUnderTest() }
                startApplication()

                val statusResp = client.get("/api/auth/oidc/status")
                assertEquals(HttpStatusCode.OK, statusResp.status, statusResp.bodyAsText())
                val statusJson = bodyJson(statusResp.bodyAsText())
                assertTrue(statusJson.containsKey("enabled"), "enabled must be explicitly serialized")
                assertTrue(statusJson.containsKey("registrationAllowed"), "registrationAllowed must be explicitly serialized")
                assertEquals(false, statusJson["enabled"]?.jsonPrimitive?.boolean)
                assertEquals(false, statusJson["registrationAllowed"]?.jsonPrimitive?.boolean)

                val startResp = client.post("/api/auth/oidc/start") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"redirectTo":"/chats"}""")
                }
                assertEquals(HttpStatusCode.NotFound, startResp.status, startResp.bodyAsText())
                assertTrue(startResp.bodyAsText().contains("第三方登录未启用"))
            }
        }
    }

    @Test
    fun `status reflects enabled and registrationAllowed flags`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        withOidcProps(enabledOidcProps(allowRegistration = true)) {
            testApplication {
                application {
                    oidcIsolatedModule(repo) { OidcProviderResult.Ok(fakeMetadata) }
                }
                startApplication()

                val resp = client.get("/api/auth/oidc/status")
                assertEquals(HttpStatusCode.OK, resp.status)
                val json = bodyJson(resp.bodyAsText())
                assertEquals(true, json["enabled"]?.jsonPrimitive?.boolean)
                assertEquals(true, json["registrationAllowed"]?.jsonPrimitive?.boolean)
            }
        }
        withOidcProps(enabledOidcProps(allowRegistration = false)) {
            testApplication {
                application {
                    oidcIsolatedModule(repo) { OidcProviderResult.Ok(fakeMetadata) }
                }
                startApplication()

                val resp = client.get("/api/auth/oidc/status")
                assertEquals(HttpStatusCode.OK, resp.status)
                val json = bodyJson(resp.bodyAsText())
                assertEquals(true, json["enabled"]?.jsonPrimitive?.boolean)
                assertEquals(false, json["registrationAllowed"]?.jsonPrimitive?.boolean)
            }
        }
    }

    @Test
    fun `start returns valid authorizationUrl and persists single-use PKCE state`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        withOidcProps(enabledOidcProps()) {
            testApplication {
                application {
                    oidcIsolatedModule(repo) { OidcProviderResult.Ok(fakeMetadata) }
                }
                startApplication()

                val resp = client.post("/api/auth/oidc/start") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"redirectTo":"/chats/42"}""")
                }
                assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
                val json = bodyJson(resp.bodyAsText())
                assertEquals(true, json["ok"]?.jsonPrimitive?.boolean)
                assertEquals(600L, json["expiresInSeconds"]?.jsonPrimitive?.long)

                val authUrl = json.string("authorizationUrl")
                assertNotNull(authUrl)
                assertTrue(authUrl.startsWith("https://idp.example.com/oauth2/authorize?"))
                assertFalse(authUrl.contains("super-secret-client-value"))

                val params = parseQueryParams(authUrl)
                assertEquals("code", params["response_type"])
                assertEquals("maodou-client", params["client_id"])
                assertEquals("https://app.example.com/api/auth/oidc/callback", params["redirect_uri"])
                assertEquals("openid email profile", params["scope"])
                assertEquals("S256", params["code_challenge_method"])

                val state = assertNotNull(params["state"])
                val nonce = assertNotNull(params["nonce"])
                val codeChallenge = assertNotNull(params["code_challenge"])
                assertTrue(state.isNotBlank())
                assertTrue(nonce.isNotBlank())

                val consumed = repo.consumeLoginState(oidcSha256Hex(state))
                assertNotNull(consumed, "state must be persisted and consumable")
                assertEquals(OidcLoginMode.LOGIN, consumed.mode)
                assertNull(consumed.linkUserId)
                assertEquals("/chats/42", consumed.redirectTo)
                assertEquals(nonce, consumed.nonce)
                assertEquals(codeChallenge, oidcPkceChallenge(consumed.codeVerifier))

                assertNull(repo.consumeLoginState(oidcSha256Hex(state)), "state must be single-use")
            }
        }
    }

    @Test
    fun `start sanitizes open redirect and tolerates empty body while rejecting invalid json`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        withOidcProps(enabledOidcProps()) {
            testApplication {
                application {
                    oidcIsolatedModule(repo) { OidcProviderResult.Ok(fakeMetadata) }
                }
                startApplication()

                // Empty body defaults to "/"
                val emptyResp = client.post("/api/auth/oidc/start")
                assertEquals(HttpStatusCode.OK, emptyResp.status, emptyResp.bodyAsText())
                val emptyState = assertNotNull(parseQueryParams(assertNotNull(bodyJson(emptyResp.bodyAsText()).string("authorizationUrl")))["state"])
                assertEquals("/", repo.consumeLoginState(oidcSha256Hex(emptyState))?.redirectTo)

                // Open redirects sanitized to "/"
                listOf(
                    """{"redirectTo":"https://evil.example/phish"}""",
                    """{"redirectTo":"//evil.example/phish"}""",
                    """{"redirectTo":"/foo\\bar"}""",
                ).forEach { payload ->
                    val resp = client.post("/api/auth/oidc/start") {
                        contentType(ContentType.Application.Json)
                        setBody(payload)
                    }
                    assertEquals(HttpStatusCode.OK, resp.status, resp.bodyAsText())
                    val state = assertNotNull(parseQueryParams(assertNotNull(bodyJson(resp.bodyAsText()).string("authorizationUrl")))["state"])
                    assertEquals("/", repo.consumeLoginState(oidcSha256Hex(state))?.redirectTo, "payload=$payload")
                }

                // Invalid JSON returns 400
                listOf("{bad", "[1,2,3]", "null", """{"redirectTo":123}""").forEach { payload ->
                    val resp = client.post("/api/auth/oidc/start") {
                        contentType(ContentType.Application.Json)
                        setBody(payload)
                    }
                    assertEquals(HttpStatusCode.BadRequest, resp.status, "payload=$payload body=${resp.bodyAsText()}")
                }
            }
        }
    }

    @Test
    fun `start returns unified 502 or 503 when discovery fails without leaking details`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        withOidcProps(enabledOidcProps()) {
            testApplication {
                application {
                    oidcIsolatedModule(repo) {
                        OidcProviderResult.Failure(OidcProviderError.NetworkError("internal-host-10.0.0.5 refused"))
                    }
                }
                startApplication()

                val resp = client.post("/api/auth/oidc/start")
                assertEquals(HttpStatusCode.ServiceUnavailable, resp.status)
                val body = resp.bodyAsText()
                assertTrue(body.contains("第三方登录暂不可用"))
                assertFalse(body.contains("10.0.0.5"))
                assertFalse(body.contains("internal-host"))
            }

            testApplication {
                application {
                    oidcIsolatedModule(repo) {
                        OidcProviderResult.Failure(OidcProviderError.HttpStatus(500, "secret_upstream_detail"))
                    }
                }
                startApplication()

                val resp = client.post("/api/auth/oidc/start")
                assertEquals(HttpStatusCode.BadGateway, resp.status)
                val body = resp.bodyAsText()
                assertTrue(body.contains("第三方登录暂不可用"))
                assertFalse(body.contains("secret_upstream_detail"))
            }
        }
    }

    @Test
    fun `start enforces 20 per minute rate limit per remote host`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        val limiter = BoundedRateLimiter()
        withOidcProps(enabledOidcProps()) {
            testApplication {
                application {
                    oidcIsolatedModule(repo, limiter = limiter) { OidcProviderResult.Ok(fakeMetadata) }
                }
                startApplication()

                repeat(20) { index ->
                    val resp = client.post("/api/auth/oidc/start")
                    assertEquals(HttpStatusCode.OK, resp.status, "Request #${index + 1} should succeed")
                }
                val limited = client.post("/api/auth/oidc/start")
                assertEquals(HttpStatusCode.TooManyRequests, limited.status, limited.bodyAsText())
            }
        }
    }

    @Test
    fun `buildOidcAuthorizationUrl preserves existing query parameters`() {
        val url = buildOidcAuthorizationUrl(
            authorizationEndpoint = "https://idp.example.com/authorize?tenant=main",
            clientId = "cid",
            redirectUri = "https://app.example.com/api/auth/oidc/callback",
            scopes = "openid email profile",
            state = "st",
            codeChallenge = "cc",
            nonce = "nn",
        )
        assertTrue(url.startsWith("https://idp.example.com/authorize?tenant=main&"))
        assertTrue(url.contains("scope=openid%20email%20profile"))
        val params = parseQueryParams(url)
        assertEquals("main", params["tenant"])
        assertEquals("code", params["response_type"])
        assertEquals("S256", params["code_challenge_method"])
    }

    companion object {
        private const val TEST_JWT_SECRET = "test-secret-12345678901234567890"
        private val dbCounter = AtomicInteger(0)
    }
}
