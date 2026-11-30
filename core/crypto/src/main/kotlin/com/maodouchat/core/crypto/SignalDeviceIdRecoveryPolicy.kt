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
        var current = error
        repeat(4) {
            when (current) {
                is SignalExchangeException -> return current.serverCode
                is com.maodouchat.core.model.ApiException -> return current.serverCode
            }
            current = current?.cause
        }
        return null
    }

    fun shouldRetry(error: Throwable?, attempt: Int, maxAttempts: Int): Boolean =
        attempt >= 0 && maxAttempts > 0 && attempt < maxAttempts - 1 &&
            serverCode(error) == DEVICE_ID_CONFLICT_CODE

    fun invalidatesLocalCrypto(error: Throwable?): Boolean =
        error is IdentityRecoveryFailedException ||
            serverCode(error) == DEVICE_IDENTITY_MISMATCH_CODE

    /**
     * 可以靠「换一个设备槽位」自愈的服务端码。
     *
     * - [DEVICE_IDENTITY_MISMATCH_CODE]：那个槽位上服务端已经记着别的 identity → 换槽重传。
     * - [DEVICE_SESSION_CONFLICT_CODE]：会话绑定的槽位与本次上传的槽位不一致 → 换槽重传。
     *
     * W26（2026-11-30）：[DEVICE_SESSION_CONFLICT_CODE] 原来直接进 [invalidatesLocalCrypto]
     * （**清掉整个本地加密库**）。服务端那时已经在身份不一致时吊销了会话，客户端就算换槽
     * 重传也拿不回那枚会话——于是一次身份不一致被放大成「设备登出 + 后续全部 401」的
     * 401 风暴。现在服务端不再「一次就吊销」，会话冲突改走换槽路径：清库只发生在
     * 换槽耗尽之后（[IdentityRecoveryFailedException]）。
     */
    private val SLOT_REALLOCATABLE_CODES = setOf(DEVICE_IDENTITY_MISMATCH_CODE, DEVICE_SESSION_CONFLICT_CODE)

    /** A proven slot conflict may move either a restored or freshly generated identity. */
    fun shouldReallocateForIdentityMismatch(
        error: Throwable?,
        identityRestoredFromStore: Boolean,
        attempt: Int,
        maxAttempts: Int,
    ): Boolean =
        shouldReallocateSlot(error, identityRestoredFromStore, attempt, maxAttempts) &&
            serverCode(error) == DEVICE_IDENTITY_MISMATCH_CODE

    /**
     * 换槽自愈的判定：身份不一致**或**会话槽位冲突，都允许换一个槽位重传同一枚会话。
     */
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
            DEVICE_SESSION_CONFLICT_CODE -> true
            DEVICE_ID_CONFLICT_CODE -> !identityRestoredFromStore
            else -> false
        }

    /** Plain device-ID collisions keep a restored identity pinned to its persisted slot. */
    fun mayReallocateDeviceId(identityRestoredFromStore: Boolean): Boolean =
        !identityRestoredFromStore
}
