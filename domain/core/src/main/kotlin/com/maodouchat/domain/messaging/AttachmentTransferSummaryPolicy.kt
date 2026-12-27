package com.maodouchat.domain.messaging

import com.maodouchat.core.model.AttachmentTransferState

// 附件传输统计聚合的输入行：只有 domain 需要的状态字符串与字节数。
data class TransferSummaryRow(
    val state: String,
    val cipherSize: Long,
    val uploadedBytes: Long,
)

// 批量取消时单条传输的处置。
enum class AttachmentTransferCancelAction {
    COUNTED_AS_HANDLED,
    CANCEL,
    SKIP,
}

// 附件传输统计聚合（纯逻辑）：状态计数与批量取消处置。
object AttachmentTransferSummaryPolicy {

    fun summarize(transfers: List<TransferSummaryRow>): Summary = Summary(
        active = transfers.count {
            it.state == AttachmentTransferState.UPLOADING ||
                it.state == AttachmentTransferState.SENDING ||
                it.state == AttachmentTransferState.PREPARING
        },
        queued = transfers.count { it.state == AttachmentTransferState.QUEUED || it.state == AttachmentTransferState.PAUSED },
        failed = transfers.count { it.state == AttachmentTransferState.FAILED },
        completed = transfers.count { it.state == AttachmentTransferState.READY },
        totalBytes = transfers.sumOf { it.cipherSize },
        uploadedBytes = transfers.sumOf { it.uploadedBytes },
    )

    fun cancelAction(state: String): AttachmentTransferCancelAction = when (state) {
        // finalize 在途：不中断，但批量取消语义视为已处理，由 complete() 幂等收尾。
        AttachmentTransferState.SENDING -> AttachmentTransferCancelAction.COUNTED_AS_HANDLED
        AttachmentTransferState.FAILED,
        AttachmentTransferState.PAUSED,
        AttachmentTransferState.UPLOADING,
        AttachmentTransferState.QUEUED,
        AttachmentTransferState.PREPARING,
        ->
            AttachmentTransferCancelAction.CANCEL
        else -> AttachmentTransferCancelAction.SKIP
    }
}
