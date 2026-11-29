package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// ---------- oracle ----------

// effectiveChatId 的独立转录：active 为空（Kotlin isBlank 语义）才回落。
private fun effectiveChatIdOracle218a(active: String, fallback: String): String =
    if (active.isBlank()) fallback else active

// checkNudge 的独立转录：守卫优先级 密聊 > 开关 > 无会话 > 无会话态 > 放行。
private fun checkNudgeOracle218a(
    isSecretChat: Boolean?,
    activeChatId: String,
    ownerUserId: String,
    token: String,
    nudgeEnabled: Boolean,
): NudgeDecision {
    if (isSecretChat == true) return NudgeDecision.Reject(NudgeRejectReason.SECRET_CHAT)
    if (!nudgeEnabled) return NudgeDecision.Reject(NudgeRejectReason.DISABLED)
    val chatId = effectiveChatIdOracle218a(activeChatId, "")
    if (chatId.isBlank()) return NudgeDecision.Reject(NudgeRejectReason.NO_CHAT)
    if (token.isBlank() || ownerUserId.isBlank() || ownerUserId == ChatSendIntentFactory.PLACEHOLDER_OWNER) {
        return NudgeDecision.Reject(NudgeRejectReason.NO_SESSION)
    }
    return NudgeDecision.Allow(ownerUserId = ownerUserId, chatId = chatId)
}

private fun checkNudgeProd218a(
    isSecretChat: Boolean?,
    activeChatId: String,
    ownerUserId: String,
    token: String,
    nudgeEnabled: Boolean,
): NudgeDecision = ChatSendIntentFactory.checkNudge(
    state = ChatDetailUiState(isSecretChat = isSecretChat),
    activeChatId = activeChatId,
    ownerUserId = ownerUserId,
    token = token,
    nudgeEnabled = nudgeEnabled,
)

// build 的独立转录：SENDING 起，meta 为空时补默认空 meta。
private fun buildOracle218a(
    chatId: String,
    senderId: String,
    messageId: String,
    timestamp: Long,
    content: String,
    type: MessageType,
    meta: MessageMeta?,
): Message = Message(
    id = messageId,
    chatId = chatId,
    senderId = senderId,
    content = content,
    type = type,
    timestamp = timestamp,
    status = MessageStatus.SENDING,
    meta = meta ?: MessageMeta(),
)

// ---------- generators ----------

private val SEND_ID_FRAGMENTS218 = listOf(
    "", " ", "  ", "\t", "\n", "\u00A0", "\u0085", "me", "u1", "chat-1",
    "tok-9", "  chat-1 ", "x", "owner-7", "c_42",
)

private fun randomSendId218a(r: Random): String {
    val parts = r.nextInt(1, 3)
    return buildString {
        repeat(parts) { append(SEND_ID_FRAGMENTS218[r.nextInt(SEND_ID_FRAGMENTS218.size)]) }
    }
}

private fun randomSecret218a(r: Random): Boolean? = when (r.nextInt(3)) {
    0 -> null
    1 -> true
    else -> false
}

private val SEND_CONTENT_FRAGMENTS218 = listOf(
    "", "hello", "你好", "  spaced  ", "line\nbreak", "<meta>literal</meta>",
    "emoji \uD83D\uDE00", "a".repeat(50), "tab\there", "x",
)

private fun randomBuildCase218a(r: Random): Message {
    val meta = if (r.nextBoolean()) null else MessageMeta(
        mentions = listOf("u1", "u2").take(r.nextInt(0, 3)),
        replyToId = if (r.nextBoolean()) "m_9" else null,
    )
    return buildOracle218a(
        chatId = randomSendId218a(r),
        senderId = randomSendId218a(r),
        messageId = "m_${r.nextInt(1_000_000)}",
        timestamp = r.nextLong(-1L, Long.MAX_VALUE),
        content = SEND_CONTENT_FRAGMENTS218[r.nextInt(SEND_CONTENT_FRAGMENTS218.size)],
        type = MessageType.entries[r.nextInt(MessageType.entries.size)],
        meta = meta,
    )
}

// ---------- tests ----------

class ChatSendIntentFactoryFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(218101)
        repeat(300) {
            val secret = randomSecret218a(r)
            val active = randomSendId218a(r)
            val owner = randomSendId218a(r)
            val token = randomSendId218a(r)
            val enabled = r.nextBoolean()
            assertEquals(
                checkNudgeOracle218a(secret, active, owner, token, enabled),
                checkNudgeProd218a(secret, active, owner, token, enabled),
            )
            val fallback = randomSendId218a(r)
            assertEquals(effectiveChatIdOracle218a(active, fallback), ChatSendIntentFactory.effectiveChatId(active, fallback))
            val expected = randomBuildCase218a(r)
            assertEquals(
                expected,
                ChatSendIntentFactory.build(
                    chatId = expected.chatId,
                    senderId = expected.senderId,
                    messageId = expected.id,
                    timestamp = expected.timestamp,
                    content = expected.content,
                    type = expected.type,
                    meta = if (expected.meta == MessageMeta()) null else expected.meta,
                ),
            )
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(218102)
        // 守卫五维全组合里随机抽 200 组：密聊态 × 开关 × 会话 × owner × token。
        val secrets = listOf<Boolean?>(null, true, false)
        val actives = listOf("", " ", "\u00A0", "\u0085", "c1")
        val owners = listOf("", "me", "u1")
        val tokens = listOf("", " ", "t1")
        repeat(200) {
            val secret = secrets[r.nextInt(secrets.size)]
            val active = actives[r.nextInt(actives.size)]
            val owner = owners[r.nextInt(owners.size)]
            val token = tokens[r.nextInt(tokens.size)]
            val enabled = r.nextBoolean()
            assertEquals(
                checkNudgeOracle218a(secret, active, owner, token, enabled),
                checkNudgeProd218a(secret, active, owner, token, enabled),
            )
        }
        // 新 id 格式：m_ 前缀 + 36 位 UUID，百次调用互不相同。
        val ids = List(100) { ChatSendIntentFactory.newMessageId() }
        assertEquals(ids.size, ids.distinct().size)
        for (id in ids) {
            assertTrue(id.startsWith("m_"))
            assertEquals(38, id.length)
            assertEquals(id.removePrefix("m_"), java.util.UUID.fromString(id.removePrefix("m_")).toString())
        }
        assertEquals("me", ChatSendIntentFactory.PLACEHOLDER_OWNER)
    }

    @Test
    fun pinnedCases() {
        // 优先级：密聊压过开关关闭；开关关闭压过无会话；无会话压过无会话态。
        assertEquals(
            NudgeDecision.Reject(NudgeRejectReason.SECRET_CHAT),
            checkNudgeProd218a(true, "c1", "u1", "t1", false),
        )
        assertEquals(
            NudgeDecision.Reject(NudgeRejectReason.DISABLED),
            checkNudgeProd218a(false, "c1", "u1", "t1", false),
        )
        assertEquals(
            NudgeDecision.Reject(NudgeRejectReason.DISABLED),
            checkNudgeProd218a(null, "", "u1", "t1", false),
        )
        assertEquals(
            NudgeDecision.Reject(NudgeRejectReason.NO_CHAT),
            checkNudgeProd218a(false, "", "u1", "t1", true),
        )
        assertEquals(
            NudgeDecision.Reject(NudgeRejectReason.NO_CHAT),
            checkNudgeProd218a(false, "   ", "u1", "t1", true),
        )
        assertEquals(
            NudgeDecision.Reject(NudgeRejectReason.NO_SESSION),
            checkNudgeProd218a(false, "c1", "u1", "", true),
        )
        assertEquals(
            NudgeDecision.Reject(NudgeRejectReason.NO_SESSION),
            checkNudgeProd218a(false, "c1", "", "t1", true),
        )
        assertEquals(
            NudgeDecision.Reject(NudgeRejectReason.NO_SESSION),
            checkNudgeProd218a(false, "c1", "me", "t1", true),
        )
        assertEquals(
            NudgeDecision.Allow(ownerUserId = "u1", chatId = "c1"),
            checkNudgeProd218a(false, "c1", "u1", "t1", true),
        )
        assertEquals(
            NudgeDecision.Allow(ownerUserId = "u1", chatId = "c1"),
            checkNudgeProd218a(null, "c1", "u1", "t1", true),
        )
        // Kotlin 空白语义：\u00A0 算空白（无会话），\u0085 不算（放行）。
        assertEquals(
            NudgeDecision.Reject(NudgeRejectReason.NO_CHAT),
            checkNudgeProd218a(false, "\u00A0", "u1", "t1", true),
        )
        assertEquals(
            NudgeDecision.Allow(ownerUserId = "u1", chatId = "\u0085"),
            checkNudgeProd218a(false, "\u0085", "u1", "t1", true),
        )
        // effectiveChatId：只有空白才回落。
        assertEquals("c1", ChatSendIntentFactory.effectiveChatId("c1", "c2"))
        assertEquals("c2", ChatSendIntentFactory.effectiveChatId("", "c2"))
        assertEquals("c2", ChatSendIntentFactory.effectiveChatId(" \t ", "c2"))
        assertEquals("", ChatSendIntentFactory.effectiveChatId("", ""))
        assertEquals("\u0085", ChatSendIntentFactory.effectiveChatId("\u0085", "c2"))
        // build：无 meta 补默认空 meta，有 meta 原样保留，状态恒为 SENDING。
        val noMeta = ChatSendIntentFactory.build("c1", "u1", "m_1", 1000L, "hi", MessageType.TEXT, null)
        assertEquals(MessageMeta(), noMeta.meta)
        assertEquals(MessageStatus.SENDING, noMeta.status)
        val withMeta = MessageMeta(mentions = listOf("u2"), replyToId = "m_0")
        val built = ChatSendIntentFactory.build("c1", "u1", "m_1", 1000L, "hi", MessageType.TEXT, withMeta)
        assertEquals(withMeta, built.meta)
        assertEquals("hi", built.content)
        assertEquals(1000L, built.timestamp)
    }
}
