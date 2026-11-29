package com.maodouchat.server.messaging.v2

import com.maodouchat.server.model.MessageResponse
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 服务消息摘要的 oracle：长度前缀（4 字节大端）+ UTF-8 字节 feeding SHA-256，
// 每字节 %02x（实测 JDK 下负字节也是两位小写，不带符号扩展）。
private fun digestOracle245(values: List<String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    values.forEach { value ->
        val bytes = value.toByteArray(Charsets.UTF_8)
        digest.update(ByteBuffer.allocate(Int.SIZE_BYTES).putInt(bytes.size).array())
        digest.update(bytes)
    }
    return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
}

private fun msg245(
    id: String,
    chatId: String,
    senderId: String,
    type: String,
    timestamp: Long,
): MessageResponse = MessageResponse(
    id = id,
    chatId = chatId,
    senderId = senderId,
    content = "ignored-by-digest",
    type = type,
    timestamp = timestamp,
)

class ServiceMessageDigestFuzzTest {

    private val publisher = ServiceMessagePublisher()

    @Test
    fun `digestServiceMatchesPinnedVectors`() {
        assertEquals(
            "1f68403d7d9bcfd01c1ae616ae522c5a4f596a88f66260771c0826585cac40f4",
            publisher.digestService(msg245("", "", "", "", 0L), ""),
        )
        assertEquals(
            "6641991c2d5da3416b1114d3204c474c13919a037bd2da33f6a6e1bc00fdac8b",
            publisher.digestService(msg245("m1", "c1", "u1", "TEXT", 1_700_000_000_000L), "hello"),
        )
        assertEquals(
            "7d119a0b2eb8d8bb719cf26c780db82fb9f62d7824cabf5db76c3c09bf24272c",
            publisher.digestService(msg245("m-ü", "c-😀", "u-中", "IMAGE", -1L), "héllo wörld"),
        )
        assertEquals(
            "fe33a106cfe7f09dd01d5e2d5074b8a3b8b717c16ba6e6d7fa4310fd00449c59",
            publisher.digestService(msg245("m", "c", "u", "TEXT", Long.MAX_VALUE), "x"),
        )
        assertEquals(
            "5b4ca28d6eefa33effe31ae700d8230fcaa90ab982340637b84be68f277b82ea",
            publisher.digestService(msg245("m", "c", "u", "TEXT", Long.MIN_VALUE), "x"),
        )
    }

    @Test
    fun `digestServiceEventMatchesPinnedVectors`() {
        assertEquals(
            "ed637cc74c8d645ce3e653f665714cf18de3d7ccca2a66bb48aebe1c4f751e96",
            publisher.digestServiceEvent("", "", "", 0L, ""),
        )
        assertEquals(
            "0972dd3c46022bdd2e6bc7557f887ebb564e12250a6025838b8d186c4a983799",
            publisher.digestServiceEvent("e1", "c1", "u1", 1_700_000_000_000L, "hi"),
        )
    }

    @Test
    fun `randomDigestsMatchFramingOracle`() {
        val random = Random(24502)
        val alphabet = (('a'..'z') + ('A'..'Z') + ('0'..'9')).map { it.toString() } +
            listOf("-", "_", ".", " ", "ü", "中", "😀")
        fun word(max: Int = 12): String =
            (0 until random.nextInt(0, max + 1)).map { alphabet.random(random) }.joinToString("")
        fun ts(): Long = when (random.nextInt(5)) {
            0 -> 0L
            1 -> random.nextLong(-1_000_000L, 1_000_000L)
            2 -> Long.MAX_VALUE
            3 -> Long.MIN_VALUE
            else -> random.nextLong()
        }
        repeat(200) {
            val msg = msg245(word(), word(), word(), word(8), ts())
            val content = word(40)
            assertEquals(
                digestOracle245(listOf(msg.id, msg.chatId, msg.senderId, msg.type, msg.timestamp.toString(), content)),
                publisher.digestService(msg, content),
            )
            val ev = listOf(word(), word(), word(), ts().toString(), word(40))
            assertEquals(
                digestOracle245(ev),
                publisher.digestServiceEvent(ev[0], ev[1], ev[2], ev[3].toLong(), ev[4]),
            )
        }
    }

    @Test
    fun `serviceMutationTruthTable`() {
        val actions = listOf("EDIT", "DELETE", "REACTION_SET", "SEND", "", "edit")
        val contents: List<String?> = listOf(null, "", "x")
        val editedAts: List<Long?> = listOf(null, 0L, 123L)
        val emojis: List<String?> = listOf(null, "", " ", "👍")
        for (action in actions) {
            for (content in contents) {
                for (editedAt in editedAts) {
                    for (emoji in emojis) {
                        val event = ServiceMessagingV2Event(
                            action = action,
                            targetMessageId = "m1",
                            content = content,
                            editedAt = editedAt,
                            reactionEmoji = emoji,
                        )
                        val expected = when (action) {
                            ServiceMessagePublisher.ACTION_EDIT ->
                                content != null && editedAt != null && emoji == null
                            ServiceMessagePublisher.ACTION_DELETE ->
                                content == null && editedAt == null && emoji == null
                            ServiceMessagePublisher.ACTION_REACTION_SET ->
                                content == null && editedAt == null && !emoji.isNullOrBlank()
                            else -> false
                        }
                        assertEquals(expected, event.isValidServiceMutation(), "$action/$content/$editedAt/$emoji")
                    }
                }
            }
        }
        // 钉住三条边界：空串 content 的 EDIT 合法、空白 emoji 的 REACTION_SET 不合法。
        assertTrue(
            ServiceMessagingV2Event("EDIT", "m1", "", 0L, null).isValidServiceMutation(),
        )
        assertFalse(
            ServiceMessagingV2Event("REACTION_SET", "m1", null, null, " ").isValidServiceMutation(),
        )
    }
}
