package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.domain.messaging.ForwardFailureReason
import com.maodouchat.domain.messaging.ForwardTargetResult
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 批量转发的用户结果：必须区分「全部成功 / 部分成功 / 全部失败 / 被禁止」。
 *
 * 旧的 `forwardResultWarningKind` 把「部分失败」压成 `REFRESH_FAILED_CACHED`
 * （聊天列表刷新失败），且在结果集为空时返回 `FORWARDED`（已转发）。
 */
class ForwardBatchOutcomeTest {

    private fun ok(id: String) = ForwardTargetResult(id, success = true)
    private fun failed(id: String, reason: ForwardFailureReason = ForwardFailureReason.PERMANENT) =
        ForwardTargetResult(id, success = false, reason = reason)

    @Test
    fun allSucceededIsForwarded() {
        assertEquals(
            ForwardBatchOutcome.Forwarded,
            forwardBatchOutcome(listOf(ok("a"), ok("b")), hasReliableAttachment = false),
        )
    }

    @Test
    fun partialSuccessReportsCountsInsteadOfChatListRefreshFailure() {
        assertEquals(
            ForwardBatchOutcome.Partial(successCount = 2, failedCount = 1),
            forwardBatchOutcome(
                listOf(ok("a"), ok("b"), failed("c")),
                hasReliableAttachment = false,
            ),
        )
    }

    @Test
    fun allFailedReportsForwardFailed() {
        assertEquals(
            ForwardBatchOutcome.Failed,
            forwardBatchOutcome(listOf(failed("a"), failed("b")), hasReliableAttachment = false),
        )
    }

    @Test
    fun emptyResultsAreFailureNotForwarded() {
        assertEquals(
            ForwardBatchOutcome.Failed,
            forwardBatchOutcome(emptyList(), hasReliableAttachment = false),
        )
    }

    @Test
    fun pinLockedOrForbiddenWinsOverPartialCounts() {
        assertEquals(
            ForwardBatchOutcome.SecretBlocked,
            forwardBatchOutcome(
                listOf(ok("a"), failed("b", ForwardFailureReason.PIN_LOCKED)),
                hasReliableAttachment = false,
            ),
        )
        assertEquals(
            ForwardBatchOutcome.SecretBlocked,
            forwardBatchOutcome(
                listOf(ok("a"), failed("b", ForwardFailureReason.FORBIDDEN)),
                hasReliableAttachment = false,
            ),
        )
    }

    @Test
    fun reliableAttachmentFailureKeepsAttachmentCopy() {
        assertEquals(
            ForwardBatchOutcome.AttachmentFailed,
            forwardBatchOutcome(
                listOf(ok("a"), failed("b")),
                hasReliableAttachment = true,
            ),
        )
    }
}
