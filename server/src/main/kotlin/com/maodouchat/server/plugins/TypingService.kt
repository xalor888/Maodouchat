package com.maodouchat.server.plugins

import com.maodouchat.server.model.WsMessage
import com.maodouchat.server.model.ChatType
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.blockedEitherWayIds
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isSecretTypingBlockEnabled
import com.maodouchat.server.service.isTypingIndicatorsEnabled
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * B08：打字指示子域。成员校验 + 双向拉黑过滤后向目标成员 fanout，避免 typing 侧信道
 * 泄露给拉黑关系。
 */
internal object TypingService {
    suspend fun fanout(
        senderId: String,
        payload: TypingPayload,
        json: Json,
        userRepo: UserRepository,
        participantRepository: ConversationParticipantRepository,
    ) {
        // P1-SRV-13：全局开关关闭时不发打字指示
        if (!RuntimeConfigService.isTypingIndicatorsEnabled()) return
        // 密聊开启禁打字隐私时不发打字指示（防密聊侧信道泄露）
        val chatType = participantRepository.chatType(payload.chatId)
        if (chatType == ChatType.SECRET && RuntimeConfigService.isSecretTypingBlockEnabled()) return
        // 群成员被禁言时不发打字指示
        if (participantRepository.isMuted(payload.chatId, senderId)) return
        if (!participantRepository.isParticipant(payload.chatId, senderId)) return
        val participants = participantRepository.participantIds(payload.chatId)
        val blockedIds = userRepo.blockedEitherWayIds(senderId, participants)
        val typing = json.encodeToString(
            WsMessage("USER_TYPING", json.encodeToString(TypingPayload(senderId, payload.chatId, payload.isTyping)))
        )
        participants.filter { it != senderId && it !in blockedIds }.forEach { LocalRealtimeBus.publish(it, typing) }
    }
}
