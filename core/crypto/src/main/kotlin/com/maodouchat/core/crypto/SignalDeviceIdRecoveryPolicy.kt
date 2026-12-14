package com.maodouchat.core.crypto

import com.maodouchat.core.model.IdentityRecoveryFailedException

/**
 * Decides whether a failed key upload is retryable with a newly allocated device id.
 *
 * The transport layer wraps [com.maodouchat.core.model.ApiException] as
 * [SignalExchangeException], so callers must inspect the preserved server code rather
 * than rely on the exception class alone.
 */
object SignalDeviceIdRecoveryPolicy {
    const val DEVICE_ID_CONFLICT_CODE = "DEVICE_ID_CONFLICT"
    const val DEVICE_IDENTITY_MISMATCH_CODE = "DEVICE_IDENTITY_MISMATCH"
    const val DEVICE_SESSION_CONFLICT_CODE = "DEVICE_SESSION_CONFLICT"
    const val DEVICE_SESSION_SLOT_MISMATCH_CODE = "DEVICE_SESSION_SLOT_MISMATCH"
    const val SESSION_REVOKED_CODE = "SESSION_REVOKED"
    const val DEVICE_ID_MIGRATION_PENDING_MARKER = "pending"
    const val DEVICE_STATUS_CONFIRMED = "CONFIRMED"
    const val DEVICE_STATUS_PENDING = "PENDING"

    fun isConfirmedDeviceStatus(status: String?): Boolean =
        status?.trim()?.equals(DEVICE_STATUS_CONFIRMED, ignoreCase = true) == true

    fun isPendingDeviceStatus(status: String?): Boolean =
        status?.trim()?.equals(DEVICE_STATUS_PENDING, ignoreCase = true) == true

    /** A present marker is fail-closed, including a damaged/blank value. */
    fun isMigrationPendingMarkerPresent(value: String?): Boolean = value != null

    fun serverCode(error: Throwable?): String? {
        return serverFailure(error)?.first
    }

    fun serverBoundDeviceId(error: Throwable?): Int? {
        return serverFailure(error)?.second
    }

    private fun serverFailure(error: Throwable?): Pair<String?, Int?>? {
        var current = error
        repeat(4) {
            when (current) {
                is SignalExchangeException -> return current.serverCode to current.boundDeviceId
                is com.maodouchat.core.model.ApiException ->
                    return current.serverCode to current.boundDeviceId
            }
            current = current?.cause
        }
        return null
    }

    fun shouldRetry(error: Throwable?, attempt: Int, maxAttempts: Int): Boolean =
        attempt >= 0 && maxAttempts > 0 && attempt < maxAttempts - 1 &&
            serverCode(error) == DEVICE_ID_CONFLICT_CODE

    /**
     * 只有「服务端明确判定本地身份不可信」才允许清本地加密库。
     *
     * 会话槽位冲突、会话已吊销、绑定到别的槽位都属于**会话/槽位**问题：
     * 本地身份和聊天历史仍然有效，清库只会把一次可恢复的登录问题放大成数据丢失。
     * [IdentityRecoveryFailedException] 也必须看它包住的根因，不能一律清库。
     */
    fun invalidatesLocalCrypto(error: Throwable?): Boolean =
        serverCode(error) == DEVICE_IDENTITY_MISMATCH_CODE

    /**
     * 可以靠「换一个设备槽位」自愈的服务端码。
     *
     * - [DEVICE_IDENTITY_MISMATCH_CODE]：那个槽位上服务端已经记着别的 identity → 换槽重传。
     *
     * W26/P0-01：会话冲突不再随机换槽。服务端在会话绑定到别的槽位时返回
     * [DEVICE_SESSION_SLOT_MISMATCH_CODE] 并带上真实槽位；客户端只对齐该槽位，
     * 不对 [DEVICE_SESSION_CONFLICT_CODE] 这种未释放旧绑定的旧错误码随机试下一个槽位。
     */
    private val SLOT_REALLOCATABLE_CODES = setOf(DEVICE_IDENTITY_MISMATCH_CODE)

