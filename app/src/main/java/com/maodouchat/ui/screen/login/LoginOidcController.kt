package com.maodouchat.ui.screen.login

import com.maodouchat.core.model.AppLinkRouter
import com.maodouchat.core.model.AuthResponse
import com.maodouchat.core.model.sanitizeHttpUrl
import com.maodouchat.data.repository.AuthNetworkRepository
import kotlinx.coroutines.CancellationException

internal sealed interface OidcStartResult {
    data class Launch(val authorizationUrl: String) : OidcStartResult
    data class Failure(val error: Throwable?) : OidcStartResult
}

internal sealed interface OidcExchangeResult {
    data class Success(val auth: AuthResponse) : OidcExchangeResult
    data class Failure(val error: Throwable?) : OidcExchangeResult
}

/**
 * 纯 Kotlin OIDC 登录流程编排（便于 JVM 单测覆盖状态查询、授权 URL 校验与授权码换票）。
 */
internal class LoginOidcController(
    private val repository: AuthNetworkRepository,
) {
    suspend fun fetchEnabled(): Boolean = try {
        repository.getOidcStatus().getOrNull()?.enabled == true
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        false
    }

    suspend fun start(
        redirectTo: String = AppLinkRouter.OIDC_CALLBACK_REDIRECT,
    ): OidcStartResult = try {
        repository.startOidc(redirectTo).fold(
            onSuccess = { response ->
                val url = AppLinkRouter.sanitizeHttpUrl(response.authorizationUrl)
                if (response.ok && url != null && isSecureAuthorizationUrl(url)) {
                    OidcStartResult.Launch(url)
                } else {
                    OidcStartResult.Failure(null)
                }
            },
            onFailure = { error -> OidcStartResult.Failure(error) },
        )
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        OidcStartResult.Failure(error)
    }

    /** 授权页必须走 HTTPS；仅允许本机回环 http（开发/自托管本机调试）。 */
    private fun isSecureAuthorizationUrl(url: String): Boolean {
        if (url.startsWith("https://", ignoreCase = true)) return true
        val lower = url.lowercase()
        return lower.startsWith("http://localhost") ||
            lower.startsWith("http://127.0.0.1") ||
            lower.startsWith("http://[::1]")
    }

    suspend fun exchange(code: String): OidcExchangeResult {
        val cleanCode = code.trim()
        if (cleanCode.isEmpty()) return OidcExchangeResult.Failure(null)
        return try {
            repository.exchangeOidc(cleanCode).fold(
                onSuccess = { auth ->
                    if (auth.token.isBlank() || auth.userId.isBlank()) {
                        OidcExchangeResult.Failure(null)
                    } else {
                        OidcExchangeResult.Success(auth)
                    }
                },
                onFailure = { error -> OidcExchangeResult.Failure(error) },
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            OidcExchangeResult.Failure(error)
        }
    }
}
