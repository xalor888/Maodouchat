package com.maodouchat.crypto

import com.maodouchat.core.crypto.SignalDeviceIdRecoveryPolicy
import com.maodouchat.core.crypto.toExchangeException
import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.IdentityRecoveryFailedException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * W26：客户端侧「会话槽位冲突」必须走**换槽**自愈，而不是一刀切清掉本地加密库。
 *
 * 修复前：服务端在身份不一致时**吊销整枚会话**，客户端的换槽重传用的还是那枚已死的
 * 会话（服务端只会回 DEVICE_SESSION_CONFLICT），于是客户端清库重来——一次身份不一致
 * 被放大成「整台设备登出 + 后续全部 401」的 401 风暴。
 *
 * 修复后：服务端不再「一次就吊销」，槽位绑定被释放；客户端遇到 DEVICE_SESSION_CONFLICT
 * 会换一个槽位重传同一枚会话；**只有换槽耗尽**（IdentityRecoveryFailedException）才清本地
 * 加密库。
 */
class SignalDeviceIdRecoveryPolicyW26Test {

    @Test
    fun sessionConflictMayReallocateTheSlot() {
        val conflict = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 409,
            serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_SESSION_CONFLICT_CODE,
        ).toExchangeException()

        assertTrue(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(true, conflict))
        assertTrue(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(false, conflict))
        assertTrue(
            SignalDeviceIdRecoveryPolicy.shouldReallocateSlot(
                conflict,
                identityRestoredFromStore = false,
                attempt = 0,
                maxAttempts = 4,
            )
        )
    }

    @Test
    fun sessionConflictDoesNotWipeTheLocalCrypto() {
        val conflict = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 409,
            serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_SESSION_CONFLICT_CODE,
        ).toExchangeException()

        assertFalse(SignalDeviceIdRecoveryPolicy.invalidatesLocalCrypto(conflict))
        // 只有换槽耗尽之后才清本地加密库。
        assertTrue(
            SignalDeviceIdRecoveryPolicy.invalidatesLocalCrypto(
                IdentityRecoveryFailedException(conflict)
            )
        )
    }

    @Test
    fun identityMismatchStillTakesTheSlotReallocationPath() {
        val mismatch = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 409,
            serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_IDENTITY_MISMATCH_CODE,
        ).toExchangeException()

        assertTrue(
            SignalDeviceIdRecoveryPolicy.shouldReallocateSlot(
                mismatch,
                identityRestoredFromStore = false,
                attempt = 0,
                maxAttempts = 4,
            )
        )
        // 身份不一致仍然是「本地身份已不可信」的信号：换槽耗尽时必须清。
        assertTrue(SignalDeviceIdRecoveryPolicy.invalidatesLocalCrypto(mismatch))
    }
}
