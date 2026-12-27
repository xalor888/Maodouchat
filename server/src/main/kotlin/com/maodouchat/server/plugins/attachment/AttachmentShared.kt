package com.maodouchat.server.plugins

import com.maodouchat.server.model.ChatType
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.EncryptedAttachmentRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.isBlockedEitherWay
import com.maodouchat.server.service.BlobStore
import java.security.MessageDigest

// 两簇共用的 SHA-256 小工具（private→internal，零行为改动）。

// MessageDigest 非线程安全：ThreadLocal 每线程复用一个，取用前 reset 防脏状态。
internal val sha256ThreadLocal = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }
internal fun ByteArray.sha256Hex(): String = sha256ThreadLocal.get().apply { reset() }
    .digest(this)
    .joinToString("") { "%02x".format(it) }
// SHA-256 十六进制校验：三处 handler 每次请求都在内联里编译一次，提到文件级复用。
internal val sha256HexRegex = Regex("^[a-f0-9]{64}$")

/**
 * 清理未提交附件时才允许删 Blob：COMMITTED 行会让 `removeUncommitted` 返回 false，
 * 此时必须保留密文（提交/过期竞态下 DB 仍是 COMMITTED，误删会让消息永久不可下载）。
 */
internal suspend fun EncryptedAttachmentRepository.removeUncommittedAndDeleteBlob(id: String, userId: String) {
    if (removeUncommitted(id, userId)) BlobStore.delete(id)
}

/**
 * 常规客户端附件上传门禁，与消息发送保持一致：
 * - CHANNEL 只读：仅 OWNER/ADMIN 可上传；
 * - 1:1（含密聊）：任一方拉黑即拒绝。
 */
internal suspend fun isAttachmentUploadForbidden(
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    chatId: String,
    userId: String,
    isGroup: Boolean,
    chatType: String?,
): Boolean {
    if (chatType == ChatType.CHANNEL) {
        return !conversationParticipantRepo.isOwnerOrAdmin(chatId, userId)
    }
    if (isGroup) return false
    return conversationParticipantRepo.participantIds(chatId)
        .filter { it != userId }
        .any { userRepo.isBlockedEitherWay(userId, it) }
}
