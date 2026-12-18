package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageType
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * P1-UI-09：分享入口不得成为阅后即焚媒体的旁路。
 *
 * 复用 [ViewOncePolicy] 的「标记 + 支持类型」口径，避免 UI 与策略各写一份；
 * 无论接收方是否已经打开过，只要标记仍在就不能分享。
 */
class MessageSharePolicyTest {

    private fun message(
        type: MessageType,
        viewOnce: Boolean = false,
        opened: Boolean = false,
    ): Message {
        val meta = MessageMeta(viewOnce = viewOnce, viewOnceOpened = opened)
        return Message(
            id = "m-share",
            chatId = "c1",
            senderId = "peer",
            content = MessageJsonPolicy.composeContentWithMeta("x", meta),
            type = type,
        )
    }

    @Test
    fun viewOnceMediaIsBlockedBeforeAndAfterOpening() {
        listOf(MessageType.IMAGE, MessageType.VIDEO, MessageType.GIF).forEach { type ->
            assertTrue(
                MessageSharePolicy.blocksViewOnceMedia(message(type, viewOnce = true, opened = false)),
                "$type 未打开时也不得分享",
            )
            assertTrue(
                MessageSharePolicy.blocksViewOnceMedia(message(type, viewOnce = true, opened = true)),
                "$type 已打开后更不得分享",
            )
            assertFalse(
                MessageSharePolicy.blocksViewOnceMedia(message(type, viewOnce = false, opened = true)),
                "$type 无阅后即焚标记时不受影响",
            )
        }
    }

    @Test
    fun unsupportedTypesKeepTheFlagInert() {
        listOf(MessageType.TEXT, MessageType.FILE, MessageType.VOICE, MessageType.STICKER).forEach { type ->
            assertFalse(
                MessageSharePolicy.blocksViewOnceMedia(message(type, viewOnce = true, opened = true)),
                "$type 不支持阅后即焚，标记应不生效（与 ViewOncePolicy 一致）",
            )
        }
    }

    @Test
    fun textShareRequiresCopyGateAndNoViewOnceMedia() {
        assertTrue(MessageSharePolicy.canShareText(textCopyable = true, blocksViewOnceMedia = false))
        assertFalse(MessageSharePolicy.canShareText(textCopyable = false, blocksViewOnceMedia = false))
        assertFalse(MessageSharePolicy.canShareText(textCopyable = true, blocksViewOnceMedia = true))
    }

    @Test
    fun mediaShareRequiresMimeAndNonSecretAndNoViewOnceMedia() {
        assertTrue(
            MessageSharePolicy.canShareMedia(hasFileMime = true, isSecretChat = false, blocksViewOnceMedia = false),
        )
        assertFalse(
            MessageSharePolicy.canShareMedia(hasFileMime = false, isSecretChat = false, blocksViewOnceMedia = false),
        )
        assertFalse(
            MessageSharePolicy.canShareMedia(hasFileMime = true, isSecretChat = true, blocksViewOnceMedia = false),
        )
        assertFalse(
            MessageSharePolicy.canShareMedia(hasFileMime = true, isSecretChat = false, blocksViewOnceMedia = true),
        )
    }
}
