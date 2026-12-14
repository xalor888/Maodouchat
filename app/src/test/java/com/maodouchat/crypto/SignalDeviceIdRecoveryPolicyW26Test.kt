package com.maodouchat.crypto

import com.maodouchat.core.crypto.SignalDeviceIdRecoveryPolicy
import com.maodouchat.core.crypto.toExchangeException
import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.IdentityRecoveryFailedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0-01：会话槽位冲突不再随机换槽，也不清本地加密库。
 *
 * 服务端把「已吊销」与「会话绑定在旧槽位」拆成不同结果：
 * - SESSION_REVOKED：401，重新登录；
 * - DEVICE_SESSION_SLOT_MISMATCH：409，带真实绑定槽位，客户端只对齐该槽位；
 * - 旧 DEVICE_SESSION_CONFLICT：未释放旧绑定，绝不随机换槽。
 */
class SignalDeviceIdRecoveryPolicyW26Test {

    @Test
    fun legacySessionConflictNeverRandomlyReallocatesTheSlot() {
        val conflict = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 409,
            serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_SESSION_CONFLICT_CODE,
        ).toExchangeException()

        assertFalse(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(true, conflict))
        assertFalse(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(false, conflict))
        assertFalse(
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
        // 即使被包进恢复失败异常，也不能因为会话问题清掉本地身份/历史。
        assertFalse(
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

    @Test
    fun slotMismatchAdoptsTheServerSlotAndDoesNotWipeLocalCrypto() {
        val mismatch = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 409,
            serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_SESSION_SLOT_MISMATCH_CODE,
            boundDeviceId = 7,
        ).toExchangeException()

        assertEquals(7, SignalDeviceIdRecoveryPolicy.serverBoundDeviceId(mismatch))
        assertEquals(
            7,
            SignalDeviceIdRecoveryPolicy.boundDeviceIdForSlotRetry(
                mismatch,
                currentDeviceId = 9,
                attemptedDeviceIds = setOf(9),
                attempt = 0,
                maxAttempts = 2,
            ),
        )
        assertFalse(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(false, mismatch))
        assertFalse(SignalDeviceIdRecoveryPolicy.invalidatesLocalCrypto(mismatch))
    }
}
