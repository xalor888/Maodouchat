package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AttachmentSendAfterUploadPolicyTest {

    @Test
    fun attachmentSendAfterUploadRetryable() {
        assertTrue(
            AttachmentSendAfterUploadPolicy.isRetryable(
                NoRecipientDevicesException(),
            ),
        )
        assertTrue(AttachmentSendAfterUploadPolicy.isRetryable(IOException()))
        assertFalse(
            AttachmentSendAfterUploadPolicy.isRetryable(RuntimeException("boom")),
        )
        assertFalse(
            AttachmentSendAfterUploadPolicy.isAttachmentNotReadyConflict(null),
        )
        assertFalse(
            AttachmentSendAfterUploadPolicy.isAlreadyAcceptedDuplicate(null),
        )
    }

    @Test
    fun authenticationAndTimeoutFailuresAfterUploadAreRetryable() {
        listOf(401, 408).forEach { status ->
            assertTrue(
                AttachmentSendAfterUploadPolicy.isRetryable(
                    ApiException(kind = ApiFailureKind.HTTP, statusCode = status),
                ),
                "HTTP $status 是暂时性失败，附件不能停在 READY + SENDING 的成功假象里",
            )
        }
    }
}
