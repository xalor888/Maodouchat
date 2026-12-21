package com.maodouchat.domain.messaging

/**
 * 派生 AI 能力（会话画像、群周报等）的会话范围。
 *
 * 这些能力的产物会落本地缓存或发到用户自配的模型接口，密聊与未解锁的 PIN 会话
 * 都不该参与；此前注释这么写，但 build 路径没有真正过门。
 */
object AiConversationScopePolicy {

    enum class BlockReason {
        SECRET_CHAT,
        PIN_LOCKED,
    }

    fun blockReason(isSecret: Boolean, isLocked: Boolean, unlocked: Boolean): BlockReason? = when {
        isSecret -> BlockReason.SECRET_CHAT
        isLocked && !unlocked -> BlockReason.PIN_LOCKED
        else -> null
    }
}
