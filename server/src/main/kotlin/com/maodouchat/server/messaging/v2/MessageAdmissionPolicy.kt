package com.maodouchat.server.messaging.v2

import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.EncryptedAttachments
import com.maodouchat.server.db.MessagingV2Envelopes
import com.maodouchat.server.db.MessagingV2Messages
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.tx.withSerializationRetrySuspend
import com.maodouchat.server.repository.AttachmentStatus
import com.maodouchat.server.repository.ChatTopicRepository
import com.maodouchat.server.repository.recordMessageSyncEventsInTx
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.util.UUID

/**
 * 消息准入子域。校验发送者状态、revision、覆盖集与幂等，并在单事务内写入
 * metadata + envelopes。设备快照/拉黑过滤委托 [ConversationDeviceSnapshotStore]。
 */
class MessageAdmissionPolicy(
    private val snapshotStore: ConversationDeviceSnapshotStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val chatTopics: ChatTopicRepository = ChatTopicRepository(),
) {

    suspend fun send(
        command: SendMessageV2Command,
        admitNewMessage: () -> Boolean = { true },
    ): SendMessageV2Result {
        val requestDigest = digest(command)
        return withSerializationRetrySuspend {
            serverTransaction {
            val now = clock()
            // 全局锁序 Users → Chats → Participants → Messages。
            // 先锁发送者用户行再锁会话行，与上传会话创建（Users → Chats）保持一致，
            // 消除两条入口交叉持锁时的 AB-BA 死锁。
            val sender = Users.selectAll()
                .where { Users.id eq command.senderUserId }
                .forUpdate()
                .firstOrNull()
                ?: throw MessagingV2NotParticipantException()
            if (sender[Users.deletedAt] != null || sender[Users.suspendedUntil] > now) {
                throw MessagingV2SenderRestrictedException()
            }
            if (command.kind in USER_MUTATION_KINDS && sender[Users.messageRestrictedUntil] > now) {
                throw MessagingV2SenderRestrictedException()
            }
            val chat = Chats.selectAll()
                .where { Chats.id eq command.conversationId }
                .forUpdate()
                .firstOrNull()
                ?: throw MessagingV2ConversationNotFoundException()

            val participants = ChatParticipants.selectAll()
                .where { ChatParticipants.chatId eq command.conversationId }
                .toList()
            val senderParticipant = participants.firstOrNull { it[ChatParticipants.userId] == command.senderUserId }
                ?: throw MessagingV2NotParticipantException()
            if (command.kind in USER_MUTATION_KINDS && senderParticipant[ChatParticipants.mutedUntil] > now) {
                throw MessagingV2SenderMutedException()
            }

            val isGroup = chat[Chats.isGroup]
            if (!isGroup && command.kind in GROUP_CONTROL_KINDS) {
                throw MessagingV2ProtocolViolationException()
            }
            if (
                chat[Chats.chatType] == CHAT_TYPE_CHANNEL &&
                command.kind == KIND_DATA &&
                senderParticipant[ChatParticipants.role] !in ADMIN_ROLES
            ) {
                throw MessagingV2ChannelReadOnlyException()
            }
            val revision = chat[Chats.memberRevision]
            if (isGroup && command.groupRevision != revision) {
                throw MessagingV2RevisionMismatchException(revision)
            }

            val existing = MessagingV2Messages.selectAll()
                .where { MessagingV2Messages.id eq command.id }
                .forUpdate()
                .firstOrNull()
            if (existing != null) {
                if (
                    existing[MessagingV2Messages.senderUserId] != command.senderUserId ||
                    existing[MessagingV2Messages.conversationId] != command.conversationId ||
                    existing[MessagingV2Messages.requestDigest] != requestDigest
                ) {
                    throw MessagingV2DuplicateMessageException()
                }
                val envelopeRows = MessagingV2Envelopes.selectAll()
                    .where { MessagingV2Envelopes.messageId eq command.id }
                    .toList()
                val existingTopicId = if (command.topicId != null) {
                    chatTopics.findAssignedTopicIdInTx(command.conversationId, command.id)
                } else {
                    null
                }
                return@serverTransaction SendMessageV2Result(
                    messageId = command.id,
                    serverTimestamp = existing[MessagingV2Messages.serverTimestamp],
                    envelopeCount = envelopeRows.size,
                    idempotentReplay = true,
                    recipientUserIds = envelopeRows.mapTo(linkedSetOf()) {
                        it[MessagingV2Envelopes.recipientUserId]
                    },
                    topicId = existingTopicId,
                )
            }
            val requestedTopicId = command.topicId
            val targetTopic = if (requestedTopicId != null) {
                if (command.kind != KIND_DATA) {
                    throw MessagingV2ProtocolViolationException()
                }
                if (!isGroup || chat[Chats.chatType] != CHAT_TYPE_GROUP) {
                    throw MessagingV2TopicNotGroupException()
                }
                val topic = chatTopics.lockTopicForSendInTx(command.conversationId, requestedTopicId)
                    ?: throw MessagingV2TopicNotFoundException()
                if (
                    senderParticipant[ChatParticipants.role] !in ADMIN_ROLES &&
                    topic.isClosed
                ) {
                    throw MessagingV2TopicClosedException()
                }
                if (!chatTopics.hasTopicAssignmentCapacityInTx(command.conversationId)) {
                    throw MessagingV2TopicAssignmentLimitException()
                }
                topic
            } else {
                null
            }
            if (!admitNewMessage()) throw MessagingV2RateLimitedException()

            val participantIds = participants.map { it[ChatParticipants.userId] }
            val blockedPeerIds = snapshotStore.blockedPeerIds(command.senderUserId, participantIds)
            if (!isGroup && blockedPeerIds.isNotEmpty()) {
                throw MessagingV2BlockedConversationException()
            }
            val deliverableParticipantIds = participantIds.filterNot { it in blockedPeerIds }
            val expectedTargets = snapshotStore.confirmedEncryptableDeviceTargets(deliverableParticipantIds).apply {
                remove(DeviceTarget(command.senderUserId, command.senderDeviceId))
            }
            val requiredHumanRecipients = deliverableParticipantIds.filterNot {
                it == command.senderUserId || it.startsWith("bot_")
            }.toSet()
            val coveredHumanRecipients = expectedTargets.mapTo(linkedSetOf()) { it.userId }
            // Direct messages remain strict: silently accepting a message with no
            // peer device would make it appear sent while nobody can decrypt it.
            // Group messages are mailbox-backed and may proceed with the devices
            // that currently have complete bundles; missing members can receive a
            // later Sender Key redistribution after their device becomes ready.
            if (!isGroup && (requiredHumanRecipients - coveredHumanRecipients).isNotEmpty()) {
                throw MessagingV2CoverageException(emptySet(), emptySet())
            }
            val providedTargets = command.envelopes.mapTo(linkedSetOf()) { it.target }
            if (providedTargets.size != command.envelopes.size) {
                throw MessagingV2CoverageException(emptySet(), emptySet())
            }
            val missing = expectedTargets - providedTargets
            val unexpected = providedTargets - expectedTargets
            if (missing.isNotEmpty() || unexpected.isNotEmpty()) {
                throw MessagingV2CoverageException(missing, unexpected)
            }

            MessagingV2Messages.insert {
                it[id] = command.id
                it[conversationId] = command.conversationId
                it[senderUserId] = command.senderUserId
                it[senderDeviceId] = command.senderDeviceId
                it[kind] = command.kind
                it[recordClass] = if (command.kind == KIND_DATA) {
                    MessagingV2RecordClass.MESSAGE
                } else {
                    MessagingV2RecordClass.INTERNAL
                }
                it[groupRevision] = if (isGroup) revision else null
                it[clientTimestamp] = command.clientTimestamp
                it[serverTimestamp] = now
                it[MessagingV2Messages.requestDigest] = requestDigest
            }
            command.envelopes.forEach { envelope ->
                MessagingV2Envelopes.insert {
                    it[id] = UUID.randomUUID().toString()
                    it[messageId] = command.id
                    it[recipientUserId] = envelope.target.userId
                    it[recipientDeviceId] = envelope.target.deviceId
                    it[ciphertextType] = envelope.ciphertextType
                    it[ciphertext] = envelope.ciphertext
                    it[serverTimestamp] = now
                    it[acknowledgedAt] = null
                }
            }
            if (command.attachmentIds.isNotEmpty()) {
                val distinctAttachmentIds = command.attachmentIds.toSet()
                val attachmentScope = (EncryptedAttachments.id inList command.attachmentIds) and
                    (EncryptedAttachments.chatId eq command.conversationId) and
                    (EncryptedAttachments.uploaderId eq command.senderUserId) and
                    (EncryptedAttachments.messageId eq command.id)
                val attachments = EncryptedAttachments.selectAll()
                    .where { attachmentScope }
                    .forUpdate()
                    .toList()
                if (attachments.size != distinctAttachmentIds.size || attachments.any {
                        it[EncryptedAttachments.status] !in COMMITTABLE_ATTACHMENT_STATUSES
                    }) {
                    throw MessagingV2AttachmentNotReadyException()
                }
                EncryptedAttachments.update({ attachmentScope }) {
                    it[EncryptedAttachments.status] = AttachmentStatus.COMMITTED.dbValue
                    it[EncryptedAttachments.expiresAt] = null
                }
            }
            if (command.kind == KIND_DATA) {
                // Phase 4 统一事件流：与消息/信封同事务写入 O(1) 扇出事件指针（不存密文）。
                // 群聊写 1 条共享 GROUP_MESSAGE，私聊按去重参与者各写 1 条 MESSAGE。
                recordMessageSyncEventsInTx(
                    isGroup = isGroup,
                    conversationId = command.conversationId,
                    messageId = command.id,
                    participantUserIds = participantIds,
                    nowMs = now,
                )
            }
            if (targetTopic != null && requestedTopicId != null) {
                chatTopics.assignNewMessageToTopicInTx(
                    chatId = command.conversationId,
                    topicId = requestedTopicId,
                    messageId = command.id,
                    assignedBy = command.senderUserId,
                    assignedAt = now,
                    previousTopicUpdatedAt = targetTopic.updatedAt,
                )
                chatTopics.advanceReadStateForOwnMessageInTx(
                    chatId = command.conversationId,
                    topicId = requestedTopicId,
                    senderUserId = command.senderUserId,
                    messageId = command.id,
                    serverTimestampMs = now,
                )
            }
            SendMessageV2Result(
                messageId = command.id,
                serverTimestamp = now,
                envelopeCount = command.envelopes.size,
                idempotentReplay = false,
                recipientUserIds = command.envelopes.mapTo(linkedSetOf()) { it.target.userId },
                topicId = requestedTopicId,
                topicRecipientUserIds = if (requestedTopicId != null) participantIds.toSet() else emptySet(),
            )
            }
        }
    }

    private fun digest(command: SendMessageV2Command): String = digestLengthPrefixed { add ->
        add(command.conversationId)
        add(command.senderUserId)
        add(command.senderDeviceId.toString())
        add(command.kind)
        add(command.clientTimestamp.toString())
        add(command.groupRevision?.toString().orEmpty())
        if (command.topicId != null) {
            add(TOPIC_DIGEST_MARKER)
            add(command.topicId)
        }
        command.attachmentIds.sorted().forEach(add)
        command.envelopes.sortedWith(compareBy({ it.target.userId }, { it.target.deviceId })).forEach {
            add(it.target.userId)
            add(it.target.deviceId.toString())
            add(it.ciphertextType)
            add(it.ciphertext)
        }
    }

    private companion object {
        val USER_MUTATION_KINDS = setOf("DATA", "EVENT")
        val GROUP_CONTROL_KINDS = setOf("SENDER_KEY", "KEY_REQUEST")
        val COMMITTABLE_ATTACHMENT_STATUSES = setOf(AttachmentStatus.UPLOADED.dbValue, AttachmentStatus.COMMITTED.dbValue)
        const val CHAT_TYPE_GROUP = "GROUP"
        const val CHAT_TYPE_CHANNEL = "CHANNEL"
        const val TOPIC_DIGEST_MARKER = "\u0000topicId"
        const val ROLE_OWNER = "OWNER"
        const val ROLE_ADMIN = "ADMIN"
        val ADMIN_ROLES = setOf(ROLE_OWNER, ROLE_ADMIN)
        const val KIND_DATA = "DATA"
    }
}