    /** A proven slot conflict may move either a restored or freshly generated identity. */
    fun shouldReallocateForIdentityMismatch(
        error: Throwable?,
        identityRestoredFromStore: Boolean,
        attempt: Int,
        maxAttempts: Int,
    ): Boolean =
        shouldReallocateSlot(error, identityRestoredFromStore, attempt, maxAttempts) &&
            serverCode(error) == DEVICE_IDENTITY_MISMATCH_CODE

    /** 换槽自愈的判定：只有服务端明确回身份不一致才允许换一个槽位重传。 */
    fun shouldReallocateSlot(
        error: Throwable?,
        identityRestoredFromStore: Boolean,
        attempt: Int,
        maxAttempts: Int,
    ): Boolean =
        mayReallocateDeviceId(identityRestoredFromStore, error) &&
            serverCode(error) in SLOT_REALLOCATABLE_CODES &&
            attempt >= 0 &&
            maxAttempts > 0 &&
            attempt < maxAttempts - 1

    /** Once migration has started, another occupied candidate can be skipped safely. */
    fun shouldRetryMigrationCandidate(
        error: Throwable?,
        attempt: Int,
        maxAttempts: Int,
    ): Boolean =
        attempt >= 0 &&
            maxAttempts > 0 &&
            attempt < maxAttempts - 1 &&
            serverCode(error) in setOf(DEVICE_ID_CONFLICT_CODE, DEVICE_IDENTITY_MISMATCH_CODE)

    /**
     * 服务端明确告知会话真正绑定的槽位时，返回可供客户端对齐的候选槽位。
     *
     * 只接受合法范围、与当前候选不同、本轮尚未尝试过的槽位；畸形/缺失的
     * `boundDeviceId` 一律失败，绝不退回随机换槽。
     */
    fun boundDeviceIdForSlotRetry(
        error: Throwable?,
        currentDeviceId: Int,
        attemptedDeviceIds: Set<Int>,
        attempt: Int,
        maxAttempts: Int,
    ): Int? {
        if (serverCode(error) != DEVICE_SESSION_SLOT_MISMATCH_CODE) return null
        if (attempt < 0 || maxAttempts <= 0 || attempt >= maxAttempts - 1) return null
        val boundDeviceId = serverBoundDeviceId(error) ?: return null
        if (boundDeviceId !in MIN_DEVICE_ID_RANGE) return null
        if (boundDeviceId == currentDeviceId || boundDeviceId in attemptedDeviceIds) return null
        return boundDeviceId
    }

    /** 会话已吊销：必须重新认证，不能靠换槽自愈。 */
    fun requiresReauthentication(error: Throwable?): Boolean =
        serverCode(error) == SESSION_REVOKED_CODE

    fun availableCandidate(
        candidate: Int,
        previousDeviceId: Int,
        occupiedDeviceIds: Set<Int>,
        attemptedDeviceIds: Set<Int> = emptySet(),
        minDeviceId: Int = 2,
        maxDeviceId: Int = 255,
    ): Int? = candidate.takeIf {
        it in minDeviceId..maxDeviceId &&
            it != previousDeviceId &&
            it !in occupiedDeviceIds &&
            it !in attemptedDeviceIds
    }

    /**
     * Device-ID collisions keep the historical restored-identity behavior. An explicit
     * identity mismatch is different: retaining the local identity on a fresh slot never
     * overwrites the server's existing key material, regardless of whether the pair was
     * restored or freshly generated.
     */
    fun mayReallocateDeviceId(identityRestoredFromStore: Boolean, error: Throwable?): Boolean =
        when (serverCode(error)) {
            DEVICE_IDENTITY_MISMATCH_CODE -> true
            DEVICE_ID_CONFLICT_CODE -> !identityRestoredFromStore
            else -> false
        }

    /** Plain device-ID collisions keep a restored identity pinned to its persisted slot. */
    fun mayReallocateDeviceId(identityRestoredFromStore: Boolean): Boolean =
        !identityRestoredFromStore

    private val MIN_DEVICE_ID_RANGE = 1..255
}
