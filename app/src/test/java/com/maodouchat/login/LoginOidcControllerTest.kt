package com.maodouchat.login

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.AppLinkRouter
import com.maodouchat.core.model.AuthResponse
import com.maodouchat.core.model.OidcStartResponse
import com.maodouchat.core.model.OidcStatusDto
import com.maodouchat.data.repository.AuthNetworkRepository
import com.maodouchat.ui.screen.login.LoginOidcController
import com.maodouchat.ui.screen.login.OidcExchangeResult
import com.maodouchat.ui.screen.login.OidcStartResult
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertIs

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class LoginOidcControllerTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        OidcCallbackBus.clear(context)
    }

    @Test
    fun `fetchEnabled reflects server status and falls back to false on failure`(): Unit = runBlocking {
        val enabled = LoginOidcController(
            AuthNetworkRepository(oidcStatusApi = { Result.success(OidcStatusDto(enabled = true)) })
        )
        assertTrue(enabled.fetchEnabled())

        val disabled = LoginOidcController(
            AuthNetworkRepository(oidcStatusApi = { Result.success(OidcStatusDto(enabled = false)) })
        )
        assertFalse(disabled.fetchEnabled())

        val failed = LoginOidcController(
            AuthNetworkRepository(oidcStatusApi = { Result.failure(RuntimeException("offline")) })
        )
        assertFalse(failed.fetchEnabled())
    }

    @Test
    fun `start validates redirect and authorizationUrl`(): Unit = runBlocking {
        var capturedRedirect: String? = null
        val okController = LoginOidcController(
            AuthNetworkRepository(
                oidcStartApi = { redirectTo ->
                    capturedRedirect = redirectTo
                    Result.success(
                        OidcStartResponse(
                            ok = true,
                            authorizationUrl = "https://idp.example.com/authorize?state=s1",
                            expiresInSeconds = 300,
                        )
                    )
                }
            )
        )
        val launched = okController.start()
        assertIs<OidcStartResult.Launch>(launched)
        assertEquals(AppLinkRouter.OIDC_CALLBACK_REDIRECT, capturedRedirect)
        assertEquals("https://idp.example.com/authorize?state=s1", launched.authorizationUrl)

        val unsafeScheme = LoginOidcController(
            AuthNetworkRepository(
                oidcStartApi = {
                    Result.success(OidcStartResponse(ok = true, authorizationUrl = "javascript:alert(1)"))
                }
            )
        )
        assertIs<OidcStartResult.Failure>(unsafeScheme.start())
        val insecureRemote = LoginOidcController(
            AuthNetworkRepository(
                oidcStartApi = {
                    Result.success(OidcStartResponse(ok = true, authorizationUrl = "http://idp.example.com/auth"))
                }
            )
        )
        assertIs<OidcStartResult.Failure>(insecureRemote.start())
        val loopbackHttp = LoginOidcController(
            AuthNetworkRepository(
                oidcStartApi = {
                    Result.success(OidcStartResponse(ok = true, authorizationUrl = "http://localhost:8080/auth"))
                }
            )
        )
        assertIs<OidcStartResult.Launch>(loopbackHttp.start())

        val notOk = LoginOidcController(
            AuthNetworkRepository(
                oidcStartApi = {
                    Result.success(OidcStartResponse(ok = false, authorizationUrl = "https://idp.example.com/auth"))
                }
            )
        )
        assertIs<OidcStartResult.Failure>(notOk.start())
    }

    @Test
    fun `exchange succeeds with valid auth response and rejects blank or failed responses`(): Unit = runBlocking {
        val expectedAuth = AuthResponse(
            token = "jwt-token",
            userId = "user-1",
            name = "Alice",
            refreshToken = "refresh-token",
            expiresAt = 1_700_000_000_000L,
            refreshExpiresAt = 1_700_086_400_000L,
        )
        var capturedCode: String? = null
        val okController = LoginOidcController(
            AuthNetworkRepository(
                oidcExchangeApi = { code ->
                    capturedCode = code
                    Result.success(expectedAuth)
                }
            )
        )
        val ok = okController.exchange(" one-time-code ")
        assertIs<OidcExchangeResult.Success>(ok)
        assertEquals("one-time-code", capturedCode)
        assertEquals(expectedAuth, ok.auth)

        val blankCode = okController.exchange("   ")
        assertIs<OidcExchangeResult.Failure>(blankCode)

        val missingToken = LoginOidcController(
            AuthNetworkRepository(oidcExchangeApi = { Result.success(AuthResponse(token = "", userId = "u1")) })
        )
        assertIs<OidcExchangeResult.Failure>(missingToken.exchange("abc"))

        val error = RuntimeException("code invalid")
        val failed = LoginOidcController(
            AuthNetworkRepository(oidcExchangeApi = { Result.failure(error) })
        )
        val failure = failed.exchange("abc")
        assertIs<OidcExchangeResult.Failure>(failure)
        assertEquals(error, failure.error)
    }

    @Test
    fun `OidcCallbackBus consumes pending code once`() {
        assertNull(OidcCallbackBus.pendingCode.value)
        OidcCallbackBus.markStarted(context, "https://a.example")
        assertFalse(OidcCallbackBus.emit(context, "code-1", currentBaseUrl = "https://b.example"))
        assertTrue(OidcCallbackBus.emit(context, "code-1", currentBaseUrl = "https://a.example"))
        assertEquals("code-1", OidcCallbackBus.pendingCode.value)
        assertFalse(OidcCallbackBus.consume("other-code"))
        assertEquals("code-1", OidcCallbackBus.pendingCode.value)
        assertTrue(OidcCallbackBus.consume("code-1"))
        assertNull(OidcCallbackBus.pendingCode.value)
        assertFalse(OidcCallbackBus.consume("code-1"))
        assertFalse(OidcCallbackBus.emit(context, "code-2", currentBaseUrl = "https://a.example"))
    }
}
