package com.maodouchat.domain.messaging

// 原 app 侧 Kind：:core:model 已有 QrScanFeedbackModels.Kind，改名避让。
enum class AttachmentErrorKind {
    TOO_LARGE,
    STORAGE_QUOTA_EXCEEDED,
    RATE_LIMITED,
    NOT_READY,
    INVALID_REFERENCE,
    INTEGRITY_FAILED,
    CONTENT_MISMATCH,
    FALLBACK
}
