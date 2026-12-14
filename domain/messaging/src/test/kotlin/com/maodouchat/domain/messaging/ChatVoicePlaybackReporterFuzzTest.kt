package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CopyOnWriteArrayList

// ChatVoicePlaybackReporter 的 fuzz：门禁矩阵、回放序列去重、
// 部分回执失败隔离，都对照手写 oracle；零生产改动。
class ChatVoicePlaybackReporterFuzzTest {

    private fun message(id: String, senderId: String) = Message(
        id = id,
        chatId = "c1",
        senderId = senderId,
        content = "voice",
        type = MessageType.VOICE,
    )

    private class Harness(
        var ownerId: String = "owner-1",
        var activeChatId: String = "c1",
        var chatId: String = "c1",
        var sessionActive: Boolean = true,
        var chat: Chat? = null,
        messages: List<Message> = emptyList(),
        var failIds: Set<String> = emptySet(),
    ) {
        val scopeJob = Job()
        val scope = CoroutineScope(UnconfinedTestDispatcher() + scopeJob)
        var state = ChatDetailUiState(chat = chat, messages = messages)
        // 回执在 Dispatchers.IO 上并发写入，普通 ArrayList 会丢元素。
        val enqueued = CopyOnWriteArrayList<Triple<String, String, Long?>>()
        val warnings = CopyOnWriteArrayList<Pair<String, Throwable?>>()

        fun reporter(playingIds: Flow<String> = flowOf()) =
            ChatVoicePlaybackReporter(
                scope = scope,
                currentUserId = { ownerId },
                currentState = { state },
                activeChatId = { activeChatId },
                chatId = { chatId },
                playingMessageIds = playingIds,
                sessionMayContinue = { sessionActive },
                privacyCapabilities = { ConversationPrivacyCapabilities(isSecretChat = false, isLocked = false) },
                enqueuePlayReceipt = { conversationId, messageId, groupRevision ->
                    if (messageId in failIds) throw RuntimeException("boom $messageId")
                    enqueued += Triple(conversationId, messageId, groupRevision)
                },
                logWarning = { message, error -> warnings += message to error },
            )

        suspend fun settle() {
            while (true) {
                val pending = scopeJob.children.toList()
                if (pending.isEmpty()) return
                pending.forEach { it.join() }
            }
        }
    }

    private fun gateOracle(
        ownerId: String,
        sessionActive: Boolean,
        messages: List<Message>,
        targetId: String,
        activeChatId: String,
        chatId: String,
        chat: Chat?,
    ): Triple<String, String, Long?>? {
        if (ownerId.isBlank() || ownerId == "me" || !sessionActive) return null
        val target = messages.firstOrNull { it.id == targetId } ?: return null
        if (target.senderId == ownerId) return null
        val effective = activeChatId.ifBlank { chatId }
        val revision = if (chat?.isGroup == true) chat.memberRevision else null
        return Triple(effective, targetId, revision)
    }

    @Test
    fun `random gate matrix matches oracle`() = runTest {
        val random = Random(239301)
        repeat(200) {
            val ownerId = listOf("", "me", "owner-1", "u9").random(random)
            val sessionActive = random.nextBoolean()
            val ids = listOf("m1", "m2", "m3")
            val messages = ids.map { message(it, if (random.nextBoolean()) "u2" else ownerId) }
            val targetId = (ids + "mx").random(random)
            val activeChatId = listOf("c1", "", "c7").random(random)
            val chatId = listOf("c1", "c9").random(random)
            val chat = when (random.nextInt(3)) {
                0 -> null
                1 -> Chat(id = "c1", isGroup = true, memberRevision = random.nextLong(0, 100))
                else -> Chat(id = "c1", isGroup = false, memberRevision = random.nextLong(0, 100))
            }
            val harness = Harness(
                ownerId = ownerId,
                activeChatId = activeChatId,
                chatId = chatId,
                sessionActive = sessionActive,
                chat = chat,
                messages = messages,
            )
            harness.reporter().markVoiceMessagePlayed(targetId)
            harness.settle()
            val expected = gateOracle(ownerId, sessionActive, messages, targetId, activeChatId, chatId, chat)
            assertEquals(listOfNotNull(expected), harness.enqueued)
            assertTrue(harness.warnings.isEmpty())
        }
    }

    @Test
    fun `random observe sequences dedup to first occurrence`() = runTest {
        val random = Random(239302)
        repeat(100) {
            val ids = listOf("m1", "m2", "m3")
            val messages = ids.map { message(it, "u2") }
            val sequence = List(random.nextInt(0, 9)) { (ids + "mx").random(random) }
            val harness = Harness(chat = Chat(id = "c1", isGroup = true, memberRevision = 7L), messages = messages)
            harness.reporter(playingIds = flowOf(*sequence.toTypedArray())).observeVoicePlayback()
            harness.settle()
            // 回执并发上报顺序不定，按 id 排序后再比；只保留首次出现的 id。
            val expected = sequence.distinct().mapNotNull { id ->
                gateOracle("owner-1", true, messages, id, "c1", "c1", harness.chat)
            }
            assertEquals(expected.sortedBy { it.second }, harness.enqueued.sortedBy { it.second })
            assertTrue(harness.warnings.isEmpty())
        }
    }

    @Test
    fun `enqueue failure for some messages does not block others`() = runTest {
        val random = Random(239303)
        repeat(100) {
            val ids = listOf("m1", "m2", "m3", "m4")
            val messages = ids.map { message(it, if (random.nextBoolean()) "u2" else "owner-1") }
            val failIds = ids.filter { random.nextBoolean() }.toSet()
            val harness = Harness(
                chat = Chat(id = "c1", isGroup = random.nextBoolean(), memberRevision = 5L),
                messages = messages,
                failIds = failIds,
            )
            for (id in ids.shuffled(random)) {
                harness.reporter().markVoiceMessagePlayed(id)
            }
            harness.settle()
            val passed = ids.mapNotNull { id ->
                gateOracle("owner-1", true, messages, id, "c1", "c1", harness.chat)
            }
            val expectedEnqueued = passed.filter { it.second !in failIds }
            val expectedFailed = passed.filter { it.second in failIds }
            assertEquals(expectedEnqueued.sortedBy { it.second }, harness.enqueued.sortedBy { it.second })
            assertEquals(expectedFailed.size, harness.warnings.size)
            assertTrue(harness.warnings.all { it.first.startsWith("v2 play receipt enqueue failed: ") })
        }
    }

    @Test
    fun `marking the same message twice enqueues twice`() = runTest {
        val random = Random(239304)
        repeat(100) {
            val id = listOf("m1", "m2").random(random)
            val sender = if (random.nextBoolean()) "u2" else "owner-1"
            val harness = Harness(messages = listOf(message(id, sender)))
            val reporter = harness.reporter()
            reporter.markVoiceMessagePlayed(id)
            reporter.markVoiceMessagePlayed(id)
            harness.settle()
            val expected = gateOracle("owner-1", true, harness.state.messages, id, "c1", "c1", null)
            // mark 本身不去重，只有 observe 的 playedEnqueued 集合才去重。
            assertEquals(listOfNotNull(expected, expected), harness.enqueued)
        }
    }
}
