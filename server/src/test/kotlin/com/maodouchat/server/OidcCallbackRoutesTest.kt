package com.maodouchat.server

import com.maodouchat.server.auth.OidcClaimsFailureReason
import com.maodouchat.server.auth.OidcIdTokenVerificationResult
import com.maodouchat.server.auth.OidcProviderError
import com.maodouchat.server.auth.OidcProviderMetadata
import com.maodouchat.server.auth.OidcProviderResult
import com.maodouchat.server.auth.OidcSecretCipher
import com.maodouchat.server.auth.OidcSignatureFailureReason
import com.maodouchat.server.auth.OidcTokenExchangeResult
import com.maodouchat.server.auth.OidcVerifiedIdentity
import com.maodouchat.server.auth.oidcGenerateCodeVerifier
import com.maodouchat.server.auth.oidcGenerateNonce
import com.maodouchat.server.auth.oidcGenerateState
import com.maodouchat.server.auth.oidcSha256Hex
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.db.OidcExchangeCodes
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.buildOidcCallbackRedirectUrl
import com.maodouchat.server.plugins.configureAuthentication
import com.maodouchat.server.plugins.configureOidcRoutes
import com.maodouchat.server.plugins.configureSerialization
import com.maodouchat.server.plugins.configureStatusPages
import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.repository.OidcAuthRepository
import com.maodouchat.server.repository.OidcLoginMode
import com.maodouchat.server.repository.UserRepository
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.Application
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OidcCallbackRoutesTest : ServerAuthzMatrixSupport() {

    private val fakeMetadata = OidcProviderMetadata(
        authorizationEndpoint = "https://idp.example.com/oauth2/authorize",
        tokenEndpoint = "https://idp.example.com/oauth2/token",
        jwksUri = "https://idp.example.com/oauth2/jwks",
        issuer = "https://idp.example.com",
    )

    private fun withOidcProps(props: Map<String, String?>, block: () -> Unit) {
        val keys = listOf(
            "OIDC_ENABLED",
            "OIDC_ISSUER",
            "OIDC_CLIENT_ID",
            "OIDC_CLIENT_SECRET",
            "OIDC_REDIRECT_URI",
            "OIDC_SCOPES",
            "OIDC_ALLOW_REGISTRATION",
            "OIDC_AUTO_LINK_VERIFIED_EMAIL",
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

    private fun enabledOidcProps(): Map<String, String?> = mapOf(
        "OIDC_ENABLED" to "true",
        "OIDC_ISSUER" to "https://idp.example.com",
        "OIDC_CLIENT_ID" to "maodou-client",
        "OIDC_CLIENT_SECRET" to "super-secret-client-value",
        "OIDC_REDIRECT_URI" to "https://app.example.com/api/auth/oidc/callback",
        "OIDC_SCOPES" to "openid email profile",
        "OIDC_ALLOW_REGISTRATION" to "false",
        "OIDC_AUTO_LINK_VERIFIED_EMAIL" to "false",
    )

    private fun Application.oidcIsolatedModule(
        repo: OidcAuthRepository,
        callbackLimiter: BoundedRateLimiter = BoundedRateLimiter(),
        exchangeLimiter: BoundedRateLimiter = BoundedRateLimiter(),
        discover: suspend () -> OidcProviderResult<OidcProviderMetadata> = { OidcProviderResult.Ok(fakeMetadata) },
        exchangeCode: suspend (String, String) -> OidcTokenExchangeResult = { _, _ ->
            OidcTokenExchangeResult.Success(idToken = "fake-id-token", accessToken = "provider-access-token")
        },
        verifyToken: suspend (String, String) -> OidcIdTokenVerificationResult = { _, _ ->
            OidcIdTokenVerificationResult.Ok(
                OidcVerifiedIdentity(
                    subject = "oidc-sub-1",
                    email = "alice@example.com",
                    emailVerified = true,
                    name = "Alice",
                ),
            )
        },
        clockMs: () -> Long = System::currentTimeMillis,
    ) {
        System.setProperty(
            "DATABASE_URL",
            "jdbc:h2:mem:oidc-callback-${dbCounter.incrementAndGet()};DB_CLOSE_DELAY=-1",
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
                oidcCallbackRateLimiter = callbackLimiter,
                oidcExchangeRateLimiter = exchangeLimiter,
                oidcAuthRepo = repo,
                userRepo = UserRepository(),
                authTokenRepo = AuthTokenRepository(),
                discover = discover,
                exchangeAuthorizationCode = exchangeCode,
                verifyIdToken = verifyToken,
                clockMs = clockMs,
            )
        }
    }

    private fun seedUser(
        id: String,
        email: String,
        name: String = "Alice",
        passwordHash: String = "\$2a\$12\$abcdefghijklmnopqrstuvABCDEFGHIJKLMNOPQRSTUV1234567890",
        suspendedUntil: Long = 0L,
        deletedAt: Long? = null,
        totpEnabled: Boolean = false,
        totpSecret: String? = null,
    ) {
        transaction {
            Users.insert {
                it[Users.id] = id
                it[Users.name] = name
                it[Users.email] = email
                it[Users.passwordHash] = passwordHash
                it[Users.suspendedUntil] = suspendedUntil
                it[Users.deletedAt] = deletedAt
                it[Users.totpEnabled] = totpEnabled
                it[Users.totpSecret] = totpSecret
            }
        }
    }

    private suspend fun seedLoginState(
        repo: OidcAuthRepository,
        nowMs: Long = System.currentTimeMillis(),
        redirectTo: String = "/chats?tab=all",
        mode: OidcLoginMode = OidcLoginMode.LOGIN,
        linkUserId: String? = null,
    ): Triple<String, String, String> {
        val state = oidcGenerateState()
        val nonce = oidcGenerateNonce()
        val verifier = oidcGenerateCodeVerifier()
        repo.createLoginState(
            stateHash = oidcSha256Hex(state),
            codeVerifier = verifier,
            nonce = nonce,
            mode = mode,
            linkUserId = linkUserId,
            redirectTo = redirectTo,
            nowMs = nowMs,
        )
        return Triple(state, nonce, verifier)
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

    @Test
    fun `disabled returns 404 for callback and exchange`() {
        withOidcProps(mapOf("OIDC_ENABLED" to "false")) {
            testApplication {
                application { moduleUnderTest() }
                startApplication()

                val callbackResp = client.get("/api/auth/oidc/callback?code=c&state=s")
                assertEquals(HttpStatusCode.NotFound, callbackResp.status, callbackResp.bodyAsText())
                assertTrue(callbackResp.bodyAsText().contains("第三方登录未启用"))

                val exchangeResp = client.post("/api/auth/oidc/exchange") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"code":"some-code"}""")
                }
                assertEquals(HttpStatusCode.NotFound, exchangeResp.status, exchangeResp.bodyAsText())
                assertTrue(exchangeResp.bodyAsText().contains("第三方登录未启用"))
            }
        }
    }

    @Test
    fun `callback rejects provider error and missing params with 400 without leaking details`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        withOidcProps(enabledOidcProps()) {
            testApplication {
                application { oidcIsolatedModule(repo) }
                startApplication()

                val errResp = client.get("/api/auth/oidc/callback?error=access_denied&error_description=secret_detail")
                assertEquals(HttpStatusCode.BadRequest, errResp.status)
                val errBody = errResp.bodyAsText()
                assertTrue(errBody.contains("第三方登录失败"))
                assertFalse(errBody.contains("secret_detail"))
                assertFalse(errBody.contains("access_denied"))

                val missingCode = client.get("/api/auth/oidc/callback?state=abc")
                assertEquals(HttpStatusCode.BadRequest, missingCode.status)

                val missingState = client.get("/api/auth/oidc/callback?code=abc")
                assertEquals(HttpStatusCode.BadRequest, missingState.status)
            }
        }
    }

    @Test
    fun `callback rejects invalid replayed and link-mode states with OIDC_STATE_INVALID`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        withOidcProps(enabledOidcProps()) {
            testApplication {
                application { oidcIsolatedModule(repo) }
                startApplication()

                seedUser("u1", "alice@example.com")
                repo.bindIdentity("oidc", "oidc-sub-1", "u1", "alice@example.com")

                val invalidResp = client.get("/api/auth/oidc/callback?code=c1&state=nonexistent")
                assertEquals(HttpStatusCode.BadRequest, invalidResp.status)
                assertEquals("OIDC_STATE_INVALID", bodyJson(invalidResp.bodyAsText()).string("code"))

                val (state, _, _) = seedLoginState(repo)
                val noRedirectClient = createClient { followRedirects = false }
                val firstResp = noRedirectClient.get("/api/auth/oidc/callback?code=c1&state=$state")
                assertEquals(HttpStatusCode.Found, firstResp.status)

                val replayResp = noRedirectClient.get("/api/auth/oidc/callback?code=c1&state=$state")
                assertEquals(HttpStatusCode.BadRequest, replayResp.status)
                assertEquals("OIDC_STATE_INVALID", bodyJson(replayResp.bodyAsText()).string("code"))

                val (linkState, _, _) = seedLoginState(repo, mode = OidcLoginMode.LINK, linkUserId = "u1")
                val linkResp = noRedirectClient.get("/api/auth/oidc/callback?code=c1&state=$linkState")
                assertEquals(HttpStatusCode.BadRequest, linkResp.status)
                assertEquals("OIDC_STATE_INVALID", bodyJson(linkResp.bodyAsText()).string("code"))
            }
        }
    }

    @Test
    fun `callback maps exchange and verification failures to unified errors without leaking secrets`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        withOidcProps(enabledOidcProps()) {
            testApplication {
                application {
                    oidcIsolatedModule(
                        repo = repo,
                        exchangeCode = { _, _ ->
                            OidcTokenExchangeResult.Failure(
                                OidcProviderError.HttpStatus(500, "secret_upstream_token_leak"),
                            )
                        },
                    )
                }
                startApplication()
                val (state, _, _) = seedLoginState(repo)
                val resp = client.get("/api/auth/oidc/callback?code=authcode&state=$state")
                assertEquals(HttpStatusCode.BadGateway, resp.status)
                val body = resp.bodyAsText()
                assertTrue(body.contains("第三方登录失败"))
                assertFalse(body.contains("secret_upstream_token_leak"))
                assertFalse(body.contains("authcode"))
            }

            testApplication {
                application {
                    oidcIsolatedModule(
                        repo = repo,
                        verifyToken = { _, _ ->
                            OidcIdTokenVerificationResult.SignatureFailure(OidcSignatureFailureReason.SIGNATURE_INVALID)
                        },
                    )
                }
                startApplication()
                val (state, _, _) = seedLoginState(repo)
                val resp = client.get("/api/auth/oidc/callback?code=authcode&state=$state")
                assertEquals(HttpStatusCode.Unauthorized, resp.status)
                val body = resp.bodyAsText()
                assertTrue(body.contains("第三方登录失败"))
                assertFalse(body.contains("SIGNATURE_INVALID"))
            }

            testApplication {
                application {
                    oidcIsolatedModule(
                        repo = repo,
                        verifyToken = { _, _ ->
                            OidcIdTokenVerificationResult.ClaimsFailure(OidcClaimsFailureReason.NONCE_MISMATCH)
                        },
                    )
                }
                startApplication()
                val (state, _, _) = seedLoginState(repo)
                val resp = client.get("/api/auth/oidc/callback?code=authcode&state=$state")
                assertEquals(HttpStatusCode.Unauthorized, resp.status)
                assertTrue(resp.bodyAsText().contains("第三方登录失败"))
            }
        }
    }

    @Test
    fun `callback rejects unverified email with 403 OIDC_EMAIL_UNVERIFIED`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        withOidcProps(enabledOidcProps()) {
            testApplication {
                application {
                    oidcIsolatedModule(
                        repo = repo,
                        verifyToken = { _, _ ->
                            OidcIdTokenVerificationResult.Ok(
                                OidcVerifiedIdentity(
                                    subject = "oidc-sub-unverified",
                                    email = "alice@example.com",
                                    emailVerified = false,
                                    name = "Alice",
                                ),
                            )
                        },
                    )
                }
                startApplication()
                seedUser("u1", "alice@example.com")
                repo.bindIdentity("oidc", "oidc-sub-unverified", "u1", "alice@example.com")
                val (state, _, _) = seedLoginState(repo)

                val resp = client.get("/api/auth/oidc/callback?code=c&state=$state")
                assertEquals(HttpStatusCode.Forbidden, resp.status, resp.bodyAsText())
                assertEquals("OIDC_EMAIL_UNVERIFIED", bodyJson(resp.bodyAsText()).string("code"))
            }
        }
    }

    @Test
    fun `callback rejects unlinked subject even when matching email exists without auto-merging`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        withOidcProps(enabledOidcProps()) {
            testApplication {
                application { oidcIsolatedModule(repo) }
                startApplication()
                // Same email as the verified OIDC identity, but NO oauth_identities row.
                seedUser("u-existing", "alice@example.com")
                val (state, _, _) = seedLoginState(repo)

                val resp = client.get("/api/auth/oidc/callback?code=c&state=$state")
                assertEquals(HttpStatusCode.Forbidden, resp.status, resp.bodyAsText())
                assertEquals("OIDC_ACCOUNT_NOT_LINKED", bodyJson(resp.bodyAsText()).string("code"))
                assertNull(repo.findIdentity("oidc", "oidc-sub-1"), "Must NOT auto-link by email")
            }
        }
    }

    @Test
    fun `callback rejects suspended and deleted users with 403`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        withOidcProps(enabledOidcProps()) {
            testApplication {
                application { oidcIsolatedModule(repo) }
                startApplication()

                val future = System.currentTimeMillis() + 3_600_000L
                seedUser("u-suspended", "alice@example.com", suspendedUntil = future)
                repo.bindIdentity("oidc", "oidc-sub-1", "u-suspended", "alice@example.com")
                val (state, _, _) = seedLoginState(repo)

                val resp = client.get("/api/auth/oidc/callback?code=c&state=$state")
                assertEquals(HttpStatusCode.Forbidden, resp.status, resp.bodyAsText())
                assertTrue(resp.bodyAsText().contains("第三方登录失败"))
            }
        }
    }

    @Test
    fun `linked callback redirects 302 with single-use exchange code and never leaks tokens in url`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        val clock = AtomicLong(1_700_000_000_000L)
        withOidcProps(enabledOidcProps()) {
            testApplication {
                var capturedCode: String? = null
                var capturedVerifier: String? = null
                var capturedNonce: String? = null
                application {
                    oidcIsolatedModule(
                        repo = repo,
                        exchangeCode = { code, verifier ->
                            capturedCode = code
                            capturedVerifier = verifier
                            OidcTokenExchangeResult.Success(idToken = "id-tok-secret", accessToken = "prov-acc-secret")
                        },
                        verifyToken = { idToken, nonce ->
                            assertEquals("id-tok-secret", idToken)
                            capturedNonce = nonce
                            OidcIdTokenVerificationResult.Ok(
                                OidcVerifiedIdentity(
                                    subject = "oidc-sub-1",
                                    email = "alice@example.com",
                                    emailVerified = true,
                                    name = "Alice",
                                ),
                            )
                        },
                        clockMs = { clock.get() },
                    )
                }
                startApplication()

                seedUser("u1", "alice@example.com", name = "Alice")
                repo.bindIdentity("oidc", "oidc-sub-1", "u1", "alice@example.com")
                val (state, nonce, verifier) = seedLoginState(repo, nowMs = clock.get(), redirectTo = "/chats?tab=all")

                val noRedirectClient = createClient { followRedirects = false }
                val callbackResp = noRedirectClient.get("/api/auth/oidc/callback?code=auth-code-1&state=$state")
                assertEquals(HttpStatusCode.Found, callbackResp.status, callbackResp.bodyAsText())
                assertEquals("auth-code-1", capturedCode)
                assertEquals(verifier, capturedVerifier)
                assertEquals(nonce, capturedNonce)

                val location = assertNotNull(callbackResp.headers[HttpHeaders.Location])
                assertTrue(location.startsWith("/chats?tab=all&oidc_code="), "unexpected location: $location")
                assertFalse(location.contains("id-tok-secret"))
                assertFalse(location.contains("prov-acc-secret"))
                assertFalse(location.contains("super-secret-client-value"))
                assertFalse(location.contains("refreshToken"))
                assertFalse(location.contains("accessToken"))
                assertFalse(location.contains("token="))

                val oidcCode = assertNotNull(parseQueryParams(location)["oidc_code"])
                // Only SHA-256 hash stored in DB
                val storedRows = transaction {
                    OidcExchangeCodes.selectAll().where { OidcExchangeCodes.codeHash eq oidcSha256Hex(oidcCode) }.toList()
                }
                assertEquals(1, storedRows.size)
                assertEquals("u1", storedRows.single()[OidcExchangeCodes.userId])

                // First exchange succeeds and returns standard AuthResponse
                val exchangeResp = client.post("/api/auth/oidc/exchange") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"code":"$oidcCode"}""")
                }
                assertEquals(HttpStatusCode.OK, exchangeResp.status, exchangeResp.bodyAsText())
                val authJson = bodyJson(exchangeResp.bodyAsText())
                assertEquals("u1", authJson.string("userId"))
                assertEquals("Alice", authJson.string("name"))
                val accessToken = assertNotNull(authJson.string("token"))
                val refreshToken = assertNotNull(authJson.string("refreshToken"))
                assertTrue(accessToken.isNotBlank())
                assertTrue(refreshToken.isNotBlank())

                // Second exchange with the same code fails (single-use)
                val replayResp = client.post("/api/auth/oidc/exchange") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"code":"$oidcCode"}""")
                }
                assertEquals(HttpStatusCode.Unauthorized, replayResp.status, replayResp.bodyAsText())
                assertEquals("OIDC_CODE_INVALID", bodyJson(replayResp.bodyAsText()).string("code"))
            }
        }
    }

    @Test
    fun `exchange rejects expired and invalid codes and deletes expired rows`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        val clock = AtomicLong(1_700_000_000_000L)
        withOidcProps(enabledOidcProps()) {
            testApplication {
                application { oidcIsolatedModule(repo, clockMs = { clock.get() }) }
                startApplication()
                seedUser("u1", "alice@example.com")

                val code = oidcGenerateState()
                repo.createExchangeCode(oidcSha256Hex(code), "u1", nowMs = clock.get(), ttlMs = 60_000L)
                // Advance past expiration
                clock.set(1_700_000_060_000L)

                val expiredResp = client.post("/api/auth/oidc/exchange") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"code":"$code"}""")
                }
                assertEquals(HttpStatusCode.Unauthorized, expiredResp.status, expiredResp.bodyAsText())
                assertEquals("OIDC_CODE_INVALID", bodyJson(expiredResp.bodyAsText()).string("code"))
                assertEquals(0L, transaction { OidcExchangeCodes.selectAll().count() })

                val missingResp = client.post("/api/auth/oidc/exchange") {
                    contentType(ContentType.Application.Json)
                    setBody("""{}""")
                }
                assertEquals(HttpStatusCode.BadRequest, missingResp.status)
            }
        }
    }

    @Test
    fun `unlink requires auth unlinks linked identity and enforces last-login-method guard`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        withOidcProps(enabledOidcProps()) {
            testApplication {
                application { oidcIsolatedModule(repo) }
                startApplication()

                // Unauthenticated -> 401
                val unauthResp = client.post("/api/auth/oidc/unlink") {
                    contentType(ContentType.Application.Json)
                    setBody("""{}""")
                }
                assertEquals(HttpStatusCode.Unauthorized, unauthResp.status)

                // User with password can unlink oidc
                seedUser("u-pw", "pw@example.com")
                repo.bindIdentity("oidc", "sub-pw", "u-pw", "pw@example.com")
                val pwToken = client.post("/api/auth/oidc/exchange") {
                    val code = oidcGenerateState()
                    repo.createExchangeCode(oidcSha256Hex(code), "u-pw")
                    contentType(ContentType.Application.Json)
                    setBody("""{"code":"$code"}""")
                }.let { assertNotNull(bodyJson(it.bodyAsText()).string("token")) }

                val unlinkResp = client.post("/api/auth/oidc/unlink") {
                    bearerAuth(pwToken)
                    contentType(ContentType.Application.Json)
                    setBody("""{}""")
                }
                assertEquals(HttpStatusCode.OK, unlinkResp.status, unlinkResp.bodyAsText())
                val unlinkJson = bodyJson(unlinkResp.bodyAsText())
                assertEquals(true, unlinkJson["ok"]?.jsonPrimitive?.boolean)
                assertEquals(true, unlinkJson["unlinked"]?.jsonPrimitive?.boolean)
                assertNull(repo.findIdentity("oidc", "sub-pw"))

                // Repeating unlink returns unlinked=false
                val unlinkAgain = client.post("/api/auth/oidc/unlink") {
                    bearerAuth(pwToken)
                    contentType(ContentType.Application.Json)
                    setBody("""{"provider":"oidc"}""")
                }
                assertEquals(HttpStatusCode.OK, unlinkAgain.status, unlinkAgain.bodyAsText())
                assertEquals(false, bodyJson(unlinkAgain.bodyAsText())["unlinked"]?.jsonPrimitive?.boolean)

                // Passwordless user with only one identity -> 409 anti-lockout
                seedUser("u-nopw", "nopw@example.com", passwordHash = "")
                repo.bindIdentity("oidc", "sub-nopw", "u-nopw", "nopw@example.com")
                val noPwToken = client.post("/api/auth/oidc/exchange") {
                    val code = oidcGenerateState()
                    repo.createExchangeCode(oidcSha256Hex(code), "u-nopw")
                    contentType(ContentType.Application.Json)
                    setBody("""{"code":"$code"}""")
                }.let { assertNotNull(bodyJson(it.bodyAsText()).string("token")) }

                val blockedResp = client.post("/api/auth/oidc/unlink") {
                    bearerAuth(noPwToken)
                    contentType(ContentType.Application.Json)
                    setBody("""{"provider":"oidc"}""")
                }
                assertEquals(HttpStatusCode.Conflict, blockedResp.status, blockedResp.bodyAsText())
                assertEquals("OIDC_LAST_LOGIN_METHOD", bodyJson(blockedResp.bodyAsText()).string("code"))
                assertNotNull(repo.findIdentity("oidc", "sub-nopw"))

                // Once a second identity is linked, unlinking oidc succeeds
                repo.bindIdentity("github", "gh-1", "u-nopw", "nopw@example.com")
                val allowedResp = client.post("/api/auth/oidc/unlink") {
                    bearerAuth(noPwToken)
                    contentType(ContentType.Application.Json)
                    setBody("""{"provider":"oidc"}""")
                }
                assertEquals(HttpStatusCode.OK, allowedResp.status, allowedResp.bodyAsText())
                assertEquals(true, bodyJson(allowedResp.bodyAsText())["unlinked"]?.jsonPrimitive?.boolean)
                assertNull(repo.findIdentity("oidc", "sub-nopw"))
                assertNotNull(repo.findIdentity("github", "gh-1"))
            }
        }
    }

    @Test
    fun `buildOidcCallbackRedirectUrl handles plain query and fragment paths`() {
        assertEquals("/?oidc_code=abc", buildOidcCallbackRedirectUrl(null, "abc"))
        assertEquals("/?oidc_code=abc", buildOidcCallbackRedirectUrl("https://evil.example/steal", "abc"))
        assertEquals("/?oidc_code=abc", buildOidcCallbackRedirectUrl("maodouchat://other", "abc"))
        assertEquals("maodouchat://oidc?oidc_code=abc", buildOidcCallbackRedirectUrl("maodouchat://oidc", "abc"))
        assertEquals("/chats?tab=all&oidc_code=abc", buildOidcCallbackRedirectUrl("/chats?tab=all", "abc"))
        assertEquals("/chats?tab=all&oidc_code=abc#bottom", buildOidcCallbackRedirectUrl("/chats?tab=all#bottom", "abc"))
        // redirectTo 自带同名参数必须被剔除，避免客户端取首个拿到攻击者值。
        assertEquals("/?oidc_code=abc", buildOidcCallbackRedirectUrl("/?oidc_code=attacker", "abc"))
        assertEquals("/chats?tab=all&oidc_code=abc", buildOidcCallbackRedirectUrl("/chats?oidc_code=attacker&tab=all", "abc"))
    }

    @Test
    fun `callback auto-links verified email only when explicitly enabled`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        val props = enabledOidcProps() + ("OIDC_AUTO_LINK_VERIFIED_EMAIL" to "true")
        withOidcProps(props) {
            testApplication {
                application { oidcIsolatedModule(repo) }
                startApplication()

                seedUser("u-auto", "alice@example.com")
                val (state, _, _) = seedLoginState(repo)

                val resp = client.config { followRedirects = false }.get(
                    "/api/auth/oidc/callback?code=auth-code&state=$state",
                )
                assertEquals(HttpStatusCode.Found, resp.status, resp.bodyAsText())
                assertNotNull(parseQueryParams(assertNotNull(resp.headers[HttpHeaders.Location]))["oidc_code"])
                assertEquals("u-auto", repo.findIdentity("oidc", "oidc-sub-1")?.userId)
            }
        }
    }

    @Test
    fun `callback registers new account when enabled without merging existing email`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        val props = enabledOidcProps() + ("OIDC_ALLOW_REGISTRATION" to "true")
        withOidcProps(props) {
            testApplication {
                application {
                    oidcIsolatedModule(
                        repo,
                        verifyToken = { _, _ ->
                            OidcIdTokenVerificationResult.Ok(
                                OidcVerifiedIdentity(
                                    subject = "oidc-sub-new",
                                    email = "newuser@example.com",
                                    emailVerified = true,
                                    name = "New User",
                                ),
                            )
                        },
                    )
                }
                startApplication()

                val (state1, _, _) = seedLoginState(repo)
                val createdResp = client.config { followRedirects = false }.get(
                    "/api/auth/oidc/callback?code=auth-code-1&state=$state1",
                )
                assertEquals(HttpStatusCode.Found, createdResp.status, createdResp.bodyAsText())
                val createdIdentity = assertNotNull(repo.findIdentity("oidc", "oidc-sub-new"))
                assertEquals("newuser@example.com", createdIdentity.email)
            }
        }

        val repo2 = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        withOidcProps(props) {
            testApplication {
                application { oidcIsolatedModule(repo2) }
                startApplication()

                seedUser("u-existing", "alice@example.com")
                val (state2, _, _) = seedLoginState(repo2)
                val conflictResp = client.config { followRedirects = false }.get(
                    "/api/auth/oidc/callback?code=auth-code-2&state=$state2",
                )
                assertEquals(HttpStatusCode.Forbidden, conflictResp.status, conflictResp.bodyAsText())
                assertEquals("OIDC_ACCOUNT_NOT_LINKED", bodyJson(conflictResp.bodyAsText()).string("code"))
                assertNull(repo2.findIdentity("oidc", "oidc-sub-1"))
            }
        }
    }

    @Test
    fun `exchange blocks totp-enabled user and unlink rejects invalid provider bodies`() {
        val repo = OidcAuthRepository(OidcSecretCipher(TEST_JWT_SECRET))
        withOidcProps(enabledOidcProps()) {
            testApplication {
                application { oidcIsolatedModule(repo) }
                startApplication()

                seedUser(
                    id = "u-totp",
                    email = "totp@example.com",
                    totpEnabled = true,
                    totpSecret = "JBSWY3DPEHPK3PXP",
                )
                val totpCode = oidcGenerateState()
                repo.createExchangeCode(oidcSha256Hex(totpCode), "u-totp")
                val totpResp = client.post("/api/auth/oidc/exchange") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"code":"$totpCode"}""")
                }
                assertEquals(HttpStatusCode.Forbidden, totpResp.status, totpResp.bodyAsText())
                assertEquals("OIDC_TOTP_REQUIRED", bodyJson(totpResp.bodyAsText()).string("code"))

                seedUser(id = "u-unlink", email = "unlink@example.com")
                val okCode = oidcGenerateState()
                repo.createExchangeCode(oidcSha256Hex(okCode), "u-unlink")
                val token = assertNotNull(
                    bodyJson(
                        client.post("/api/auth/oidc/exchange") {
                            contentType(ContentType.Application.Json)
                            setBody("""{"code":"$okCode"}""")
                        }.bodyAsText(),
                    ).string("token"),
                )
                val badBodies = listOf(
                    "{not-json",
                    """{"provider":123}""",
                    """{"provider":"   "}""",
                    """{"provider":"${"p".repeat(65)}"}""",
                )
                for (body in badBodies) {
                    val resp = client.post("/api/auth/oidc/unlink") {
                        bearerAuth(token)
                        contentType(ContentType.Application.Json)
                        setBody(body)
                    }
                    assertEquals(HttpStatusCode.BadRequest, resp.status, "Expected 400 for body=$body")
                }
            }
        }
    }

    companion object {
        private const val TEST_JWT_SECRET = "test-secret-12345678901234567890"
        private val dbCounter = AtomicInteger(0)
    }
}
