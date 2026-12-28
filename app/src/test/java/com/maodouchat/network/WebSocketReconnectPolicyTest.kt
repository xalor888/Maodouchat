package com.maodouchat.network

import java.io.IOException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.assertEquals
import org.junit.Test

class WebSocketReconnectPolicyTest {

    @Test
    fun onClosingClassifies1008ReasonsAndRespectsReconnectFlag() {
        assertEquals(
            WebSocketRecoveryAction.RefreshToken,
            WebSocketRecoveryPolicy.onClosing(1008, "会话已过期", shouldReconnect = true),
        )
        assertEquals(
            WebSocketRecoveryAction.Ignore,
            WebSocketRecoveryPolicy.onClosing(1008, "会话已过期", shouldReconnect = false),
        )
        assertEquals(
            WebSocketRecoveryAction.StopAsAuthDead,
            WebSocketRecoveryPolicy.onClosing(1008, "账号已退出", shouldReconnect = true),
        )
        assertEquals(
            WebSocketRecoveryAction.StopAsAuthDead,
            WebSocketRecoveryPolicy.onClosing(1008, "账号已退出", shouldReconnect = false),
        )
        assertEquals(
            WebSocketRecoveryAction.RefreshToken,
            WebSocketRecoveryPolicy.onClosing(1008, "", shouldReconnect = true),
        )
        assertEquals(
            WebSocketRecoveryAction.ScheduleReconnectWithDelay(8_000L),
            WebSocketRecoveryPolicy.onClosing(1008, "连接数超限", shouldReconnect = true),
        )
        assertEquals(
            WebSocketRecoveryAction.ScheduleReconnect,
            WebSocketRecoveryPolicy.onClosing(1000, "bye", shouldReconnect = true),
        )
        assertEquals(
            WebSocketRecoveryAction.Ignore,
            WebSocketRecoveryPolicy.onClosing(1000, "bye", shouldReconnect = false),
        )
    }

    @Test
    fun onFailureHandlesAuthRateLimitSslAndTransientErrors() {
        val ioError = IOException("reset")
        assertEquals(
            WebSocketRecoveryAction.RefreshToken,
            WebSocketRecoveryPolicy.onFailure(ioError, 401, null, shouldReconnect = true),
        )
        assertEquals(
            WebSocketRecoveryAction.RefreshToken,
            WebSocketRecoveryPolicy.onFailure(ioError, 403, null, shouldReconnect = true),
        )
        assertEquals(
            WebSocketRecoveryAction.Ignore,
            WebSocketRecoveryPolicy.onFailure(ioError, 401, null, shouldReconnect = false),
        )
        assertEquals(
            WebSocketRecoveryAction.ScheduleReconnectWithDelay(15_000L),
            WebSocketRecoveryPolicy.onFailure(ioError, 429, "15", shouldReconnect = true),
        )
        assertEquals(
            WebSocketRecoveryAction.ScheduleReconnectWithDelay(30_000L),
            WebSocketRecoveryPolicy.onFailure(ioError, 429, "bad", shouldReconnect = true),
        )
        assertEquals(
            WebSocketRecoveryAction.ScheduleReconnectWithDelay(60_000L),
            WebSocketRecoveryPolicy.onFailure(ioError, 429, "999", shouldReconnect = true),
        )
        assertEquals(
            WebSocketRecoveryAction.ScheduleReconnectWithDelay(1_000L),
            WebSocketRecoveryPolicy.onFailure(ioError, 429, "-5", shouldReconnect = true),
        )
        assertEquals(
            WebSocketRecoveryAction.StopAsNonRecoverable,
            WebSocketRecoveryPolicy.onFailure(SSLHandshakeException("bad cert"), null, null, shouldReconnect = true),
        )
        assertEquals(
            WebSocketRecoveryAction.ScheduleReconnect,
            WebSocketRecoveryPolicy.onFailure(ioError, 503, null, shouldReconnect = true),
        )
    }

    @Test
    fun backoffGrowsExponentiallyCapsAndSwitchesToSlowKeepalive() {
        val backoff = WebSocketBackoffState(jitterSource = { 0.5 })

        val fastDelays = (1..20).map { backoff.nextExponentialDelayMs() }
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L), fastDelays.take(6))
        assertEquals(30_000L, fastDelays.last())
        assertEquals(60_000L, backoff.nextExponentialDelayMs())

        backoff.resetDelayOnly()
        assertEquals(60_000L, backoff.nextExponentialDelayMs())

        backoff.resetAttemptsOnly()
        assertEquals(1_000L, backoff.nextExponentialDelayMs())

        backoff.resetAll()
        assertEquals(1_000L, backoff.nextExponentialDelayMs())
        assertEquals(20_000L, backoff.nextFixedDelayMs(20_000L))
        assertEquals(30_000L, backoff.nextFixedDelayMs(60_000L))
    }

    @Test
    fun backoffAppliesPlusMinusTwentyPercentJitter() {
        val lowBackoff = WebSocketBackoffState(jitterSource = { 0.0 })
        val highBackoff = WebSocketBackoffState(jitterSource = { 1.0 })

        assertEquals(800L, lowBackoff.nextExponentialDelayMs())
        assertEquals(1_200L, highBackoff.nextExponentialDelayMs())
    }
}
