package com.maodouchat.ui.screen.settings

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.OidcStatusDto
import com.maodouchat.core.model.OidcUnlinkResponse
import com.maodouchat.data.repository.AuthNetworkRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OidcUnlinkControllerTest {

    @Test
    fun loadStatusHidesEntryWhenDisabledOrFailed() = runBlocking {
        val disabled = OidcUnlinkController(
            repository = AuthNetworkRepository(
                oidcStatusApi = { Result.success(OidcStatusDto(enabled = false)) },
            ),
            tokenProvider = { "tok" },
        )
        assertFalse(disabled.loadStatus())
        assertTrue(disabled.state.value.statusLoaded)
        assertFalse(disabled.state.value.oidcEnabled)
        disabled.requestUnlink()
        assertFalse(disabled.state.value.showConfirmDialog)
        assertEquals(OidcUnlinkOutcome.Ignored, disabled.confirmUnlink())

        val failed = OidcUnlinkController(
            repository = AuthNetworkRepository(
                oidcStatusApi = { Result.failure(RuntimeException("offline")) },
            ),
            tokenProvider = { "tok" },
        )
        assertFalse(failed.loadStatus())
        assertTrue(failed.state.value.statusLoaded)
        assertFalse(failed.state.value.oidcEnabled)
    }

    @Test
    fun confirmUnlinkForwardsTokenAndProviderAndMapsSuccessAndNotLinked() = runBlocking {
        val seen = mutableListOf<Pair<String, String>>()
        val unlinkedController = OidcUnlinkController(
            repository = AuthNetworkRepository(
                oidcStatusApi = { Result.success(OidcStatusDto(enabled = true)) },
                oidcUnlinkApi = { token, provider ->
                    seen.add(token to provider)
                    Result.success(OidcUnlinkResponse(ok = true, unlinked = true))
                },
            ),
            tokenProvider = { "access-123" },
        )
        assertTrue(unlinkedController.loadStatus())
        unlinkedController.requestUnlink()
        assertTrue(unlinkedController.state.value.showConfirmDialog)

        val unlinkedOutcome = unlinkedController.confirmUnlink()
        assertEquals(OidcUnlinkOutcome.Completed(OidcUnlinkMessage.UNLINKED), unlinkedOutcome)
        assertEquals(listOf("access-123" to "oidc"), seen)
        assertFalse(unlinkedController.state.value.showConfirmDialog)
        assertFalse(unlinkedController.state.value.isWorking)

        val notLinkedController = OidcUnlinkController(
            repository = AuthNetworkRepository(
                oidcStatusApi = { Result.success(OidcStatusDto(enabled = true)) },
                oidcUnlinkApi = { _, _ -> Result.success(OidcUnlinkResponse(ok = true, unlinked = false)) },
            ),
            tokenProvider = { "access-456" },
        )
        assertTrue(notLinkedController.loadStatus())
        assertEquals(
            OidcUnlinkOutcome.Completed(OidcUnlinkMessage.NOT_LINKED),
            notLinkedController.confirmUnlink(),
        )
    }

    @Test
    fun confirmUnlinkMaps409LastLoginMethodAndOtherFailures() = runBlocking {
        val lastMethodError = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 409,
            serverMessage = "无法解绑最后一个登录方式",
            serverCode = OidcUnlinkController.ERROR_LAST_LOGIN_METHOD,
        )
        val lastMethodController = OidcUnlinkController(
            repository = AuthNetworkRepository(
                oidcStatusApi = { Result.success(OidcStatusDto(enabled = true)) },
                oidcUnlinkApi = { _, _ -> Result.failure(lastMethodError) },
            ),
            tokenProvider = { "tok" },
        )
        lastMethodController.loadStatus()
        assertEquals(
            OidcUnlinkOutcome.Completed(OidcUnlinkMessage.LAST_LOGIN_METHOD),
            lastMethodController.confirmUnlink(),
        )

        val other409 = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 409,
            serverMessage = "conflict",
            serverCode = "OTHER_CONFLICT",
        )
        assertEquals(OidcUnlinkMessage.FAILED, OidcUnlinkController.mapError(other409))
        assertEquals(
            OidcUnlinkMessage.FAILED,
            OidcUnlinkController.mapError(
                ApiException(
                    kind = ApiFailureKind.HTTP,
                    statusCode = 500,
                    serverCode = OidcUnlinkController.ERROR_LAST_LOGIN_METHOD,
                )
            ),
        )
        assertEquals(OidcUnlinkMessage.FAILED, OidcUnlinkController.mapError(RuntimeException("boom")))

        val notOkController = OidcUnlinkController(
            repository = AuthNetworkRepository(
                oidcStatusApi = { Result.success(OidcStatusDto(enabled = true)) },
                oidcUnlinkApi = { _, _ -> Result.success(OidcUnlinkResponse(ok = false, unlinked = false)) },
            ),
            tokenProvider = { "tok" },
        )
        notOkController.loadStatus()
        assertEquals(
            OidcUnlinkOutcome.Completed(OidcUnlinkMessage.FAILED),
            notOkController.confirmUnlink(),
        )

        var blankTokenCalls = 0
        val blankTokenController = OidcUnlinkController(
            repository = AuthNetworkRepository(
                oidcStatusApi = { Result.success(OidcStatusDto(enabled = true)) },
                oidcUnlinkApi = { _, _ ->
                    blankTokenCalls += 1
                    Result.success(OidcUnlinkResponse(ok = true, unlinked = true))
                },
            ),
            tokenProvider = { "   " },
        )
        blankTokenController.loadStatus()
        assertEquals(
            OidcUnlinkOutcome.Completed(OidcUnlinkMessage.FAILED),
            blankTokenController.confirmUnlink(),
        )
        assertEquals(0, blankTokenCalls)
    }

    @Test
    fun confirmUnlinkGuardsAgainstReentrantCalls() = runBlocking {
        val gate = CompletableDeferred<Result<OidcUnlinkResponse>>()
        var calls = 0
        val controller = OidcUnlinkController(
            repository = AuthNetworkRepository(
                oidcStatusApi = { Result.success(OidcStatusDto(enabled = true)) },
                oidcUnlinkApi = { _, _ ->
                    calls += 1
                    gate.await()
                },
            ),
            tokenProvider = { "tok" },
        )
        controller.loadStatus()
        controller.requestUnlink()

        val first = async { controller.confirmUnlink() }
        // Yield until first enters the suspended API call.
        while (!controller.state.value.isWorking) {
            kotlinx.coroutines.yield()
        }
        assertFalse(controller.state.value.showConfirmDialog)
        controller.requestUnlink()
        assertFalse(controller.state.value.showConfirmDialog)
        controller.dismissDialog()
        assertEquals(OidcUnlinkOutcome.Ignored, controller.confirmUnlink())
        assertEquals(1, calls)

        gate.complete(Result.success(OidcUnlinkResponse(ok = true, unlinked = true)))
        assertEquals(OidcUnlinkOutcome.Completed(OidcUnlinkMessage.UNLINKED), first.await())
        assertFalse(controller.state.value.isWorking)
    }

    @Test
    fun repositoryForwardsUnlinkOidcArguments() = runBlocking {
        var capturedToken: String? = null
        var capturedProvider: String? = null
        val repo = AuthNetworkRepository(
            oidcUnlinkApi = { token, provider ->
                capturedToken = token
                capturedProvider = provider
                Result.success(OidcUnlinkResponse(ok = true, unlinked = true))
            },
        )
        val result = repo.unlinkOidc(token = "jwt-xyz")
        assertTrue(result.isSuccess)
        assertEquals("jwt-xyz", capturedToken)
        assertEquals("oidc", capturedProvider)
    }
}
