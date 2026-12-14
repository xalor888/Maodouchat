package com.maodouchat.ui.screen.chatlist

import com.maodouchat.domain.conversation.ChatListMenuPolicy

/**
 * P1-PRIV-06：会话列表「清空本地历史」的统一门禁。
 *
 * 1. 密聊 / PIN 锁定会话直接拒绝，不弹系统认证也不清理；
 * 2. 其余会话先走 [confirmSensitive]（生产接 `SensitiveActionGate`），
 *    认证成功后再次复检可见性才真正执行清理。
 */
internal class ChatListClearHistoryGate(
    private val confirmSensitive: (onSuccess: () -> Unit, onFailure: (String?) -> Unit) -> Unit,
    private val clearHistory: (String) -> Unit,
) {
    fun request(
        chatId: String,
        isSecret: Boolean,
        isLocked: Boolean,
        onRejected: () -> Unit = {},
    ): Boolean {
        if (!ChatListMenuPolicy.visibility(isSecret = isSecret, isLocked = isLocked).canClearHistory) {
            onRejected()
            return false
        }
        confirmSensitive(
            {
                if (ChatListMenuPolicy.visibility(isSecret = isSecret, isLocked = isLocked).canClearHistory) {
                    clearHistory(chatId)
                }
            },
            {},
        )
        return true
    }
}
