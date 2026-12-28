package com.maodouchat.server.service

import com.maodouchat.server.common.AttachmentConstants.ATTACHMENT_UPLOAD_TTL_MS
import com.maodouchat.server.common.AttachmentConstants.MEDIA_ORPHAN_GRACE_MS
import com.maodouchat.server.repository.EncryptedAttachmentRepository
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.StoryRepository
import com.maodouchat.server.service.MediaReferenceService

/**
 * 孤儿 blob 与媒体引用回收 job。
 *
 * 幂等：以时间戳 cutoff 为界，重复执行安全。加密附件先删 DB 过期行再回收磁盘
 * 孤儿文件；媒体侧回收无引用动态图片与无引用群头像。
 */
class OrphanGcJob(
    private val attachmentRepository: EncryptedAttachmentRepository,
    private val postRepository: PostRepository,
    private val mediaReferenceService: MediaReferenceService,
    private val storyRepository: StoryRepository = StoryRepository(),
) {
    suspend fun run(now: Long = System.currentTimeMillis()): OrphanGcResult {
        val deletedAttachments = attachmentRepository.deleteExpired(now)
        deletedAttachments.forEach(BlobStore::delete)
        val staleAttachmentFiles = BlobStore.deleteStaleFiles(
            validIds = mediaReferenceService.allReferencedAttachmentIds(),
            olderThan = now - ATTACHMENT_UPLOAD_TTL_MS,
        )
        val olderThan = now - MEDIA_ORPHAN_GRACE_MS
        val stalePostImages = postRepository.deleteStaleUnreferencedImages(olderThan)
        val staleGroupAvatars = FileStorageService.deleteStaleGroupAvatars(
            validFilenames = mediaReferenceService.allReferencedGroupAvatarFilenames(),
            olderThan = olderThan,
        )
        val staleStoryImages = storyRepository.deleteStaleUnreferencedImages(
            olderThan = now - StoryRepository.STORY_IMAGE_ORPHAN_GRACE_MS,
        )
        val staleStoryVoices = storyRepository.deleteStaleUnreferencedVoices(
            olderThan = now - StoryRepository.STORY_IMAGE_ORPHAN_GRACE_MS,
        )
        val staleStoryVideos = storyRepository.deleteStaleUnreferencedVideos(
            olderThan = now - StoryRepository.STORY_IMAGE_ORPHAN_GRACE_MS,
        )
        return OrphanGcResult(
            deletedAttachments = deletedAttachments.size,
            staleAttachmentFiles = staleAttachmentFiles,
            stalePostImages = stalePostImages,
            staleGroupAvatars = staleGroupAvatars,
            staleStoryImages = staleStoryImages,
            staleStoryVoices = staleStoryVoices,
            staleStoryVideos = staleStoryVideos,
        )
    }
}
