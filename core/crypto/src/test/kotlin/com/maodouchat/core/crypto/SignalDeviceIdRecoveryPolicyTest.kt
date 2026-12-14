package com.maodouchat.core.crypto

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.DevicePendingApprovalException
import com.maodouchat.core.model.DeviceStatusUnavailableException
import com.maodouchat.core.model.IdentityRecoveryFailedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalDeviceIdRecoveryPolicyTest {

    @Test
    fun mappedApiErrorKeepsDeviceConflictCode() {
        val mapped = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            ).toExchangeException()

        assertEquals(SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE, mapped.serverCode)
        assertTrue(SignalDeviceIdRecoveryPolicy.shouldRetry(mapped, attempt = 0, maxAttempts = 4))
        assertFalse(SignalDeviceIdRecoveryPolicy.shouldRetry(mapped, attempt = 3, maxAttempts = 4))
        assertFalse(SignalDeviceIdRecoveryPolicy.invalidatesLocalCrypto(mapped))
    }

    @Test
    fun restoredIdentityNeverMovesToAnotherDeviceId() {
        assertFalse(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(identityRestoredFromStore = true))
        assertTrue(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(identityRestoredFromStore = false))
    }

    @Test
    fun identityMismatchInvalidatesLocalCryptoAndIsNotRetriedAsDeviceCollision() {
        val mapped = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_IDENTITY_MISMATCH_CODE,
            ).toExchangeException()

        assertTrue(SignalDeviceIdRecoveryPolicy.invalidatesLocalCrypto(mapped))
        assertFalse(SignalDeviceIdRecoveryPolicy.shouldRetry(mapped, attempt = 0, maxAttempts = 4))
        assertTrue(
            SignalDeviceIdRecoveryPolicy.shouldReallocateForIdentityMismatch(
                mapped,
                identityRestoredFromStore = true,
                attempt = 0,
                maxAttempts = 4,
            )
        )
        assertTrue(
            SignalDeviceIdRecoveryPolicy.shouldReallocateForIdentityMismatch(
                mapped,
                identityRestoredFromStore = false,
                attempt = 0,
                maxAttempts = 4,
            )
        )
        assertTrue(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(true, mapped))
        assertTrue(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(false, mapped))
    }

    @Test
    fun sessionConflictAndItsExhaustionNeverWipeTheLocalCrypto() {
        val conflict = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_SESSION_CONFLICT_CODE,
            ).toExchangeException()

        // 会话槽位冲突是会话/槽位问题，不是本地身份不可信：不换槽、也不清库。
        assertFalse(SignalDeviceIdRecoveryPolicy.invalidatesLocalCrypto(conflict))
        assertFalse(
            SignalDeviceIdRecoveryPolicy.invalidatesLocalCrypto(
                IdentityRecoveryFailedException(conflict)
            )
        )
    }

    @Test
    fun candidateMustBeUnusedAndDifferentFromPreviousId() {
        assertEquals(
            9,
            SignalDeviceIdRecoveryPolicy.availableCandidate(
                candidate = 9,
                previousDeviceId = 7,
                occupiedDeviceIds = setOf(2, 3),
                attemptedDeviceIds = setOf(4),
            )
        )
        assertEquals(
            null,
            SignalDeviceIdRecoveryPolicy.availableCandidate(
                candidate = 7,
                previousDeviceId = 7,
                occupiedDeviceIds = emptySet(),
            )
        )
        assertEquals(
            null,
            SignalDeviceIdRecoveryPolicy.availableCandidate(
                candidate = 9,
                previousDeviceId = 7,
                occupiedDeviceIds = setOf(9),
            )
        )
    }

    @Test
    fun ordinaryDeviceConflictKeepsRestoredIdentityPinned() {
        val mapped = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            ).toExchangeException()

        assertFalse(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(true, mapped))
        assertTrue(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(false, mapped))
    }

    @Test
    fun migrationRetriesAnotherOccupiedCandidateAndStopsOnLegacySessionConflict() {
        val collision = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            ).toExchangeException()
        val sessionConflict = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_SESSION_CONFLICT_CODE,
            ).toExchangeException()

        assertTrue(SignalDeviceIdRecoveryPolicy.shouldRetryMigrationCandidate(collision, 1, 4))
        assertFalse(
            "旧 DEVICE_SESSION_CONFLICT 没有释放绑定，迁移中也不能再随机换一个槽位",
            SignalDeviceIdRecoveryPolicy.shouldRetryMigrationCandidate(sessionConflict, 1, 4),
        )
    }

    @Test
    fun pendingApprovalIsDistinctFromConfirmedAndDoesNotInvalidateLocalStore() {
        assertTrue(SignalDeviceIdRecoveryPolicy.isPendingDeviceStatus(" pending "))
        assertTrue(SignalDeviceIdRecoveryPolicy.isConfirmedDeviceStatus("confirmed"))
        assertFalse(SignalDeviceIdRecoveryPolicy.isConfirmedDeviceStatus("PENDING"))
        assertFalse(
            SignalDeviceIdRecoveryPolicy.invalidatesLocalCrypto(
                DevicePendingApprovalException(9),
            ),
        )
    }

    @Test
    fun unavailableStatusIsTransientAndDoesNotPretendToBePending() {
        val error = DeviceStatusUnavailableException()
        assertFalse(SignalDeviceIdRecoveryPolicy.isPendingDeviceStatus(null))
        assertFalse(SignalDeviceIdRecoveryPolicy.invalidatesLocalCrypto(error))
    }

    @Test
    fun legacyBundleFallbackRequiresExplicitHttp404() {
        assertTrue(
                ApiException(ApiFailureKind.HTTP, statusCode = 404).shouldUseLegacyBundleEndpoint()
        )
        assertFalse(
                ApiException(ApiFailureKind.HTTP, statusCode = 401).shouldUseLegacyBundleEndpoint()
        )
        assertFalse(
                ApiException(ApiFailureKind.NETWORK).shouldUseLegacyBundleEndpoint()
        )
        assertFalse(
                ApiException(ApiFailureKind.TIMEOUT).shouldUseLegacyBundleEndpoint()
        )
    }

    @Test
    fun migrationMarkerIsFailClosedAcrossProcessRestore() {
        assertTrue(
            SignalDeviceIdRecoveryPolicy.isMigrationPendingMarkerPresent(
                SignalDeviceIdRecoveryPolicy.DEVICE_ID_MIGRATION_PENDING_MARKER,
            )
        )
        // A damaged row must not silently reactivate the old ratchet after a restart.
        assertTrue(SignalDeviceIdRecoveryPolicy.isMigrationPendingMarkerPresent(""))
        assertFalse(SignalDeviceIdRecoveryPolicy.isMigrationPendingMarkerPresent(null))
    }

    @Test
    fun serverCodeUnwrapsWrappedTransportErrorsAndStopsAtPlainFailures() {
        val api = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            ).toExchangeException()
        val wrapped = SignalExchangeException(
            failure = SignalExchangeFailure.HTTP,
            serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_IDENTITY_MISMATCH_CODE,
            cause = api,
        )

        assertEquals(
            SignalDeviceIdRecoveryPolicy.DEVICE_IDENTITY_MISMATCH_CODE,
            SignalDeviceIdRecoveryPolicy.serverCode(wrapped),
        )
        assertEquals(null, SignalDeviceIdRecoveryPolicy.serverCode(null))
        assertEquals(null, SignalDeviceIdRecoveryPolicy.serverCode(RuntimeException("boom")))
    }

    @Test
    fun retryBudgetBoundsRejectOutOfRangeAttemptsAndExhaustedCounters() {
        val conflict = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            ).toExchangeException()

        assertFalse(SignalDeviceIdRecoveryPolicy.shouldRetry(conflict, attempt = -1, maxAttempts = 4))
        assertFalse(SignalDeviceIdRecoveryPolicy.shouldRetry(conflict, attempt = 0, maxAttempts = 0))
        assertFalse(SignalDeviceIdRecoveryPolicy.shouldRetry(conflict, attempt = 0, maxAttempts = 1))

        val transient = ApiException(ApiFailureKind.TIMEOUT).toExchangeException()
        assertFalse(SignalDeviceIdRecoveryPolicy.shouldRetry(transient, attempt = 0, maxAttempts = 4))
    }

    @Test
    fun availableCandidateRejectsAttemptedIdsAndEnforcesRangeBounds() {
        assertEquals(
            null,
            SignalDeviceIdRecoveryPolicy.availableCandidate(
                candidate = 9,
                previousDeviceId = 7,
                occupiedDeviceIds = emptySet(),
                attemptedDeviceIds = setOf(9),
            ),
        )
        assertEquals(
            null,
            SignalDeviceIdRecoveryPolicy.availableCandidate(
                candidate = 1,
                previousDeviceId = 7,
                occupiedDeviceIds = emptySet(),
            ),
        )
        assertEquals(
            null,
            SignalDeviceIdRecoveryPolicy.availableCandidate(
                candidate = 256,
                previousDeviceId = 7,
                occupiedDeviceIds = emptySet(),
            ),
        )
        assertEquals(
            255,
            SignalDeviceIdRecoveryPolicy.availableCandidate(
                candidate = 255,
                previousDeviceId = 7,
                occupiedDeviceIds = emptySet(),
            ),
        )
    }

    @Test
    fun identityMismatchReallocationStopsWhenAttemptBudgetIsExhausted() {
        val mapped = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_IDENTITY_MISMATCH_CODE,
            ).toExchangeException()

        assertFalse(
            SignalDeviceIdRecoveryPolicy.shouldReallocateForIdentityMismatch(
                mapped, true, attempt = 3, maxAttempts = 4,
            )
        )
        assertFalse(
            SignalDeviceIdRecoveryPolicy.shouldReallocateForIdentityMismatch(
                mapped, false, attempt = -1, maxAttempts = 4,
            )
        )
        assertFalse(
            SignalDeviceIdRecoveryPolicy.shouldReallocateForIdentityMismatch(
                mapped, true, attempt = 0, maxAttempts = 1,
            )
        )
    }

    @Test
    fun unknownDeviceStatusIsNeitherConfirmedNorPending() {
        assertFalse(SignalDeviceIdRecoveryPolicy.isConfirmedDeviceStatus("unknown"))
        assertFalse(SignalDeviceIdRecoveryPolicy.isPendingDeviceStatus("unknown"))
        assertFalse(SignalDeviceIdRecoveryPolicy.isConfirmedDeviceStatus(""))
        assertFalse(SignalDeviceIdRecoveryPolicy.isPendingDeviceStatus(""))
    }

    @Test
    fun shouldRetryMigrationCandidateAcceptsIdentityMismatchToo() {
        val mismatch = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_IDENTITY_MISMATCH_CODE,
            ).toExchangeException()

        assertTrue(SignalDeviceIdRecoveryPolicy.shouldRetryMigrationCandidate(mismatch, 0, 4))
        assertFalse(SignalDeviceIdRecoveryPolicy.shouldRetryMigrationCandidate(mismatch, 3, 4))
        // Identity mismatch is a different code from ordinary conflict: plain retry stays off.
        assertFalse(SignalDeviceIdRecoveryPolicy.shouldRetry(mismatch, 0, 4))
    }

    @Test
    fun availableCandidateHonorsCustomRangeBounds() {
        assertEquals(
            1,
            SignalDeviceIdRecoveryPolicy.availableCandidate(
                candidate = 1,
                previousDeviceId = 7,
                occupiedDeviceIds = emptySet(),
                minDeviceId = 1,
            ),
        )
        assertEquals(
            300,
            SignalDeviceIdRecoveryPolicy.availableCandidate(
                candidate = 300,
                previousDeviceId = 7,
                occupiedDeviceIds = emptySet(),
                maxDeviceId = 300,
            ),
        )
        assertEquals(
            null,
            SignalDeviceIdRecoveryPolicy.availableCandidate(
                candidate = 0,
                previousDeviceId = 7,
                occupiedDeviceIds = emptySet(),
                minDeviceId = 1,
            ),
        )
        assertEquals(
            null,
            SignalDeviceIdRecoveryPolicy.availableCandidate(
                candidate = 301,
                previousDeviceId = 7,
                occupiedDeviceIds = emptySet(),
                maxDeviceId = 300,
            ),
        )
    }

    @Test
    fun sessionConflictNeverRandomlyReallocatesDeviceId() {
        val conflict = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_SESSION_CONFLICT_CODE,
            ).toExchangeException()

        // P0-01：旧 DEVICE_SESSION_CONFLICT 没有释放旧绑定，随机换槽只会永远再冲突。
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
        assertFalse(
            SignalDeviceIdRecoveryPolicy.shouldReallocateSlot(
                conflict,
                identityRestoredFromStore = true,
                attempt = 0,
                maxAttempts = 4,
            )
        )
        // 尝试次数用尽后不再换槽（由 IdentityRecoveryFailedException 收口）。
        assertFalse(
            SignalDeviceIdRecoveryPolicy.shouldReallocateSlot(
                conflict,
                identityRestoredFromStore = false,
                attempt = 3,
                maxAttempts = 4,
            )
        )
    }

    @Test
    fun sessionSlotMismatchExposesTheBoundSlotButNeverReallocates() {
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
        assertFalse(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(true, mismatch))
        assertFalse(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(false, mismatch))
        assertFalse(SignalDeviceIdRecoveryPolicy.invalidatesLocalCrypto(mismatch))
    }

    @Test
    fun boundSlotRetryRejectsExhaustedMalformedWrongOrAlreadyTriedSlots() {
        val mismatch = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_SESSION_SLOT_MISMATCH_CODE,
                boundDeviceId = 7,
            ).toExchangeException()
        val missingId = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_SESSION_SLOT_MISMATCH_CODE,
            ).toExchangeException()
        val outOfRange = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_SESSION_SLOT_MISMATCH_CODE,
                boundDeviceId = 0,
            ).toExchangeException()

        assertEquals(
            null,
            SignalDeviceIdRecoveryPolicy.boundDeviceIdForSlotRetry(
                mismatch, 9, setOf(9), attempt = 1, maxAttempts = 2,
            ),
        )
        assertEquals(
            null,
            SignalDeviceIdRecoveryPolicy.boundDeviceIdForSlotRetry(
                missingId, 9, setOf(9), attempt = 0, maxAttempts = 2,
            ),
        )
        assertEquals(
            null,
            SignalDeviceIdRecoveryPolicy.boundDeviceIdForSlotRetry(
                outOfRange, 9, setOf(9), attempt = 0, maxAttempts = 2,
            ),
        )
        assertEquals(
            null,
            SignalDeviceIdRecoveryPolicy.boundDeviceIdForSlotRetry(
                mismatch, 7, setOf(7), attempt = 0, maxAttempts = 2,
            ),
        )
        assertEquals(
            null,
            SignalDeviceIdRecoveryPolicy.boundDeviceIdForSlotRetry(
                mismatch, 9, setOf(9, 7), attempt = 0, maxAttempts = 2,
            ),
        )
    }

    @Test
    fun revokedSessionRequiresReauthenticationAndKeepsLocalCrypto() {
        val revoked = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 401,
                serverCode = SignalDeviceIdRecoveryPolicy.SESSION_REVOKED_CODE,
            ).toExchangeException()

        assertTrue(SignalDeviceIdRecoveryPolicy.requiresReauthentication(revoked))
        assertFalse(SignalDeviceIdRecoveryPolicy.invalidatesLocalCrypto(revoked))
        assertFalse(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(false, revoked))
    }

    @Test
    fun deviceRecoveryBudgetStaysBelowServerRevocationThreshold() {
        assertTrue(
            "客户端单轮上传预算必须小于服务端 3 次身份不一致吊销阈值",
            SignalProtocolConstants.MAX_DEVICE_ID_ALLOCATION_ATTEMPTS < 3,
        )
    }

    @Test
    fun serverCodePrefersOutermostWrapperCode() {
        val inner = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_IDENTITY_MISMATCH_CODE,
            ).toExchangeException()
        val outer = SignalExchangeException(
            failure = SignalExchangeFailure.HTTP,
            serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            cause = inner,
        )

        assertEquals(
            SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            SignalDeviceIdRecoveryPolicy.serverCode(outer),
        )
        // The outermost wrapper's code decides: an outer conflict is retried even over a mismatch.
        assertTrue(SignalDeviceIdRecoveryPolicy.shouldRetry(outer, 0, 4))
    }

    @Test
    fun confirmedStatusTrimsAndIgnoresCaseButPendingIsDistinct() {
        assertTrue(SignalDeviceIdRecoveryPolicy.isConfirmedDeviceStatus(" Confirmed "))
        assertFalse(SignalDeviceIdRecoveryPolicy.isPendingDeviceStatus("confirmed"))
        assertFalse(SignalDeviceIdRecoveryPolicy.isConfirmedDeviceStatus("pending"))
    }

    @Test
    fun shouldReallocateForIdentityMismatchRequiresTheMismatchCode() {
        val conflict = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            ).toExchangeException()
        val sessionConflict = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_SESSION_CONFLICT_CODE,
            ).toExchangeException()

        assertFalse(
            SignalDeviceIdRecoveryPolicy.shouldReallocateForIdentityMismatch(
                conflict, identityRestoredFromStore = false, attempt = 0, maxAttempts = 4,
            )
        )
        assertFalse(
            SignalDeviceIdRecoveryPolicy.shouldReallocateForIdentityMismatch(
                sessionConflict, identityRestoredFromStore = false, attempt = 0, maxAttempts = 4,
            )
        )
        assertFalse(
            SignalDeviceIdRecoveryPolicy.shouldReallocateForIdentityMismatch(
                null, identityRestoredFromStore = false, attempt = 0, maxAttempts = 4,
            )
        )
    }

    @Test
    fun shouldRetryRejectsNullAndCodelessErrors() {
        assertFalse(SignalDeviceIdRecoveryPolicy.shouldRetry(null, attempt = 0, maxAttempts = 4))
        assertFalse(
            SignalDeviceIdRecoveryPolicy.shouldRetry(
                RuntimeException("boom"), attempt = 0, maxAttempts = 4,
            )
        )
    }

    @Test
    fun serverCodeSeesThroughPlainRuntimeWrappers() {
        val mapped = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            ).toExchangeException()
        val wrapped = RuntimeException("mid", mapped)

        assertEquals(
            SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            SignalDeviceIdRecoveryPolicy.serverCode(wrapped),
        )
        assertEquals(null, SignalDeviceIdRecoveryPolicy.serverCode(RuntimeException("plain")))
    }

    @Test
    fun shouldRetryMigrationCandidateEnforcesTheAttemptBudget() {
        val collision = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            ).toExchangeException()

        assertFalse(SignalDeviceIdRecoveryPolicy.shouldRetryMigrationCandidate(collision, -1, 4))
        assertFalse(SignalDeviceIdRecoveryPolicy.shouldRetryMigrationCandidate(collision, 0, 1))
        assertFalse(SignalDeviceIdRecoveryPolicy.shouldRetryMigrationCandidate(collision, 0, 0))
        assertTrue(SignalDeviceIdRecoveryPolicy.shouldRetryMigrationCandidate(collision, 2, 4))
    }

    @Test
    fun mayReallocateDeviceIdRejectsUnknownAndNullErrors() {
        assertFalse(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(true, null))
        assertFalse(SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(false, null))
        assertFalse(
            SignalDeviceIdRecoveryPolicy.mayReallocateDeviceId(
                false, RuntimeException("boom"),
            )
        )
    }

    @Test
    fun availableCandidateAcceptsDefaultLowerBoundary() {
        assertEquals(
            2,
            SignalDeviceIdRecoveryPolicy.availableCandidate(
                candidate = 2,
                previousDeviceId = 7,
                occupiedDeviceIds = emptySet(),
            ),
        )
    }

    @Test
    fun availableCandidateRejectsNegativeCandidate() {
        assertEquals(
            null,
            SignalDeviceIdRecoveryPolicy.availableCandidate(
                candidate = -5,
                previousDeviceId = 7,
                occupiedDeviceIds = emptySet(),
            ),
        )
    }

    @Test
    fun shouldRetryAcceptsTheLastBudgetedAttempt() {
        val conflict = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            ).toExchangeException()

        assertTrue(SignalDeviceIdRecoveryPolicy.shouldRetry(conflict, attempt = 2, maxAttempts = 4))
        assertFalse(SignalDeviceIdRecoveryPolicy.shouldRetry(conflict, attempt = 3, maxAttempts = 4))
    }

    @Test
    fun serverCodeIgnoresApiExceptionBuriedBeyondFourLevels() {
        val mapped = ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 409,
                serverCode = SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            ).toExchangeException()
        // serverCode 只往下看四层：三层包装还能命中，四层就够不着了
        val threeDeep = RuntimeException("a", RuntimeException("b", RuntimeException("c", mapped)))
        val fourDeep = RuntimeException("a", threeDeep)
        assertEquals(
            SignalDeviceIdRecoveryPolicy.DEVICE_ID_CONFLICT_CODE,
            SignalDeviceIdRecoveryPolicy.serverCode(threeDeep),
        )
        assertEquals(null, SignalDeviceIdRecoveryPolicy.serverCode(fourDeep))
    }

    @Test
    fun isPendingDeviceStatusTrimsAndIgnoresCase() {
        assertTrue(SignalDeviceIdRecoveryPolicy.isPendingDeviceStatus(" pEnDiNg "))
        assertTrue(SignalDeviceIdRecoveryPolicy.isPendingDeviceStatus("PENDING"))
    }
}
