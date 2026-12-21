package com.maodouchat.feature.matrix.domain

sealed interface MatrixAttachmentValidation {
    data object Valid : MatrixAttachmentValidation
    data class TooLarge(val size: Long, val limit: Long) : MatrixAttachmentValidation
    data object Empty : MatrixAttachmentValidation
    data class UnsupportedImage(val mimeType: String) : MatrixAttachmentValidation
}

/**
 * Client-side guard rails before an upload starts. The homeserver can still
 * reject the upload (`M_TOO_LARGE`); [MatrixAttachmentValidation] makes the
 * common failures predictable and testable without a network.
 */
object MatrixAttachmentPolicy {

    const val MAX_SIZE_BYTES: Long = 50L * 1024 * 1024

    val supportedImageMimeTypes: Set<String> = setOf(
        "image/jpeg",
        "image/png",
        "image/gif",
        "image/webp",
        "image/heic",
        "image/heif",
    )

    fun validate(
        fileName: String,
        mimeType: String,
        size: Long,
        kind: MatrixAttachment.Kind,
    ): MatrixAttachmentValidation {
        if (size <= 0L) return MatrixAttachmentValidation.Empty
        if (size > MAX_SIZE_BYTES) return MatrixAttachmentValidation.TooLarge(size, MAX_SIZE_BYTES)
        if (kind == MatrixAttachment.Kind.IMAGE) {
            val normalized = mimeType.lowercase()
            if (normalized !in supportedImageMimeTypes) {
                return MatrixAttachmentValidation.UnsupportedImage(mimeType)
            }
            if (fileName.isBlank()) return MatrixAttachmentValidation.Empty
        }
        return MatrixAttachmentValidation.Valid
    }

    fun errorMessage(validation: MatrixAttachmentValidation): String? = when (validation) {
        MatrixAttachmentValidation.Valid -> null
        is MatrixAttachmentValidation.TooLarge ->
            "文件过大（${formatBytes(validation.size)}），上限 ${formatBytes(validation.limit)}"
        MatrixAttachmentValidation.Empty -> "文件为空或无法读取"
        is MatrixAttachmentValidation.UnsupportedImage ->
            "不支持的图片格式：${validation.mimeType.ifBlank { "未知" }}"
    }

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format("%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
