package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.hasLocalOnlyState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * W21A 缺陷①：出站密文载荷继承了「接收端本地状态」。
 *
 * [MessageMeta.viewOnceOpened]（阅后即燃「已打开」）与 [MessageMeta.spoilerRevealed]
 * （剧透「已揭示」）在模型里被明确标注为**本地状态**：原会话打开过 ≠ 目标会话打开过。
 * 但它们是 `@Serializable` 字段，随 v2 结构化载荷一起走（`ContentPayloadCodec.encode`
 * → `MessagingV2Outbox` → 密文发出），于是：
 *
 * - 转发一条「我已经打开过」的阅后即燃图 → 收件人拿到的是**永远打不开**的副本；
 * - 转发一条「我已经点开过遮罩」的剧透图 → 收件人拿到的是**已经揭开**的副本，
 *   剧透保护被静默绕过；
 * - 跨设备同步同理：另一台设备上消息一落地就是「已烧掉」的样子。
 *
 * 这里守的是**出站载荷不含本地态**；同时守住「共享标记必须还在」——
 * `viewOnce` / `spoilerMedia` 是要让对方看到的，不能一起剥掉。
 */
class OutgoingLocalOnlyStateTest {

    @Test
    fun `outgoing payload drops the receiver local opened state`() {
        val payload = DecodedContentPayload(
            type = MessageType.IMAGE,
            body = "https://cdn.example.com/photo.jpg",
            metadata = MessageMeta(
                viewOnce = true,
                viewOnceOpened = true,
                spoilerMedia = true,
                spoilerRevealed = true,
            ),
        )

        val encoded = ContentPayloadCodec.encode(payload)

        assertFalse(
            encoded.metadata!!.viewOnceOpened,
            "「已打开」是接收端本地状态，绝不能随消息体出站（转发出去就永远打不开）",
        )
        assertFalse(
            encoded.metadata.spoilerRevealed,
            "「已揭示」是接收端本地状态，绝不能随消息体出站（剧透保护会被绕过）",
        )
        assertFalse(encoded.metadata.hasLocalOnlyState())
    }

    @Test
    fun `outgoing payload keeps the shared visibility marks`() {
        val payload = DecodedContentPayload(
            type = MessageType.IMAGE,
            body = "https://cdn.example.com/photo.jpg",
            metadata = MessageMeta(viewOnce = true, spoilerMedia = true),
        )

        val encoded = ContentPayloadCodec.encode(payload)

        assertTrue(encoded.metadata!!.viewOnce, "阅后即燃标记要跟着走，否则转发后退化成普通图片")
        assertTrue(encoded.metadata.spoilerMedia, "剧透标记要跟着走，否则转发后退化成普通图片")
    }

    @Test
    fun `incoming payload is never pre locked by upstream local state`() {
        // 上游（旧客户端 / 历史数据）把「已打开」写进了密文载荷：接收端必须从「未打开」起步，
        // 不能被上游的脏状态预锁成一张永远打不开的图。
        val wire = MessagingV2Content(
            version = 2,
            type = "IMAGE",
            body = "https://cdn.example.com/photo.jpg",
            metadata = MessageMeta(viewOnce = true, viewOnceOpened = true, spoilerRevealed = true),
        )

        val decoded = ContentPayloadCodec.decode(wire)

        assertFalse(decoded.metadata.viewOnceOpened, "接收端的阅后即燃必须从「未打开」起步")
        assertFalse(decoded.metadata.spoilerRevealed, "接收端的剧透遮罩必须从「未揭开」起步")
        assertTrue(decoded.metadata.viewOnce, "共享标记仍然保留")
    }

    @Test
    fun `payload without local state is untouched`() {
        val payload = DecodedContentPayload(
            type = MessageType.TEXT,
            body = "hello",
            metadata = MessageMeta(forwardedFrom = "Alice", mentions = listOf("u1")),
        )

        val encoded = ContentPayloadCodec.encode(payload)

        assertEquals("Alice", encoded.metadata?.forwardedFrom)
        assertEquals(listOf("u1"), encoded.mentionedUserIds)
        assertFalse(encoded.metadata!!.hasLocalOnlyState())
    }

    @Test
    fun `round trip of a clean payload stays identical`() {
        val payload = DecodedContentPayload(
            type = MessageType.TEXT,
            body = "hello",
            metadata = MessageMeta(replyToId = "r1", mentions = listOf("u1")),
        )

        val decoded = ContentPayloadCodec.decode(ContentPayloadCodec.encode(payload))

        assertEquals(payload.metadata, decoded.metadata)
    }
}
