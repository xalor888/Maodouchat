package com.maodouchat.crypto

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SenderKeyRetryDistributorTest {

    @Test
    fun `clears retry task on 404 conversation not found even with localized message`() {
        val error = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 404,
            serverMessage = "会话不存在",
            serverCode = "CONVERSATION_NOT_FOUND",
        )
        assertTrue(SenderKeyRetryDistributor.shouldClearRetryTask(error))
    }

    @Test
    fun `clears retry task on 403 not participant`() {
        val error = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 403,
            serverMessage = "无权访问该会话",
            serverCode = "NOT_PARTICIPANT",
        )
        assertTrue(SenderKeyRetryDistributor.shouldClearRetryTask(error))
    }

    @Test
    fun `keeps retry task on unrelated 403, 5xx, or message containing 404`() {
        val blocked = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 403,
            serverMessage = "存在屏蔽关系",
            serverCode = "CONVERSATION_BLOCKED",
        )
        val serverError = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 500,
            serverMessage = "内部错误",
            serverCode = "INTERNAL_ERROR",
        )
        val unrelatedPort = IllegalStateException("connect failed on port 4040")

        assertFalse(SenderKeyRetryDistributor.shouldClearRetryTask(blocked))
        assertFalse(SenderKeyRetryDistributor.shouldClearRetryTask(serverError))
        assertFalse(SenderKeyRetryDistributor.shouldClearRetryTask(unrelatedPort))
    }
}
