package com.maodouchat.ai.agent

import com.maodouchat.data.local.AppDatabase
import com.maodouchat.domain.messaging.AgentReadGatePolicy
import com.maodouchat.domain.messaging.AgentSecretGatePolicy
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
            // 可取集合是唯一事实源；degraded 时 fail-closed，不把锁住的会话当普通会话。
            val scope = AgentReadableScopes.forDatabase(database)
            if (scope.degraded) return AgentReadGatePolicy.readScopeUnavailableError()
            val caps = controller.capabilities(chatId)
            if (caps.isSecretChat || chatId in scope.secretChatIds) {
                // 与 ConversationPrivacyPolicy 的 AI 动作一致：密聊一律拒绝。
                return AgentReadGatePolicy.secretChatError()
            }
            return AgentSecretGatePolicy.denyIfSecretOrLocked(
                isSecret = false,
                isLocked = caps.isLocked || chatId in scope.lockedChatIds,
                unlocked = ChatLockSession.isUnlocked(chatId)
            )
        }

        internal suspend fun denySecretOrLockedChat(ports: AgentToolPorts, chatId: String): String? =
            requireReadableChat(ports, chatId)

        internal suspend fun blockedChatIds(ports: AgentToolPorts): Set<String> =
            AgentReadableScopes.forUser(ports).blockedChatIds()

        internal suspend fun secretPeerIds(ports: AgentToolPorts): Set<String> =
            AgentReadableScopes.forUser(ports).secretPeerIds
}
