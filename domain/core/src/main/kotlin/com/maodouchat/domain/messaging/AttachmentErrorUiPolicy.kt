package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind

/**
 * Map transfer failures to UI string kinds (no Android resources here).
 */
object AttachmentErrorUiPolicy {

    fun classify(error: Throwable): AttachmentErrorKind = when {
        error is ApiException && error.serverCode == "ATTACHMENT_NOT_READY" ->
            AttachmentErrorKind.NOT_READY
        error is ApiException && error.statusCode == 413 ->
            AttachmentErrorKind.TOO_LARGE
        error is ApiException && error.statusCode == 507 ->
            AttachmentErrorKind.STORAGE_QUOTA_EXCEEDED
        error is ApiException && error.statusCode == 429 ->
            AttachmentErrorKind.RATE_LIMITED
        error is AttachmentTooLargeException -> AttachmentErrorKind.TOO_LARGE
        error is AttachmentCryptoException && error.failure == AttachmentCryptoFailure.TOO_LARGE ->
            AttachmentErrorKind.TOO_LARGE
        error is AttachmentReferenceInvalidException ||
            error is AttachmentCryptoException && error.failure == AttachmentCryptoFailure.INVALID_REFERENCE ->
            AttachmentErrorKind.INVALID_REFERENCE
        error is AttachmentCryptoException && error.failure == AttachmentCryptoFailure.INTEGRITY_FAILED ->
            AttachmentErrorKind.INTEGRITY_FAILED
        error is AttachmentCryptoException && error.failure == AttachmentCryptoFailure.UNSUPPORTED_MEDIA_CONTENT ->
            AttachmentErrorKind.CONTENT_MISMATCH
        error is ApiException && error.kind == ApiFailureKind.INVALID_RESPONSE ->
            AttachmentErrorKind.INTEGRITY_FAILED
        else -> AttachmentErrorKind.FALLBACK
    }
}
