package com.maodouchat.settings.server

import android.content.Context
import com.maodouchat.core.session.ServerSwitchResult
import com.maodouchat.network.ApiConfig
import com.maodouchat.core.model.ServerChangeResult
import com.maodouchat.network.TokenManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI

internal data class ServerSwitchCredentials(
    val accessToken: String?,
    val refreshToken: String?,
    val userId: String?,
    val accessTokenExpiresAt: Long,
    val refreshTokenExpiresAt: Long,
)

internal interface ServerSwitchCredentialStore {
    fun snapshot(): ServerSwitchCredentials
    fun restore(credentials: ServerSwitchCredentials): Boolean
}

/**
 * Transaction coordinator ensuring safe, atomic switching between backend server hosts.
 * Protects against credential replay attacks and cross-domain token leaks.
 */
class ServerSwitchTransaction internal constructor(
    private val credentialStore: ServerSwitchCredentialStore,
    private val switchServer: suspend (String) -> ServerChangeResult,
    private val currentBaseUrl: () -> String,
) {
    constructor(context: Context) : this(
        credentialStore = TokenManagerCredentialStore(context),
        switchServer = { normalized -> ApiConfig.switchServer(normalized, context) },
        currentBaseUrl = { ApiConfig.BASE_URL },
    )

    /**
     * Executes server switch with transactional isolation.
     *
     * 旧凭据必须保留到 [ApiConfig.switchServer] 内部清理为止：服务端 logout / 退推送 /
     * 停定位都在那一步用旧 token 发请求。切换失败时按完整快照回滚 access/refresh/expiry/userId。
     */
    suspend fun executeSwitch(targetUrl: String): ServerSwitchResult = withContext(Dispatchers.IO) {
        val trimmed = targetUrl.trim()
        val validationError = validateServerUrl(trimmed)
        if (validationError != null) {
            return@withContext ServerSwitchResult.Failure(validationError, rolledBack = false)
        }

        val normalized = normalizeUrl(trimmed)
        val previousBaseUrl = currentBaseUrl()

        if (normalized.equals(previousBaseUrl.trimEnd('/'), ignoreCase = true)) {
            return@withContext ServerSwitchResult.Unchanged
        }

        val previousCredentials = credentialStore.snapshot()

        try {
            // 凭据清理/服务端注销由 ApiConfig.switchServer 在旧 host 仍生效时完成，
            // 这里不能再提前 clear，否则 logout/退推/停定位读不到 token。
            val changeResult = switchServer(normalized)
            when (changeResult) {
                is ServerChangeResult.Changed -> {
                    ServerSwitchResult.Success(oldUrl = previousBaseUrl, newUrl = normalized)
                }
                is ServerChangeResult.Unchanged -> {
                    ServerSwitchResult.Unchanged
                }
                is ServerChangeResult.Failed -> {
                    ServerSwitchResult.Failure(
                        changeResult.message,
                        rolledBack = credentialStore.restore(previousCredentials),
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            ServerSwitchResult.Failure(
                e.message ?: "Unknown server switch error",
                rolledBack = credentialStore.restore(previousCredentials),
            )
        }
    }

    companion object {
        fun validateServerUrl(url: String): String? {
            if (url.isBlank()) return "Server address cannot be empty"
            return try {
                val uri = URI(url)
                val scheme = uri.scheme?.lowercase()
                if (scheme != "http" && scheme != "https") {
                    return "Only http:// or https:// addresses are supported"
                }
                if (uri.host.isNullOrBlank()) {
                    return "Invalid host in server address"
                }
                null
            } catch (e: Exception) {
                "Malformed URL: ${e.message}"
            }
        }

        fun normalizeUrl(url: String): String {
            return url.trim().trimEnd('/')
        }
    }
}

private class TokenManagerCredentialStore(
    private val context: Context,
) : ServerSwitchCredentialStore {
    private val tokenManager: TokenManager
        get() = TokenManager.getInstance(context)

    override fun snapshot(): ServerSwitchCredentials = ServerSwitchCredentials(
        accessToken = tokenManager.getToken(),
        refreshToken = tokenManager.getRefreshToken(),
        userId = tokenManager.getUserId(),
        accessTokenExpiresAt = tokenManager.getAccessTokenExpiresAt(),
        refreshTokenExpiresAt = tokenManager.getRefreshTokenExpiresAt(),
    )

    override fun restore(credentials: ServerSwitchCredentials): Boolean {
        val accessToken = credentials.accessToken
        // 切换前未登录：没有凭据可回滚。
        if (accessToken.isNullOrBlank()) return true
        val refreshToken = credentials.refreshToken
        val userId = credentials.userId
        if (!refreshToken.isNullOrBlank() && !userId.isNullOrBlank()) {
            return tokenManager.saveAuthSession(
                token = accessToken,
                refreshToken = refreshToken,
                userId = userId,
                accessTokenExpiresAt = credentials.accessTokenExpiresAt,
                refreshTokenExpiresAt = credentials.refreshTokenExpiresAt,
            )
        }
        val savedToken = tokenManager.saveToken(accessToken)
        val savedRefresh = if (!refreshToken.isNullOrBlank()) {
            tokenManager.saveRefreshToken(refreshToken)
        } else {
            true
        }
        val savedUser = if (!userId.isNullOrBlank()) tokenManager.saveUserId(userId) else true
        val savedExpiry = tokenManager.saveTokenExpiries(
            credentials.accessTokenExpiresAt,
            credentials.refreshTokenExpiresAt,
        )
        return savedToken && savedRefresh && savedUser && savedExpiry
    }
}
