package com.maodouchat.domain.messaging

import com.maodouchat.core.model.AttachmentTransferState

/** 附件传输 worker 动作：持久化传输行在 worker 轮询时的下一步。 */
enum class AttachmentWorkerAction {
    STOP,
    FAIL,
    UPLOAD,
    FINALIZE,
    PROMOTE_AND_FINALIZE,
}

/**
 * 附件传输 worker 决策（纯逻辑）。
 * 输入只有持久化行状态字符串与上传完成标志；未知状态一律 fail-closed。
 */
object AttachmentWorkerPolicy {

    fun hasCompletedUpload(attachmentId: String?, cipherSize: Long, uploadedBytes: Long): Boolean =
        !attachmentId.isNullOrBlank() && cipherSize > 0L && uploadedBytes == cipherSize

    fun canRetryWithoutUpload(state: String, hasCompletedUpload: Boolean): Boolean =
        state in setOf(AttachmentTransferState.FAILED, AttachmentTransferState.PAUSED) && hasCompletedUpload

    fun nextAction(state: String, hasCompletedUpload: Boolean): AttachmentWorkerAction = when (state) {
        AttachmentTransferState.PREPARING, AttachmentTransferState.PAUSED, AttachmentTransferState.SENDING -> AttachmentWorkerAction.STOP
        AttachmentTransferState.READY -> if (hasCompletedUpload) AttachmentWorkerAction.FINALIZE else AttachmentWorkerAction.FAIL
        AttachmentTransferState.FAILED -> if (hasCompletedUpload) AttachmentWorkerAction.PROMOTE_AND_FINALIZE else AttachmentWorkerAction.UPLOAD
        AttachmentTransferState.QUEUED, AttachmentTransferState.UPLOADING -> AttachmentWorkerAction.UPLOAD
        else -> AttachmentWorkerAction.FAIL
    }

    fun shouldScheduleAfterProcessDeath(state: String, hasCompletedUpload: Boolean): Boolean = when (state) {
        AttachmentTransferState.QUEUED, AttachmentTransferState.UPLOADING -> true
        // PREPARING / PAUSED / SENDING：死后不直接排期，reconcile 先释放 stale claim 再由 READY 分支调度。
        AttachmentTransferState.READY, AttachmentTransferState.FAILED -> hasCompletedUpload
        else -> false
    }
}
