package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageType
import kotlin.test.Test
import kotlin.test.assertEquals

class ReplyThreadPolicyTest {

    private fun message(
        id: String,
        timestamp: Long,
        replyToId: String? = null,
        senderId: String = "u2",
    ): Message = Message(
        id = id,
        chatId = "c1",
        senderId = senderId,
        content = id,
        type = MessageType.TEXT,
        timestamp = timestamp,
        meta = MessageMeta(replyToId = replyToId),
    )

    @Test
    fun `reply counts is empty when no message replies to anything`() {
        val messages = listOf(message("m1", 1L), message("m2", 2L))
        assertEquals(emptyMap<String, Int>(), ReplyThreadPolicy.replyCounts(messages))
    }

    @Test
    fun `reply counts tallies direct replies per root`() {
        val messages = listOf(
            message("root", 1L),
            message("r1", 2L, replyToId = "root"),
            message("r2", 3L, replyToId = "root"),
            message("r3", 4L, replyToId = "root"),
        )
        assertEquals(mapOf("root" to 3), ReplyThreadPolicy.replyCounts(messages))
    }

    @Test
    fun `reply counts includes both incoming and outgoing replies`() {
        val messages = listOf(
            message("root", 1L, senderId = "u2"),
            message("r1", 2L, replyToId = "root", senderId = "u1"),
            message("r2", 3L, replyToId = "root", senderId = "u2"),
        )
        assertEquals(mapOf("root" to 2), ReplyThreadPolicy.replyCounts(messages))
    }

    @Test
    fun `build thread returns root and all descendants in time order`() {
        val root = message("root", 1L)
        val replies = listOf(
            message("r1", 3L, replyToId = "root"),
            message("r2", 2L, replyToId = "root"),
        )
        val thread = ReplyThreadPolicy.buildThread(root, replies)
        assertEquals(listOf("root", "r2", "r1"), thread.map { it.id })
    }

    @Test
    fun `build thread includes nested replies in the same thread`() {
        val root = message("root", 1L)
        val replies = listOf(
            message("r1", 2L, replyToId = "root"),
            message("nested", 3L, replyToId = "r1"),
        )
        val thread = ReplyThreadPolicy.buildThread(root, replies)
        assertEquals(listOf("root", "r1", "nested"), thread.map { it.id })
    }

    @Test
    fun `build thread works when root is absent from the reply pool`() {
        // 根消息被删除后，串仍能打开（降级显示）：后代回复仍在，根由调用方补占位。
        val replies = listOf(
            message("r1", 2L, replyToId = "deleted-root"),
            message("nested", 3L, replyToId = "r1"),
        )
        val thread = ReplyThreadPolicy.buildThread(
            root = message("deleted-root", 1L),
            replies = replies,
        )
        assertEquals(listOf("deleted-root", "r1", "nested"), thread.map { it.id })
    }

    @Test
    fun `reply depths indent nested replies by parent chain`() {
        val root = message("root", 1L)
        val replies = listOf(
            message("r1", 2L, replyToId = "root"),
            message("nested", 3L, replyToId = "r1"),
            message("r2", 4L, replyToId = "root"),
        )
        val depths = ReplyThreadPolicy.replyDepths(root, replies)
        assertEquals(0, depths["root"])
        assertEquals(1, depths["r1"])
        assertEquals(2, depths["nested"])
        assertEquals(1, depths["r2"])
    }

    @Test
    fun `build thread and reply depths terminate on cycles and self replies`() {
        val root = message("root", 1L, replyToId = "r2")
        val replies = listOf(
            message("r1", 2L, replyToId = "root"),
            message("r2", 3L, replyToId = "r1"),
            message("self", 4L, replyToId = "self"),
            message("cycA", 5L, replyToId = "cycB"),
            message("cycB", 6L, replyToId = "cycA"),
        )
        val thread = ReplyThreadPolicy.buildThread(root, replies)
        assertEquals(listOf("root", "r1", "r2"), thread.map { it.id })

        val depths = ReplyThreadPolicy.replyDepths(root, replies)
        assertEquals(0, depths["root"])
        assertEquals(1, depths["r1"])
        assertEquals(2, depths["r2"])
        assertEquals(1, depths["self"])
        assertEquals(1, depths["cycA"])
        assertEquals(1, depths["cycB"])
    }

    @Test
    fun `reply depths cap indent at four and fall back to one when parent is missing`() {
        val root = message("root", 1L)
        val replies = listOf(
            message("d1", 2L, replyToId = "root"),
            message("d2", 3L, replyToId = "d1"),
            message("d3", 4L, replyToId = "d2"),
            message("d4", 5L, replyToId = "d3"),
            message("d5", 6L, replyToId = "d4"),
            message("orphan", 7L, replyToId = "deleted-parent"),
        )
        val thread = ReplyThreadPolicy.buildThread(root, replies)
        assertEquals(listOf("root", "d1", "d2", "d3", "d4", "d5"), thread.map { it.id })

        val depths = ReplyThreadPolicy.replyDepths(root, replies)
        assertEquals(0, depths["root"])
        assertEquals(1, depths["d1"])
        assertEquals(2, depths["d2"])
        assertEquals(3, depths["d3"])
        assertEquals(4, depths["d4"])
        assertEquals(4, depths["d5"])
        assertEquals(1, depths["orphan"])
    }

    @Test
    fun `build thread gathers multiple branches in chronological order`() {
        val root = message("root", 1L)
        val replies = listOf(
            message("b1", 5L, replyToId = "root"),
            message("a1", 2L, replyToId = "root"),
            message("b2", 6L, replyToId = "b1"),
            message("unrelated", 3L, replyToId = "other"),
            message("a2", 4L, replyToId = "a1"),
        )
        val thread = ReplyThreadPolicy.buildThread(root, replies)
        assertEquals(listOf("root", "a1", "a2", "b1", "b2"), thread.map { it.id })
    }
}
