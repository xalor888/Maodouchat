package com.maodouchat.security.totp

import com.maodouchat.core.model.AuthResponse
import com.maodouchat.core.model.DeleteAccountResponse
import com.maodouchat.core.model.OidcStartResponse
import com.maodouchat.core.model.OidcStatusDto
import com.maodouchat.core.model.OidcUnlinkResponse
import com.maodouchat.core.network.AuthApi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TotpSettingsControllerTest {

    private val api = FakeAuthApi()
    private val controller = TotpSettingsController(
        coordinator = TotpCoordinator(api),
        tokenProvider = { "token-1" },
    )

    @Test
    fun `short disable code is rejected before gate or network`() = runBlocking {
        var gateCalls = 0

        val result = controller.disable("123") {
            gateCalls += 1
            true
        }

        assertEquals(TotpDisableResult.CodeRequired, result)
        assertEquals(0, gateCalls)
        assertEquals(0, api.disableCalls)
    }

    @Test
    fun `gate denial never reaches disable network call`() = runBlocking {
        val result = controller.disable("123456") { false }

        assertEquals(TotpDisableResult.SensitiveActionDenied, result)
        assertEquals(0, api.disableCalls)
    }

    @Test
    fun `valid disable goes gate then coordinator with normalized code`() = runBlocking {
        val order = mutableListOf<String>()
        api.onDisable = { order += "network" }

        val result = controller.disable(" 12-34-56 ") {
            order += "gate"
            true
        }

        assertEquals(TotpDisableResult.Disabled, result)
        assertEquals(listOf("gate", "network"), order)
        assertEquals("123456", api.lastDisableCode)
    }

    @Test
    fun `short confirm code is rejected before network`() = runBlocking {
        val result = controller.confirmSetup("123")

        assertTrue(result.isFailure)
        assertEquals(0, api.confirmCalls)
    }

    @Test
    fun `confirm code is normalized before network`() = runBlocking {
        api.confirmResult = Result.success(emptyList())

        assertTrue(controller.confirmSetup(" 12-34-56 ").isSuccess)
        assertEquals("123456", api.lastConfirmCode)
    }

    private class FakeAuthApi : AuthApi {
        var disableResult: Result<String> = Result.success("ok")
        var confirmResult: Result<List<String>> = Result.success(emptyList())
        var disableCalls = 0
        var confirmCalls = 0
        var lastDisableCode: String? = null
        var lastConfirmCode: String? = null
        var onDisable: () -> Unit = {}

        override suspend fun getTotpStatus(token: String): Result<String> = Result.success("""{"enabled":true}""")
        override suspend fun setupTotp(token: String): Result<String> = Result.success("""{"secret":"JBSWY3DPEHPK3PXP"}""")
        override suspend fun totpStatus(token: String): Result<Boolean> = Result.success(true)
        override suspend fun regenerateTotpCodes(token: String, code: String): Result<List<String>> = Result.success(emptyList())
        override suspend fun confirmTotp(token: String, code: String): Result<List<String>> {
            confirmCalls += 1
            lastConfirmCode = code
            return confirmResult
        }
        override suspend fun disableTotp(token: String, code: String): Result<String> {
            disableCalls += 1
            lastDisableCode = code
            onDisable()
            return disableResult
        }

        override suspend fun login(email: String, password: String, totpCode: String): Result<AuthResponse> =
            Result.failure(NotImplementedError())
        override suspend fun getOidcStatus(): Result<OidcStatusDto> = Result.success(OidcStatusDto())
        override suspend fun startOidc(redirectTo: String): Result<OidcStartResponse> =
            Result.failure(NotImplementedError())
        override suspend fun exchangeOidc(code: String): Result<AuthResponse> =
            Result.failure(NotImplementedError())
        override suspend fun unlinkOidc(token: String, provider: String): Result<OidcUnlinkResponse> =
            Result.failure(NotImplementedError())
        override suspend fun register(name: String, email: String, password: String): Result<AuthResponse> =
            Result.failure(NotImplementedError())
        override suspend fun logout(refreshToken: String, accessToken: String?, deviceId: String): Result<Unit> =
            Result.success(Unit)
        override suspend fun logoutAll(token: String): Result<Unit> = Result.success(Unit)
        override suspend fun sendVerificationCode(email: String, purpose: String): Result<Unit> = Result.success(Unit)
        override suspend fun registerWithCode(name: String, email: String, password: String, code: String): Result<AuthResponse> =
            Result.failure(NotImplementedError())
        override suspend fun resetPassword(email: String, code: String, newPassword: String): Result<Unit> = Result.success(Unit)
        override suspend fun changePassword(token: String, oldPassword: String, newPassword: String): Result<Unit> =
            Result.success(Unit)
        override suspend fun deleteAccount(token: String, password: String): Result<DeleteAccountResponse> =
            Result.failure(NotImplementedError())
    }
}
