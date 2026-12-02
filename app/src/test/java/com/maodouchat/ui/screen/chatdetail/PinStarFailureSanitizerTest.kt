package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PinStarFailureSanitizerTest {

    @Test
    fun internalServerCodeIsReplacedByNullMessageForLocalizedFallback() {
        val original = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 403,
            serverMessage = "pin_forbidden",
        )
        val sanitized = sanitizePinStarFailure(original)
        assertNull(sanitized.message)
        assertSame(original, sanitized.cause)
    }

    @Test
    fun plainAsciiExceptionMessageIsNotShownToUser() {
        val sanitized = sanitizePinStarFailure(IllegalStateException("boom"))
        assertNull(sanitized.message)
    }

    @Test
    fun humanChineseServerCopyIsKept() {
        val original = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 403,
            serverMessage = "只有管理员可以置顶",
        )
        assertSame(original, sanitizePinStarFailure(original))
    }

    @Test
    fun nullMessageStaysNull() {
        val original = IllegalStateException()
        assertSame(original, sanitizePinStarFailure(original))
    }

    @Test
    fun cancellationIsNeverWrapped() {
        val original = CancellationException("cancelled")
        assertEquals(original, sanitizePinStarFailure(original))
    }
}
