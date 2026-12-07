package com.maodouchat.ai.agent

import com.maodouchat.data.local.AppDatabase
import com.maodouchat.domain.messaging.AgentReadGatePolicy
import com.maodouchat.domain.messaging.AgentSecretGatePolicy
import com.maodouchat.domain.messaging.AgentSecretPeerPolicy
import com.maodouchat.domain.messaging.SecretConversationController
import com.maodouchat.security.ChatLockSession

// 密聊/锁定门闩：读簇与写簇共用，先过门闩再碰数据。
internal object AgentMessagingReadGates {
        internal suspend fun requireReadableChat(ports: AgentToolPorts, chatId: String): String? =
            requireReadableChat(ports.database, ports.secretConversationController, chatId)

        /**
         * 门闩本体：控制器缓存说的密聊/加锁，与库里的事实取并集；缓存未初始化时
         * 控制器会回落到数据库。读工具全部经这里，UI 打码不参与判定。
         */
        internal suspend fun requireReadableChat(
            database: AppDatabase,
            controller: SecretConversationController,
            chatId: String
        ): String? {
            if (chatId.isBlank()) return AgentReadGatePolicy.blankChatIdError()
            val caps = controller.capabilities(chatId)
            val storedSecret = database.chatDao().isSecretChat(chatId)
            val storedLocked = database.chatLockDao().get(chatId) != null
            val isSecret = caps.isSecretChat || storedSecret
            if (isSecret) {
                // 与 ConversationPrivacyPolicy 的 AI 动作一致：密聊一律拒绝。
                return AgentReadGatePolicy.secretChatError()
            }
            return AgentSecretGatePolicy.denyIfSecretOrLocked(
                isSecret = false,
                isLocked = caps.isLocked || storedLocked,
                unlocked = ChatLockSession.isUnlocked(chatId)
            )
        }

        internal suspend fun denySecretOrLockedChat(ports: AgentToolPorts, chatId: String): String? =
            requireReadableChat(ports, chatId)

        internal suspend fun blockedChatIds(ports: AgentToolPorts): Set<String> {
            val secret = ports.database.chatDao().listSecretChatIds().toHashSet()
            val locked = ports.database.chatLockDao().listLockedChatIds()
                .filterNot { ChatLockSession.isUnlocked(it) }
                .toHashSet()
            return AgentReadGatePolicy.blockedIds(secret, locked)
        }

        internal suspend fun secretPeerIds(ports: AgentToolPorts): Set<String> =
            AgentSecretPeerPolicy.secretPeerIds(
                ports.database.chatDao().getAllChatsDirect()
                    .filter { AgentSecretPeerPolicy.isSecretChat(it.chatType) }
                    .map { it.participantIds }
            )
}
