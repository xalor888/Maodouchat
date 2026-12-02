package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.domain.messaging.LocationException
import com.maodouchat.domain.messaging.LocationFailure
import com.maodouchat.domain.messaging.LocationFailureKind
import com.maodouchat.domain.messaging.locationFailureKind
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatLocationFailureCopyTest {

    private val fallbackKinds = setOf(LocationFailureKind.UNAVAILABLE, LocationFailureKind.UNKNOWN)

    @Test
    fun rawServerCodeDoesNotBecomeTheLiveLocationBanner() {
        val error = IllegalStateException("secret_chat_disabled")
        val kind = liveLocationFailureKind(error)
        assertEquals(true, kind in fallbackKinds)
    }

    @Test
    fun typedLocationFailuresKeepTheirSpecificCopyKinds() {
        assertEquals(
            LocationFailureKind.PERMISSION_REQUIRED,
            liveLocationFailureKind(LocationException(LocationFailure.PERMISSION_REQUIRED)),
        )
        assertEquals(
            LocationFailureKind.SERVICES_DISABLED,
            liveLocationFailureKind(LocationException(LocationFailure.SERVICES_DISABLED)),
        )
    }

    @Test
    fun typedUnavailableUsesFallbackKind() {
        assertEquals(
            LocationFailureKind.UNAVAILABLE,
            liveLocationFailureKind(LocationException(LocationFailure.UNAVAILABLE)),
        )
        assertEquals(LocationFailureKind.UNKNOWN, locationFailureKind(null))
    }
}
