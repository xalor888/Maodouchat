package com.maodouchat.feature.matrix.domain

/**
 * Small, SDK-free models used by the Matrix UI and the persistence layer.
 * They keep [org.matrix.rustcomponents.sdk] types out of the Compose layer and
 * make the sync/message parsing unit-testable without loading the Rust library.
 */

data class MatrixSession(
    val homeserverUrl: String,
    val userId: String,
    val deviceId: String,
    val accessToken: String,
    val refreshToken: String? = null,
)

data class MatrixRoomSummary(
    val roomId: String,
    val name: String,
    val canonicalAlias: String? = null,
    val alternativeAliases: List<String> = emptyList(),
    val topic: String? = null,
    val avatarUrl: String? = null,
    val lastMessage: String? = null,
    val lastMessageTimestamp: Long? = null,
    val unreadCount: Long = 0,
    val isDirect: Boolean = false,
    val isEncrypted: Boolean = false,
    val isInvited: Boolean = false,
)

enum class MatrixMessageKind {
    TEXT,
    NOTICE,
    IMAGE,
    FILE,
    ENCRYPTED,
    OTHER,
}

data class MatrixMessage(
    val eventId: String,
    val roomId: String,
    val senderId: String,
    val senderName: String?,
    val body: String,
    val timestamp: Long,
    val isOwn: Boolean,
    val sendState: SendState = SendState.SENT,
    val kind: MatrixMessageKind = MatrixMessageKind.TEXT,
    val mediaUrl: String? = null,
    val fileName: String? = null,
    val mimeType: String? = null,
    val mediaWidth: Int? = null,
    val mediaHeight: Int? = null,
    val mediaSize: Long? = null,
    val isEncryptedRoom: Boolean = false,
    val decryptionFailed: Boolean = false,
) {
    enum class SendState { SENDING, SENT, FAILED }
}

enum class MatrixSyncBackend { SDK, HTTP_FALLBACK }

enum class MatrixSyncState {
    IDLE,
    SYNCING,
    OFFLINE,
    ERROR,
}

/** A file that has already been copied into app-owned storage and is ready to upload. */
data class MatrixAttachment(
    val path: String,
    val fileName: String,
    val mimeType: String,
    val size: Long,
    val width: Int? = null,
    val height: Int? = null,
    val kind: Kind = Kind.FILE,
) {
    enum class Kind { IMAGE, FILE }
}

data class MatrixCreateRoomResult(
    val roomId: String,
    val encrypted: Boolean,
)

sealed interface MatrixLoginResult {
    data class Success(
        val session: MatrixSession,
        val backend: String = "REST",
    ) : MatrixLoginResult
    data class Failure(val reason: String, val cause: Throwable? = null) : MatrixLoginResult
}

sealed interface MatrixSdkResult<out T> {
    data class Success<T>(val value: T) : MatrixSdkResult<T>
    data class Failure(val reason: String, val cause: Throwable? = null) : MatrixSdkResult<Nothing>
}

/**
 * Normalizes what a user typed into a homeserver base URL.
 *
 * Accepts `matrix.org`, `https://matrix.org`, `https://matrix.org/` and strips a
 * trailing `/_matrix` or `/` path. Returns null when the input is blank or not
 * http(s), so the login form can reject it before any network call.
 */
fun normalizeHomeserverUrl(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
        trimmed
    } else {
        "https://$trimmed"
    }
    val withoutTrailingSlash = withScheme.trimEnd('/')
    if (withoutTrailingSlash.length <= "https://".length) return null
    if (!withoutTrailingSlash.startsWith("http://") && !withoutTrailingSlash.startsWith("https://")) {
        return null
    }
    return withoutTrailingSlash.removeSuffix("/_matrix")
}
