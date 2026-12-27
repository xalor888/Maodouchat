package com.maodouchat.server.repository

import com.maodouchat.server.service.AttachmentCommitService
import com.maodouchat.server.service.UploadSessionService
import com.maodouchat.server.service.createReplacingPending
import com.maodouchat.server.service.createUploadSession
import com.maodouchat.server.service.hasCapacityFor
import com.maodouchat.server.service.markUploaded
import com.maodouchat.server.service.removeUncommitted
import com.maodouchat.server.service.updateUploadProgress

data class EncryptedAttachmentRecord(
    val id: String,
    val chatId: String,
    val uploaderId: String,
    val messageId: String?,
    val cipherSha256: String,
    val cipherSize: Long,
    val uploadedBytes: Long,
    val status: String,
    val createdAt: Long,
    val expiresAt: Long?
)

class AttachmentQuotaExceededException : IllegalStateException("attachment_quota_exceeded")
class AttachmentMessageAlreadyUsedException : IllegalStateException("attachment_message_already_used")
/** 创建上传会话时成员/禁言校验失败（路由预检与 insert 之间的 TOCTOU） */
class AttachmentNotAllowedException(reason: String = "attachment_not_allowed") : IllegalStateException(reason)

data class AttachmentUploadSession(
    val record: EncryptedAttachmentRecord,
    val replacedIds: List<String>,
    val reused: Boolean
)

/**
 * 加密附件门面。上传会话与提交/回收分属 [UploadSessionService] 与
 * [AttachmentCommitService]，本类仅组合依赖并保留原公开 API。
 */
class EncryptedAttachmentRepository {
    private val uploadSessionService = UploadSessionService()
    private val commitService = AttachmentCommitService()

    suspend fun hasCapacityFor(uploaderId: String, chatId: String, pendingMessageId: String, cipherSize: Long, maxUserBytes: Long): Boolean =
        uploadSessionService.hasCapacityFor(uploaderId, chatId, pendingMessageId, cipherSize, maxUserBytes)

    suspend fun createReplacingPending(id: String, chatId: String, uploaderId: String, pendingMessageId: String, sha256: String, cipherSize: Long, expiresAt: Long, maxUserBytes: Long): List<String> =
        uploadSessionService.createReplacingPending(id, chatId, uploaderId, pendingMessageId, sha256, cipherSize, expiresAt, maxUserBytes)

    suspend fun createUploadSession(id: String, chatId: String, uploaderId: String, pendingMessageId: String, sha256: String, cipherSize: Long, expiresAt: Long, maxUserBytes: Long): AttachmentUploadSession =
        uploadSessionService.createUploadSession(id, chatId, uploaderId, pendingMessageId, sha256, cipherSize, expiresAt, maxUserBytes)

    suspend fun updateUploadProgress(id: String, userId: String, uploadedBytes: Long): Boolean =
        uploadSessionService.updateUploadProgress(id, userId, uploadedBytes)

    suspend fun markUploaded(id: String, userId: String): Boolean =
        uploadSessionService.markUploaded(id, userId)

    suspend fun removeUncommitted(id: String, userId: String): Boolean =
        uploadSessionService.removeUncommitted(id, userId)

    suspend fun get(id: String): EncryptedAttachmentRecord? = commitService.get(id)

    suspend fun allIds(): Set<String> = commitService.allIds()

    suspend fun isBoundToLiveMessage(id: String): Boolean = commitService.isBoundToLiveMessage(id)

    suspend fun deleteExpired(now: Long = System.currentTimeMillis()): List<String> = commitService.deleteExpired(now)

    suspend fun deleteForMessage(messageId: String): List<String> = commitService.deleteForMessage(messageId)

    suspend fun deleteForUploader(userId: String): List<String> = commitService.deleteForUploader(userId)
}
