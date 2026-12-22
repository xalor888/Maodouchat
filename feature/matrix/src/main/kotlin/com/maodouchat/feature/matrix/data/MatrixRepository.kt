package com.maodouchat.feature.matrix.data

import android.content.Context
import com.maodouchat.feature.matrix.domain.MatrixAttachment
import com.maodouchat.feature.matrix.domain.MatrixCreateRoomResult
import com.maodouchat.feature.matrix.domain.MatrixLoginResult
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixMessagePage
import com.maodouchat.feature.matrix.domain.MatrixRoomSummary
import com.maodouchat.feature.matrix.domain.MatrixSdkResult
import com.maodouchat.feature.matrix.domain.MatrixSession
import com.maodouchat.feature.matrix.domain.MatrixSessionStore
import com.maodouchat.feature.matrix.domain.MatrixStoreSecurity
import com.maodouchat.feature.matrix.domain.MatrixSyncBackend
import com.maodouchat.feature.matrix.domain.MatrixSyncState
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.matrix.rustcomponents.sdk.RoomNotificationMode

/**
 * Feature-facing facade. The SDK is the primary path for sync, timelines,
 * sending, encryption and media; [HttpMatrixApi] is kept as an explicit
 * fallback for devices where the native library cannot start. The fallback
 * cannot decrypt encrypted rooms and is labelled as such in the UI.
 */
class MatrixRepository(
    private val context: Context,
    private val api: HttpMatrixApi,
    private val sessionStore: MatrixSessionStore,
) {

    fun savedSession(): MatrixSession? = sessionStore.load()

    suspend fun login(homeserverUrl: String, username: String, password: String): MatrixLoginResult {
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

    suspend fun connect(session: MatrixSession): MatrixSdkResult<Unit> =
        MatrixRustSdk.start(context, session)

    fun isSdkConnected(session: MatrixSession): Boolean =
        MatrixRustSdk.currentSession() == session &&
            MatrixRustSdk.syncState.value != MatrixSyncState.ERROR

    fun sdkRooms() = MatrixRustSdk.rooms

    suspend fun httpRooms(session: MatrixSession): List<MatrixRoomSummary> = withContext(Dispatchers.IO) {
        val result = api.sync(session = session, since = null, timeoutMs = 0)
        sessionStore.saveSyncToken(result.nextBatch)
        result.rooms
    }

    suspend fun openSdkTimeline(roomId: String): MatrixSdkResult<MatrixSdkTimeline> =
        MatrixRustSdk.openTimeline(roomId)

    suspend fun httpMessages(session: MatrixSession, roomId: String): List<MatrixMessage> =
        api.fetchMessages(session, roomId)

suspend fun httpMessagesPage(
session: MatrixSession,
roomId: String,
from: String?,
limit: Int = 50,
): MatrixMessagePage = api.fetchMessagesPage(session, roomId, from, limit)

    /** SDK sends return null; HTTP fallback returns the created message so it can be appended. */
    suspend fun sendText(
        session: MatrixSession,
        roomId: String,
        text: String,
    ): MatrixSdkResult<MatrixMessage?> {
        if (isSdkConnected(session)) {
            return when (val result = MatrixRustSdk.sendText(roomId, text)) {
                is MatrixSdkResult.Success -> MatrixSdkResult.Success(null)
                is MatrixSdkResult.Failure -> result
            }
        }
        return runCatching {
            api.sendTextMessage(session, roomId, text, UUID.randomUUID().toString())
        }.fold(
            onSuccess = { MatrixSdkResult.Success(it) },
            onFailure = { MatrixSdkResult.Failure(it.message ?: "发送失败", it) },
        )
    }

    suspend fun sendAttachment(roomId: String, attachment: MatrixAttachment): MatrixSdkResult<Unit> =
        MatrixRustSdk.sendAttachment(roomId, attachment)

    suspend fun createEncryptedRoom(name: String, inviteUserId: String?): MatrixSdkResult<MatrixCreateRoomResult> =
        MatrixRustSdk.createEncryptedRoom(name, inviteUserId)

    suspend fun invite(roomId: String, userId: String): MatrixSdkResult<Unit> =
        MatrixRustSdk.invite(roomId, userId)

    suspend fun acceptInvite(roomId: String): MatrixSdkResult<Unit> =
        MatrixRustSdk.acceptInvite(roomId)

    suspend fun notificationMode(roomId: String): RoomNotificationMode =
        MatrixRustSdk.notificationMode(roomId)

    suspend fun setRoomNotificationMode(roomId: String, mode: RoomNotificationMode): MatrixSdkResult<Unit> =
        MatrixRustSdk.setRoomNotificationMode(roomId, mode)

    suspend fun thumbnail(url: String): ByteArray? = MatrixRustSdk.loadThumbnail(url)

    suspend fun fullMedia(url: String): ByteArray? = MatrixRustSdk.loadMedia(url)

    suspend fun requestDeviceVerification(): MatrixSdkResult<Unit> =
        MatrixRustSdk.requestDeviceVerification()

    suspend fun acceptVerification(): MatrixSdkResult<Unit> = MatrixRustSdk.acceptVerification()

    suspend fun startSasVerification(): MatrixSdkResult<Unit> = MatrixRustSdk.startSasVerification()

    suspend fun approveVerification(): MatrixSdkResult<Unit> = MatrixRustSdk.approveVerification()

    suspend fun cancelVerification(): MatrixSdkResult<Unit> = MatrixRustSdk.cancelVerification()

    fun verificationState() = MatrixRustSdk.verification

    suspend fun logout(session: MatrixSession) {
        MatrixRustSdk.stop()
        api.logout(session)
        MatrixStoreSecurity.deleteStore(context)
        sessionStore.clear()
    }

    fun backendFor(session: MatrixSession): MatrixSyncBackend =
        if (isSdkConnected(session)) MatrixSyncBackend.SDK else MatrixSyncBackend.HTTP_FALLBACK
}
