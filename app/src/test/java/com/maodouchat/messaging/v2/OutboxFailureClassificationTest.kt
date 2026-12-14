package com.maodouchat.messaging.v2

import com.maodouchat.core.crypto.SignalExchangeException
import com.maodouchat.core.crypto.SignalExchangeFailure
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
    fun `authentication failures stay transient until refresh or relogin`() {
        assertEquals(
            OutboxFailureClassification.Kind.TRANSIENT,
            OutboxFailureClassification.classify(http(401)),
            "401 必须保留 outbox 行，等 token 刷新或重新登录后重放",
        )
    }

    @Test
    fun `recoverable device and attachment conflicts stay transient`() {
        listOf("DEVICE_NOT_READY", "DEVICE_IDENTITY_MISMATCH", "ATTACHMENT_NOT_READY").forEach { code ->
            assertEquals(
                OutboxFailureClassification.Kind.TRANSIENT,
                OutboxFailureClassification.classify(http(409, code)),
                "409 $code 是可恢复冲突，第一次失败不能进入放弃终态",
            )
        }
    }

    @Test
    fun `unknown conflict codes remain permanent`() {
        assertEquals(
            OutboxFailureClassification.Kind.PERMANENT,
            OutboxFailureClassification.classify(http(409, "MESSAGE_REJECTED")),
        )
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
    fun `nested signal exchange failures keep the api server code`() {
        val coverageGap = SignalExchangeException(
            failure = SignalExchangeFailure.HTTP,
            statusCode = 400,
            serverCode = "DEVICE_COVERAGE_MISMATCH",
            cause = ApiException(ApiFailureKind.HTTP, statusCode = 400),
        )
        assertEquals(
            OutboxFailureClassification.Kind.RECOVERABLE_GAP,
            OutboxFailureClassification.classify(RuntimeException("preparing", coverageGap)),
        )

        val deviceNotReady = SignalExchangeException(
            failure = SignalExchangeFailure.HTTP,
            statusCode = 409,
            serverCode = "DEVICE_NOT_READY",
            cause = ApiException(ApiFailureKind.HTTP, statusCode = 409),
        )
        assertEquals(
            OutboxFailureClassification.Kind.TRANSIENT,
            OutboxFailureClassification.classify(RuntimeException("sending", deviceNotReady)),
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

    @Test
    fun `transient authentication failure still expires after twenty four hours`() {
        val kind = OutboxFailureClassification.classify(http(401))
        assertEquals(OutboxFailureClassification.Kind.TRANSIENT, kind)
        assertTrue(
            OutboxGiveUpPolicy.shouldGiveUp(
                attempts = 1,
                createdAt = 0L,
                now = OutboxGiveUpPolicy.MAX_AGE_MS,
                transientFailure = kind == OutboxFailureClassification.Kind.TRANSIENT,
            ),
            "24h 绝对年龄兜底不能被 401 的无限重试绕过",
        )
    }
}
