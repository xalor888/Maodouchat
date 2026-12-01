package com.maodouchat.messaging.v2

import com.maodouchat.core.crypto.SignalStorePersistenceException
import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.domain.messaging.LocalCryptoNotReadyException
import com.maodouchat.domain.messaging.OutboxGiveUpPolicy
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OutboxFailureClassificationTest {

    private fun http(status: Int, code: String? = null) = ApiException(
        kind = ApiFailureKind.HTTP,
        statusCode = status,
        serverCode = code,
    )

    @Test
    fun `disconnect and timeout failures are transient`() {
        listOf(
            IOException("network is unreachable"),
            UnknownHostException("no dns"),
            SocketTimeoutException("read timed out"),
            ApiException(ApiFailureKind.NETWORK),
            ApiException(ApiFailureKind.TIMEOUT),
        ).forEach { error ->
            assertEquals(
                OutboxFailureClassification.Kind.TRANSIENT,
                OutboxFailureClassification.classify(error),
                "${error::class.simpleName} 是瞬态的，消息必须留在 outbox",
            )
        }
    }

    @Test
    fun `server side and rate limit errors stay transient`() {
        listOf(http(500), http(502), http(503), http(408), http(429)).forEach { error ->
            assertEquals(
                OutboxFailureClassification.Kind.TRANSIENT,
                OutboxFailureClassification.classify(error),
            )
        }
    }

    @Test
    fun `local crypto state that is not ready is transient`() {
        assertEquals(
            OutboxFailureClassification.Kind.TRANSIENT,
            OutboxFailureClassification.classify(LocalCryptoNotReadyException()),
        )
        assertEquals(
            OutboxFailureClassification.Kind.TRANSIENT,
            OutboxFailureClassification.classify(IllegalStateException("signal_not_initialized")),
        )
        assertEquals(
            OutboxFailureClassification.Kind.TRANSIENT,
            OutboxFailureClassification.classify(
                SignalStorePersistenceException(IllegalStateException("store locked")),
            ),
        )
    }

    @Test
    fun `permanent client errors stay permanent`() {
        listOf(http(400), http(403), http(404), http(422)).forEach { error ->
            assertEquals(
                OutboxFailureClassification.Kind.PERMANENT,
                OutboxFailureClassification.classify(error),
            )
        }
    }

    @Test
    fun `coverage and revision gaps are recoverable gaps`() {
        assertEquals(
            OutboxFailureClassification.Kind.RECOVERABLE_GAP,
            OutboxFailureClassification.classify(http(400, "DEVICE_COVERAGE_MISMATCH")),
        )
        assertEquals(
            OutboxFailureClassification.Kind.RECOVERABLE_GAP,
            OutboxFailureClassification.classify(http(409, "GROUP_REVISION_MISMATCH")),
        )
    }

    @Test
    fun `unknown failures keep the old attempt ceiling`() {
        // 旧语义：无法证明可自愈的错误仍在 8 次后放弃，避免一条坏消息打 24 小时请求。
        assertEquals(
            OutboxFailureClassification.Kind.UNKNOWN,
            OutboxFailureClassification.classify(IllegalStateException("xml parse")),
        )
        assertTrue(
            OutboxGiveUpPolicy.shouldGiveUp(
                attempts = OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS,
                createdAt = 0L,
                now = 0L,
                transientFailure = false,
            ),
        )
    }
}
