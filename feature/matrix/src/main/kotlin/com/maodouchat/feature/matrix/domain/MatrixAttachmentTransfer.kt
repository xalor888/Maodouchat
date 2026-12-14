package com.maodouchat.feature.matrix.domain

sealed interface MatrixUploadResult {
    data object Uploaded : MatrixUploadResult
    data class Rejected(val reason: String) : MatrixUploadResult
    data class Failed(val reason: String) : MatrixUploadResult
}

sealed interface MatrixDownloadResult {
    data class Downloaded(val bytes: ByteArray) : MatrixDownloadResult
    data object Empty : MatrixDownloadResult
    data object TooLarge : MatrixDownloadResult
    data class Failed(val reason: String) : MatrixDownloadResult
}

/**
 * Upload/download orchestration used by the ViewModel. The actual SDK calls are
 * injected, so the limit checks and failure states are covered by JVM tests
 * while production still goes through the Rust client.
 */
class MatrixAttachmentTransfer(
    private val uploader: suspend (roomId: String, attachment: MatrixAttachment) -> MatrixSdkResult<Unit>,
    private val downloader: suspend (url: String) -> ByteArray?,
) {

    suspend fun upload(roomId: String, attachment: MatrixAttachment): MatrixUploadResult {
        val validation = MatrixAttachmentPolicy.validate(
            fileName = attachment.fileName,
            mimeType = attachment.mimeType,
            size = attachment.size,
            kind = attachment.kind,
        )
        if (validation !is MatrixAttachmentValidation.Valid) {
            return MatrixUploadResult.Rejected(
                MatrixAttachmentPolicy.errorMessage(validation) ?: "附件不可用",
            )
        }
        return when (val result = uploader(roomId, attachment)) {
            is MatrixSdkResult.Success -> MatrixUploadResult.Uploaded
            is MatrixSdkResult.Failure -> MatrixUploadResult.Failed(result.reason)
        }
    }

    suspend fun download(url: String, maxBytes: Int = MAX_DOWNLOAD_BYTES): MatrixDownloadResult {
        val bytes = downloader(url) ?: return MatrixDownloadResult.Failed("下载失败")
        if (bytes.isEmpty()) return MatrixDownloadResult.Empty
        if (bytes.size > maxBytes) return MatrixDownloadResult.TooLarge
        return MatrixDownloadResult.Downloaded(bytes)
    }

    companion object {
        const val MAX_DOWNLOAD_BYTES: Int = 100 * 1024 * 1024
    }
}
