package com.maodouchat.security.totp

import com.maodouchat.core.model.AuthResponse
import com.maodouchat.core.model.DeleteAccountResponse
import com.maodouchat.core.model.OidcStartResponse
import com.maodouchat.core.model.OidcStatusDto
import com.maodouchat.core.model.OidcUnlinkResponse
import com.maodouchat.domain.messaging.TotpState
import com.maodouchat.core.network.AuthApi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TotpCoordinatorTest {

    private lateinit var fakeAuthApi: FakeAuthApi
    private lateinit var coordinator: TotpCoordinator

    @Before
    fun setUp() {
        fakeAuthApi = FakeAuthApi()
        coordinator = TotpCoordinator(fakeAuthApi)
    }

    @Test
    fun loadStatus_transitionsToEnabledWhenTrue() = runBlocking {
        fakeAuthApi.statusResult = Result.success(true)
        val res = coordinator.loadStatus("token_123")
        assertTrue(res.isSuccess)
        assertTrue(res.getOrThrow())
        assertTrue(coordinator.state.value is TotpState.Enabled)
    }

    @Test
    fun loadStatus_transitionsToDisabledWhenFalse() = runBlocking {
        fakeAuthApi.statusResult = Result.success(false)
        val res = coordinator.loadStatus("token_123")
        assertTrue(res.isSuccess)
        assertFalse(res.getOrThrow())
        assertTrue(coordinator.state.value is TotpState.Disabled)
    }

    @Test
    fun startSetup_parsesSecretAndTransitionsToSetupReady() = runBlocking {
        fakeAuthApi.setupResult = Result.success("""{"secret":"JBSWY3DPEHPK3PXP","otpauthUrl":"otpauth://totp/Maodou:user?secret=JBSWY3DPEHPK3PXP","backupCodes":["123456","654321"]}""")
        val res = coordinator.startSetup("token_123")
        assertTrue(res.isSuccess)
        val ready = coordinator.state.value as TotpState.SetupReady
        assertEquals("JBSWY3DPEHPK3PXP", ready.secret)
        assertEquals("otpauth://totp/Maodou:user?secret=JBSWY3DPEHPK3PXP", ready.otpauthUrl)
        assertEquals(listOf("123456", "654321"), ready.recoveryCodes)
    }

    @Test
    fun confirmSetup_success_transitionsToEnabledWithCodes() = runBlocking {
        fakeAuthApi.setupResult = Result.success("""{"secret":"JBSWY3DPEHPK3PXP"}""")
        coordinator.startSetup("token_123")

        fakeAuthApi.confirmResult = Result.success(listOf("rc1", "rc2"))
        val res = coordinator.confirmSetup("token_123", "123456")
        assertTrue(res.isSuccess)
        val enabled = coordinator.state.value as TotpState.Enabled
        assertEquals(listOf("rc1", "rc2"), enabled.recoveryCodes)
    }

    @Test
    fun confirmSetup_failure_preservesSetupReadyWithError() = runBlocking {
        fakeAuthApi.setupResult = Result.success("""{"secret":"JBSWY3DPEHPK3PXP"}""")
        coordinator.startSetup("token_123")

        fakeAuthApi.confirmResult = Result.failure(IllegalArgumentException("Bad code"))
        val res = coordinator.confirmSetup("token_123", "000000")
        assertTrue(res.isFailure)
        val ready = coordinator.state.value as TotpState.SetupReady
        assertEquals("Bad code", ready.error)
        assertFalse(ready.isConfirming)
    }

    @Test
    fun disable_transitionsToDisabled() = runBlocking {
        coordinator.loadStatus("token_123") // Initially disabled
        fakeAuthApi.statusResult = Result.success(true)
        coordinator.loadStatus("token_123") // now enabled

        fakeAuthApi.disableResult = Result.success("ok")
        val res = coordinator.disable("token_123", "123456")
        assertTrue(res.isSuccess)
        assertTrue(coordinator.state.value is TotpState.Disabled)
    }

    @Test
    fun loadStatus_blankToken_disablesWithoutNetworkCall() = runBlocking {
        val res = coordinator.loadStatus("   ")
        assertTrue(res.isSuccess)
        assertFalse(res.getOrThrow())
        assertTrue(coordinator.state.value is TotpState.Disabled)
    }

    @Test
    fun loadStatus_primaryFails_fallsBackToLegacyEndpoint() = runBlocking {
        fakeAuthApi.statusResult = Result.failure(IllegalStateException("primary down"))
        fakeAuthApi.rawStatusJson = """{"enabled":true}"""
        val res = coordinator.loadStatus("token_123")
        assertTrue(res.isSuccess)
        assertTrue(res.getOrThrow())
        assertTrue(coordinator.state.value is TotpState.Enabled)
    }

    @Test
    fun startSetup_networkFailure_transitionsToErrorWithDisabledPrevious() = runBlocking {
        fakeAuthApi.setupResult = Result.failure(IllegalStateException("offline"))
        val res = coordinator.startSetup("token_123")
        assertTrue(res.isFailure)
        val err = coordinator.state.value as TotpState.Error
        assertEquals("offline", err.message)
        assertTrue(err.previousState is TotpState.Disabled)
    }

    @Test
    fun confirmSetup_withoutPriorSetup_goesToErrorState() = runBlocking {
        fakeAuthApi.confirmResult = Result.failure(IllegalArgumentException("No setup"))
        val res = coordinator.confirmSetup("token_123", "123456")
        assertTrue(res.isFailure)
        val err = coordinator.state.value as TotpState.Error
        assertEquals("No setup", err.message)
        assertTrue(err.previousState is TotpState.Uninitialized)
    }

    @Test
    fun disable_failure_preservesEnabledWithError() = runBlocking {
        fakeAuthApi.setupResult = Result.success("""{"secret":"JBSWY3DPEHPK3PXP"}""")
        coordinator.startSetup("token_123")
        fakeAuthApi.confirmResult = Result.success(listOf("rc1"))
        coordinator.confirmSetup("token_123", "123456")

        fakeAuthApi.disableResult = Result.failure(IllegalStateException("Wrong code"))
        val res = coordinator.disable("token_123", "000000")
        assertTrue(res.isFailure)
        val enabled = coordinator.state.value as TotpState.Enabled
        assertFalse(enabled.isWorking)
        assertEquals("Wrong code", enabled.error)
        assertEquals(listOf("rc1"), enabled.recoveryCodes)
    }

    private class FakeAuthApi : AuthApi {
        var statusResult: Result<Boolean> = Result.success(false)
        var setupResult: Result<String> = Result.success("{}")
        var confirmResult: Result<List<String>> = Result.success(emptyList())
        var disableResult: Result<String> = Result.success("ok")
        var regenerateResult: Result<List<String>> = Result.success(emptyList())
        // Set to simulate the legacy getTotpStatus endpoint behaving differently from totpStatus
        var rawStatusJson: String? = null

        override suspend fun getTotpStatus(token: String): Result<String> =
            rawStatusJson?.let { Result.success(it) } ?: statusResult.map { """{"enabled":$it}""" }

        override suspend fun totpStatus(token: String): Result<Boolean> = statusResult

        override suspend fun setupTotp(token: String): Result<String> = setupResult

        override suspend fun confirmTotp(token: String, code: String): Result<List<String>> = confirmResult

        override suspend fun disableTotp(token: String, code: String): Result<String> = disableResult

        override suspend fun regenerateTotpCodes(token: String, code: String): Result<List<String>> = regenerateResult

        override suspend fun login(email: String, password: String, totpCode: String): Result<AuthResponse> = Result.failure(NotImplementedError())
        override suspend fun getOidcStatus(): Result<OidcStatusDto> = Result.success(OidcStatusDto())
        override suspend fun startOidc(redirectTo: String): Result<OidcStartResponse> = Result.failure(NotImplementedError())
        override suspend fun exchangeOidc(code: String): Result<AuthResponse> = Result.failure(NotImplementedError())
        override suspend fun unlinkOidc(token: String, provider: String): Result<OidcUnlinkResponse> = Result.failure(NotImplementedError())
        override suspend fun register(name: String, email: String, password: String): Result<AuthResponse> = Result.failure(NotImplementedError())
        override suspend fun logout(refreshToken: String, accessToken: String?, deviceId: String): Result<Unit> = Result.success(Unit)
        override suspend fun logoutAll(token: String): Result<Unit> = Result.success(Unit)
        override suspend fun sendVerificationCode(email: String, purpose: String): Result<Unit> = Result.success(Unit)
        override suspend fun registerWithCode(name: String, email: String, password: String, code: String): Result<AuthResponse> = Result.failure(NotImplementedError())
        override suspend fun resetPassword(email: String, code: String, newPassword: String): Result<Unit> = Result.success(Unit)
        override suspend fun changePassword(token: String, oldPassword: String, newPassword: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteAccount(token: String, password: String): Result<DeleteAccountResponse> = Result.failure(NotImplementedError())
    }
}
