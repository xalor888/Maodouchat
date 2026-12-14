package com.maodouchat.domain.messaging

import com.maodouchat.core.crypto.SignalExchangeException
import com.maodouchat.core.crypto.SignalExchangeFailure
import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OutboxFailurePolicyTest {

    private fun apiError(serverCode: String?) = ApiException(
        kind = ApiFailureKind.HTTP,
        statusCode = 400,
        serverCode = serverCode,
    )

    private fun httpError(status: Int, serverCode: String? = null) = ApiException(
        kind = ApiFailureKind.HTTP,
        statusCode = status,
        serverCode = serverCode,
    )

    @Test
    fun `client errors that can never succeed are permanent`() {
        listOf(400, 403, 404, 422).forEach { status ->
            assertTrue(
                OutboxFailurePolicy.isPermanentFailure(httpError(status)),
                "HTTP $status 应当判为永久失败",
            )
        }
    }

    @Test
    fun `timeout and rate limit are transient`() {
        assertFalse(OutboxFailurePolicy.isPermanentFailure(httpError(408)))
        assertFalse(OutboxFailurePolicy.isPermanentFailure(httpError(429)))
    }

    @Test
    fun `authentication failures must wait for token refresh instead of becoming permanent`() {
        assertFalse(
            OutboxFailurePolicy.isPermanentFailure(httpError(401)),
            "401 只说明 access token 需要刷新或重登，不能把排队消息判死刑",
        )
    }

    @Test
    fun `recoverable conflict server codes are not permanent`() {
        listOf(
            "DEVICE_NOT_READY",
            "DEVICE_IDENTITY_MISMATCH",
            "ATTACHMENT_NOT_READY",
        ).forEach { code ->
            assertFalse(
                OutboxFailurePolicy.isPermanentFailure(httpError(409, code)),
                "HTTP 409 $code 会在设备/附件就绪后自愈，不得判永久失败",
            )
        }
    }

    @Test
    fun `other conflict codes remain permanent`() {
        assertTrue(
            OutboxFailurePolicy.isPermanentFailure(httpError(409, "MESSAGE_REJECTED")),
            "不是所有 409 都可恢复；未知冲突仍应按永久失败处理",
        )
    }

    @Test
    fun `server errors are transient`() {
        assertFalse(OutboxFailurePolicy.isPermanentFailure(httpError(500)))
        assertFalse(OutboxFailurePolicy.isPermanentFailure(httpError(503)))
    }

    @Test
    fun `recoverable coverage and revision mismatches are not permanent`() {
        assertFalse(OutboxFailurePolicy.isPermanentFailure(httpError(400, "DEVICE_COVERAGE_MISMATCH")))
        assertFalse(OutboxFailurePolicy.isPermanentFailure(httpError(400, "GROUP_REVISION_MISMATCH")))
    }

    @Test
    fun `non api failures are never permanent`() {
        assertFalse(OutboxFailurePolicy.isPermanentFailure(IllegalStateException("boom")))
        assertFalse(OutboxFailurePolicy.isPermanentFailure(java.io.IOException("socket closed")))
        assertFalse(OutboxFailurePolicy.isPermanentFailure(ApiException(ApiFailureKind.NETWORK)))
    }

    @Test
    fun `group control message with revision mismatch is discarded`() {
        assertTrue(
            OutboxFailurePolicy.shouldDiscardStaleGroupControl(
                apiError("GROUP_REVISION_MISMATCH"),
                "SENDER_KEY",
            ),
        )
        assertTrue(
            OutboxFailurePolicy.shouldDiscardStaleGroupControl(
                apiError("GROUP_REVISION_MISMATCH"),
                "KEY_REQUEST",
            ),
        )
    }

    @Test
    fun `non group control message with revision mismatch is not discarded`() {
        assertFalse(
            OutboxFailurePolicy.shouldDiscardStaleGroupControl(
                apiError("GROUP_REVISION_MISMATCH"),
                "TEXT",
            ),
        )
    }

    @Test
    fun `group control message with another server code is not discarded`() {
        assertFalse(
            OutboxFailurePolicy.shouldDiscardStaleGroupControl(
                apiError("DEVICE_COVERAGE_MISMATCH"),
                "SENDER_KEY",
            ),
        )
    }

    @Test
    fun `non api error is never discarded`() {
        assertFalse(
            OutboxFailurePolicy.shouldDiscardStaleGroupControl(
                IllegalStateException("GROUP_REVISION_MISMATCH"),
                "SENDER_KEY",
            ),
        )
    }

    @Test
    fun `coverage or revision mismatch needs fresh encryption`() {
        assertTrue(OutboxFailurePolicy.needsFreshEncryption(apiError("DEVICE_COVERAGE_MISMATCH")))
        assertTrue(OutboxFailurePolicy.needsFreshEncryption(apiError("GROUP_REVISION_MISMATCH")))
    }

    @Test
    fun `wrapped signal exchange errors still expose their server code`() {
        val wrapped = SignalExchangeException(
            failure = SignalExchangeFailure.HTTP,
            statusCode = 409,
            serverCode = "DEVICE_COVERAGE_MISMATCH",
        )

        assertTrue(
            OutboxFailurePolicy.needsFreshEncryption(wrapped),
            "SignalExchangeException 自带的稳定错误码也要参与覆盖缺口判定",
        )
        val nested = IllegalStateException("outer", wrapped)
        assertTrue(
            OutboxFailurePolicy.needsFreshEncryption(nested),
            "ApiException/SignalExchangeException 无论嵌套几层都必须解包",
        )
    }

    @Test
    fun `other server errors retry the send as is`() {
        assertFalse(OutboxFailurePolicy.needsFreshEncryption(apiError("RATE_LIMITED")))
        assertFalse(OutboxFailurePolicy.needsFreshEncryption(apiError(null)))
        assertFalse(OutboxFailurePolicy.needsFreshEncryption(IllegalStateException("boom")))
    }

    @Test
    fun `exact sender key coverage pending message is recognised`() {
        assertTrue(
            OutboxFailurePolicy.isSenderKeyCoveragePending(
                OutboxFailurePolicy.SENDER_KEY_COVERAGE_PENDING,
            ),
        )
    }

    @Test
    fun `other or missing messages are not sender key coverage pending`() {
        assertFalse(OutboxFailurePolicy.isSenderKeyCoveragePending("sender_key_coverage_pending "))
        assertFalse(OutboxFailurePolicy.isSenderKeyCoveragePending("boom"))
        assertFalse(OutboxFailurePolicy.isSenderKeyCoveragePending(null))
    }
}
