package com.maodouchat.domain.messaging

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 用户点停止时，已经开始的副作用工具可能已经发出去了。
 * 旧实现让取消打断工具本身：发消息/删好友执行到一半被抛 CancellationException，
 * 副作用是否落地未知，界面却只显示“已取消”。
 */
class AgentSessionEngineCancelTest {

    private val provider = LocalAiProvider(
        id = "p",
        name = "t",
        baseUrl = "https://example.test/v1",
        apiKey = "k",
        model = "m"
    )

    @Test
    fun `tool that already started is allowed to finish after cancel`() = runBlocking {
        val started = CountDownLatch(1)
        val finished = CompletableDeferred<Unit>()
        var completed = false
        val events = mutableListOf<AgentTurnEvent>()
        var round = 0
        val engine = AgentSessionEngine(
            complete = { _, _, _, _ ->
                round++
                if (round == 1) {
                    LocalAiCompletion.Tools(listOf(AgentToolCall("c1", "list_chats", "{}")), "")
                } else {
                    LocalAiCompletion.Text("done")
                }
            },
            executeTool = { _, _ ->
                started.countDown()
                delay(200)
                completed = true
                "c1\tAlice\thi"
            }
        )

        val job = launch(Dispatchers.Default) {
            try {
                engine.runTurn(provider, emptyList(), "列出会话", null).collect { events += it }
            } finally {
                finished.complete(Unit)
            }
        }

        assertTrue(started.await(5, TimeUnit.SECONDS), "tool never started")
        job.cancel()
        withTimeout(5_000) { finished.await() }

        assertTrue(completed, "a started tool was interrupted half-way by cancel")
    }
}
