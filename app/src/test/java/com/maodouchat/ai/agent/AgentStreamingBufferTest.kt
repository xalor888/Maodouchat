package com.maodouchat.ai.agent

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentStreamingBufferTest {

    private class FakeClockAndPump {
        var nowMs: Long = 0L
            private set

        private data class ScheduledTask(val runAtMs: Long, val action: () -> Unit, var cancelled: Boolean = false)
        private val tasks = mutableListOf<ScheduledTask>()

        val scheduler = StreamingFlushScheduler { delayMs, action ->
            val task = ScheduledTask(runAtMs = nowMs + delayMs, action = action)
            tasks += task
            return@StreamingFlushScheduler { task.cancelled = true }
        }

        fun advanceBy(ms: Long) {
            nowMs += ms
            while (true) {
                val due = tasks
                    .filter { !it.cancelled && it.runAtMs <= nowMs }
                    .minByOrNull { it.runAtMs } ?: break
                tasks.remove(due)
                due.action()
            }
        }

        fun pendingCount(): Int = tasks.count { !it.cancelled }
    }

    @Test
    fun throttles200DeltasAndPreservesCompleteConcatenatedText() {
        val pump = FakeClockAndPump()
        val streamingText = mutableStateOf("")
        val hasStreaming = mutableStateOf(false)
        var textWrites = 0
        var hasStreamingWrites = 0

        val observer = Snapshot.registerApplyObserver { changed, _ ->
            if (streamingText in changed) textWrites++
            if (hasStreaming in changed) hasStreamingWrites++
        }
        try {
            val buffer = AgentStreamingBuffer(
                streamingText = streamingText,
                hasStreaming = hasStreaming,
                nowMs = { pump.nowMs },
                scheduler = pump.scheduler,
            )

            val expected = StringBuilder()
            repeat(200) { i ->
                val delta = "t${i % 10}"
                expected.append(delta)
                Snapshot.withMutableSnapshot {
                    buffer.append(delta)
                }
                pump.advanceBy(2L)
            }
            pump.advanceBy(40L)

            assertEquals(expected.toString(), streamingText.value)
            assertEquals(400, streamingText.value.length)
            assertTrue(hasStreaming.value)
            // 400ms / 32ms = 12.5 -> 至多 14 次发布（远小于 200 次）
            assertTrue("发布次数应受帧间隔上限约束，实际=$textWrites", textWrites <= 14)
            assertEquals("hasStreaming 只应在 blank→non-blank 时写一次", 1, hasStreamingWrites)
        } finally {
            observer.dispose()
        }
    }

    @Test
    fun burst200DeltasCoalescesIntoSingleTrailingPublish() {
        val pump = FakeClockAndPump()
        val streamingText = mutableStateOf("")
        val hasStreaming = mutableStateOf(false)
        var textWrites = 0

        val observer = Snapshot.registerApplyObserver { changed, _ ->
            if (streamingText in changed) textWrites++
        }
        try {
            val buffer = AgentStreamingBuffer(
                streamingText = streamingText,
                hasStreaming = hasStreaming,
                nowMs = { pump.nowMs },
                scheduler = pump.scheduler,
            )

            val expected = StringBuilder()
            repeat(200) { i ->
                val delta = "a${i % 10}"
                expected.append(delta)
                Snapshot.withMutableSnapshot {
                    buffer.append(delta)
                }
            }
            // 同一时刻突发 200 条增量：只首条立即发布，其余全部合并进 1 个待执行帧任务
            assertEquals(1, textWrites)
            assertEquals(1, pump.pendingCount())

            Snapshot.withMutableSnapshot {
                pump.advanceBy(32L)
            }

            assertEquals(2, textWrites)
            assertEquals(expected.toString(), streamingText.value)
        } finally {
            observer.dispose()
        }
    }

    @Test
    fun clearCancelsPendingTrailingFlushAndResetsHasStreaming() {
        val pump = FakeClockAndPump()
        val streamingText = mutableStateOf("")
        val hasStreaming = mutableStateOf(false)
        val buffer = AgentStreamingBuffer(
            streamingText = streamingText,
            hasStreaming = hasStreaming,
            minPublishIntervalMs = 32L,
            nowMs = { pump.nowMs },
            scheduler = pump.scheduler,
        )

        buffer.append("首")
        buffer.append("尾")
        assertEquals(1, pump.pendingCount())

        buffer.clear()
        assertEquals("", streamingText.value)
        assertFalse(hasStreaming.value)
        assertEquals("", buffer.currentText())
        assertEquals(0, pump.pendingCount())

        // 推进时钟：被取消的延迟刷新不能把旧文本回写回来
        pump.advanceBy(100L)
        assertEquals("", streamingText.value)
        assertFalse(hasStreaming.value)
    }

    @Test
    fun leadingWhitespaceKeepsHasStreamingFalseUntilNonBlankArrives() {
        val pump = FakeClockAndPump()
        val streamingText = mutableStateOf("")
        val hasStreaming = mutableStateOf(false)
        val buffer = AgentStreamingBuffer(
            streamingText = streamingText,
            hasStreaming = hasStreaming,
            minPublishIntervalMs = 32L,
            nowMs = { pump.nowMs },
            scheduler = pump.scheduler,
        )

        buffer.append("   ")
        assertFalse(hasStreaming.value)

        pump.advanceBy(32L)
        buffer.append("ok")
        assertTrue(hasStreaming.value)
        assertEquals("   ok", streamingText.value)
    }

    @Test
    fun cancelTurnAndSwitchSessionClearServiceStreamingStateImmediately() {
        MaodouAgentService.sessions.clear()
        MaodouAgentService.messages.clear()
        MaodouAgentService.onTextDelta("进行中的回复")
        assertTrue(MaodouAgentService.hasStreaming.value)
        assertEquals("进行中的回复", MaodouAgentService.streamingText.value)

        MaodouAgentService.cancelTurn()
        assertFalse(MaodouAgentService.hasStreaming.value)
        assertEquals("", MaodouAgentService.streamingText.value)

        MaodouAgentService.onTextDelta("另一段回复")
        assertTrue(MaodouAgentService.hasStreaming.value)
        MaodouAgentService.switchSession(ApplicationProvider.getApplicationContext(), "s-other")
        assertFalse(MaodouAgentService.hasStreaming.value)
        assertEquals("", MaodouAgentService.streamingText.value)
    }
}
