package com.maodouchat.server.plugins

import com.maodouchat.server.repository.UploadKeyPackageResult
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SignalKeyUploadRouteResponseTest {

    @Test
    fun revokedSessionMapsTo401SessionRevoked() {
        val (status, body) = UploadKeyPackageResult.SESSION_REVOKED.toUploadFailure()!!

        assertEquals(HttpStatusCode.Unauthorized, status)
        assertEquals("SESSION_REVOKED", body.code)
    }

    @Test
    fun slotMismatchMapsTo409WithTheBoundDeviceId() {
        val (status, body) = UploadKeyPackageResult
            .SessionSlotMismatch(boundDeviceId = 7)
            .toUploadFailure()!!

        assertEquals(HttpStatusCode.Conflict, status)
        assertEquals("DEVICE_SESSION_SLOT_MISMATCH", body.code)
        assertEquals(7, body.boundDeviceId)
    }

    @Test
    fun successfulUploadHasNoFailureResponse() {
        assertNull(UploadKeyPackageResult.UPLOADED.toUploadFailure())
    }
}
