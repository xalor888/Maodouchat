package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageReaction

// 消息回应切换，自 app 侧 AgentMessagingMessageTools.react 收敛；
// 数据库读写与事件入队仍留在 app 侧。
object AgentReactionTogglePolicy {

    fun nextEmoji(
        reactions: List<MessageReaction>,
        ownerUserId: String,
        normalizedEmoji: String,
    ): String? = normalizedEmoji.takeUnless {
        reactions.any { it.userId == ownerUserId && it.emoji == normalizedEmoji }
    }

    fun applyReaction(
        reactions: List<MessageReaction>,
        ownerUserId: String,
        nextEmoji: String?,
    ): List<MessageReaction> =
        // 空白表情按「取消回应」处理，与 ReactionMutationPolicy 同语义：
        // 落库一个空表情会多出一个**没有表情的回应气泡**，聚合计数也把它算进去。
        // 两条路径必须一致，否则「手动加回应」与「AI 加回应」写出的数据形状不同。
        reactions.filterNot { it.userId == ownerUserId } +
            listOfNotNull(
                nextEmoji?.trim()?.takeIf { it.isNotEmpty() }
                    ?.let { MessageReaction(ownerUserId, it) }
            )
}
