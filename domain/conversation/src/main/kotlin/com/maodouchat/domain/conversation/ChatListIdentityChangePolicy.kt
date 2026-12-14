package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat

/**
 * P1-PRIV-06：会话列表 E2EE 身份变更标记的参与者口径。
 *
 * 单聊必须用 [ChatPeerPolicy.peer] 取对方；直接用 `participants.firstOrNull()`
 * 会在服务端把当前账号排在首位时取到自己，导致对方密钥变更红标被吞掉。
 */
object ChatListIdentityChangePolicy {

    fun isPeerIdentityChanged(
        chat: Chat,
        ownerUserId: String?,
        identityChangedUserIds: Set<String>,
    ): Boolean {
        if (chat.isGroup) return false
        val peerId = ChatPeerPolicy.peer(chat, ownerUserId)?.id ?: return false
        return peerId in identityChangedUserIds
    }
}
