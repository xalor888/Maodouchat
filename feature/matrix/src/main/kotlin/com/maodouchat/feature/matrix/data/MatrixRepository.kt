package com.maodouchat.feature.matrix.data

import android.content.Context
import com.maodouchat.feature.matrix.domain.MatrixLoginResult
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixRoomSummary
import com.maodouchat.feature.matrix.domain.MatrixSession
import com.maodouchat.feature.matrix.domain.MatrixSessionStore
import java.util.UUID
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The five operations the first Matrix slice needs, kept independent from
 * Compose so the ViewModel stays small and the HTTP protocol stays testable.
 */
class MatrixRepository(
    private val context: Context,
    private val api: HttpMatrixApi,
    private val sessionStore: MatrixSessionStore,
) {

    fun savedSession(): MatrixSession? = sessionStore.load()

    fun savedSyncToken(): String? = sessionStore.loadSyncToken()

    suspend fun login(homeserverUrl: String, username: String, password: String): MatrixLoginResult {
        // Prefer the real Matrix Rust SDK for authentication. If the native
        // runtime is unavailable on a particular ABI, fall back to the
        // Client-Server login endpoint so the feature still works.
        val native = withTimeoutOrNull(20_000) {
            runCatching { MatrixRustSdk.login(context, homeserverUrl, username, password) }.getOrNull()
        }
        if (native != null) {
            sessionStore.save(native)
            return MatrixLoginResult.Success(native, backend = "Rust SDK")
        }
        val result = api.login(homeserverUrl, username, password)
        if (result is MatrixLoginResult.Success) {
            sessionStore.save(result.session)
        }
        return result
    }

    suspend fun initialSync(session: MatrixSession): HttpMatrixApi.SyncResult =
        api.sync(session = session, since = null, timeoutMs = 0)

    /** One long-poll step. The caller passes the previous `next_batch`. */
    suspend fun incrementalSync(
        session: MatrixSession,
        since: String,
        timeoutMs: Long = 30_000,
    ): HttpMatrixApi.SyncResult =
        api.sync(session = session, since = since, timeoutMs = timeoutMs)

    suspend fun rooms(session: MatrixSession): List<MatrixRoomSummary> =
        initialSync(session).rooms

    suspend fun messages(session: MatrixSession, roomId: String): List<MatrixMessage> =
        api.fetchMessages(session, roomId)

    suspend fun sendText(
        session: MatrixSession,
        roomId: String,
        text: String,
        transactionId: String = UUID.randomUUID().toString(),
    ): MatrixMessage = api.sendTextMessage(session, roomId, text, transactionId)

    suspend fun logout(session: MatrixSession) {
        api.logout(session)
        sessionStore.clear()
    }

    fun persistSyncToken(token: String) {
        sessionStore.saveSyncToken(token)
    }
}
