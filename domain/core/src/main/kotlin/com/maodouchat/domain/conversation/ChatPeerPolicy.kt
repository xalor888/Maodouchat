package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User

/**
 * 单聊「对方」的解析口径。
 *
 * 服务端建单聊时把请求里的参与者排在前面、创建者排在后面
 * （`ConversationCreationNormalize` 的 `participantIds + actorId`），所以
 * `participants.first()` 只在创建者视角等于对方；非创建者视角会取到自己，
 * 导致会话列表标题/头像/「查看资料」/「开始密聊」全部指向本人。
 *
 * 这里统一按当前账号排除自己，与 `ChatDetailLoadCoordinator` 的口径一致。
 * `ownerUserId` 为空时退回原行为（`first()`），便于历史调用方与测试平滑迁移。
 */
object ChatPeerPolicy {

    fun peer(chat: Chat, ownerUserId: String?): User? {
        val owner = ownerUserId?.takeIf(String::isNotBlank)
        if (owner == null) return chat.participants.firstOrNull()
        return chat.participants.firstOrNull { it.id != owner }
    }
}
