package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * W27 Bug A 回归：转发附件时「阅后即焚 / 剧透」标记不能丢。
 *
 * 背景：这两个标记只存在于源消息的 MessageMeta 里，而转发路径构造 [AttachmentIntent] 时
 * 没有把它们带过去（走了默认值 false）。于是「阅后即焚」图片被转发后，在目标会话里
 * 退化成普通图片——阅后即燃的保护被绕过；剧透遮罩同理丢失。
 *
 * 语义取舍（论证见 PR 描述）：
 * - 转发**保持**阅后即燃语义。不静默降级成「永久保存」——那是把发送方的隐私预期
 *   单方面削弱，比「多烧一次」严重得多。
 * - 但**不继承** `viewOnceOpened`：原会话打开过 ≠ 目标会话打开过，转发出去的副本
 *   必须是「未打开」，否则接收方永远看不到这张图。
 */
class ForwardAttachmentVisibilityTest {

    @Test
    fun `forwarded view once image keeps view once and starts unopened`() = runTest {
        val controller = FakeAttachmentIntentController()
        val source = mediaMessage(
            type = MessageType.IMAGE,
            meta = MessageMeta(viewOnce = true, viewOnceOpened = true),
        )

        coordinator(controller).forward(chat(), source, sourceName = "Alice")

        val intent = controller.intents.single()
        assertTrue(intent.viewOnce, "转发必须保留阅后即焚标记，否则阅后即燃的保护被绕过")
        assertFalse(intent.viewOnceOpened, "原会话的『已打开』状态不能继承到目标会话")
    }

    @Test
    fun `forwarded spoiler image keeps spoiler mask`() = runTest {
        val controller = FakeAttachmentIntentController()
        val source = mediaMessage(
            type = MessageType.IMAGE,
            meta = MessageMeta(spoilerMedia = true),
        )

        coordinator(controller).forward(chat(), source, sourceName = "Alice")

        val intent = controller.intents.single()
        assertTrue(intent.spoilerMedia, "转发必须保留剧透遮罩标记")
        assertFalse(intent.viewOnce, "普通剧透图不是阅后即焚")
    }

    @Test
    fun `forwarded plain image keeps both visibility flags off`() = runTest {
        val controller = FakeAttachmentIntentController()
        val source = mediaMessage(
            type = MessageType.IMAGE,
            meta = MessageMeta(),
        )

        coordinator(controller).forward(chat(), source, sourceName = "Alice")

        val intent = controller.intents.single()
        assertFalse(intent.viewOnce, "普通图片转发后仍然不是阅后即焚")
        assertFalse(intent.spoilerMedia, "普通图片转发后仍然不是剧透")
        assertFalse(intent.viewOnceOpened, "普通图片转发后不存在『已打开』状态")
    }

    @Test
    fun `view once source drops spoiler because existing policy prefers view once`() = runTest {
        val controller = FakeAttachmentIntentController()
        val source = mediaMessage(
            type = MessageType.IMAGE,
            meta = MessageMeta(viewOnce = true, spoilerMedia = true),
        )

        coordinator(controller).forward(chat(), source, sourceName = "Alice")

        val intent = controller.intents.single()
        assertTrue(intent.viewOnce)
        assertFalse(
            intent.spoilerMedia,
            "沿用 AttachmentIntentPolicy：开启阅后即焚时剧透遮罩让位",
        )
    }

    @Test
    fun `view once flag on unsupported type is downgraded by existing policy`() = runTest {
        val controller = FakeAttachmentIntentController()
        val source = mediaMessage(
            type = MessageType.FILE,
            meta = MessageMeta(viewOnce = true, spoilerMedia = true),
        )

        coordinator(controller).forward(chat(), source, sourceName = "Alice")

        val intent = controller.intents.single()
        assertFalse(intent.viewOnce, "沿用 ViewOncePolicy：文件类型不支持阅后即焚")
        assertFalse(intent.spoilerMedia, "沿用 SpoilerMediaPolicy：文件类型不支持剧透")
    }

    private fun coordinator(controller: AttachmentIntentController) = DefaultConversationForwardCoordinator(
        ownerUserId = { "owner-1" },
        token = { "token-1" },
        sessionActive = { true },
        fetchTargets = { Result.success(emptyList()) },
        attachmentIntentController = controller,
        messageId = { "m-1" },
        now = { 10L },
    )

    private fun chat(id: String = "chat-1") = Chat(id = id)

    private fun mediaMessage(type: MessageType, meta: MessageMeta) = Message(
        id = "source-1",
        chatId = "source-chat",
        senderId = "alice",
        content = "https://cdn.example.com/photo.jpg",
        type = type,
        timestamp = 1L,
        status = MessageStatus.SENT,
        meta = meta,
    ).withEncodedMeta(meta)

    private class FakeAttachmentIntentController : AttachmentIntentController {
        val intents = mutableListOf<AttachmentIntent>()

        override suspend fun submit(intent: AttachmentIntent): Result<String> {
            intents += intent
            return Result.success("transfer-1")
        }

        override fun observe(transferId: String): Flow<AttachmentTransfer> = emptyFlow()
        override suspend fun pause(transferId: String): Boolean = true
        override suspend fun resume(transferId: String): Boolean = true
        override suspend fun cancel(transferId: String): Boolean = true
    }
}
