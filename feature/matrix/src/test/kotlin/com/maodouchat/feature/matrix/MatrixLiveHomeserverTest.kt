package com.maodouchat.feature.matrix

import com.maodouchat.feature.matrix.data.HttpMatrixApi
import com.maodouchat.feature.matrix.domain.MatrixLoginResult
import com.maodouchat.feature.matrix.domain.MatrixSession
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * Opt-in live test against a real homeserver. Disabled unless the harness
 * supplies MATRIX_LIVE_HOMESERVER / USERNAME / PASSWORD, so normal CI never
 * depends on network access or a test account.
 *
 * Run:
 * MATRIX_LIVE_HOMESERVER=http://127.0.0.1:18008 \
 * MATRIX_LIVE_USERNAME=matrixuser MATRIX_LIVE_PASSWORD=... \
 * ./gradlew :feature:matrix:testDebugUnitTest --tests '*MatrixLiveHomeserverTest*'
 */
class MatrixLiveHomeserverTest {

    @Test
    fun `login then initial sync then send text`() = runBlocking {
        val homeserver = System.getenv("MATRIX_LIVE_HOMESERVER")
        val username = System.getenv("MATRIX_LIVE_USERNAME")
        val password = System.getenv("MATRIX_LIVE_PASSWORD")
        assumeTrue(
            "live homeserver env not set",
            !homeserver.isNullOrBlank() && !username.isNullOrBlank() && !password.isNullOrBlank(),
        )

        val api = HttpMatrixApi()
        val login = api.login(homeserver!!, username!!, password!!)
        assertTrue("login failed: $login", login is MatrixLoginResult.Success)
        val session = (login as MatrixLoginResult.Success).session
        assertTrue(session.accessToken.isNotBlank())

        val initial = api.sync(session, since = null)
        assertTrue(initial.nextBatch.isNotBlank())

        // The incremental call must accept the token from the first sync.
        val incremental = api.sync(session, since = initial.nextBatch, timeoutMs = 0)
        assertTrue(incremental.nextBatch.isNotBlank())
        assertEquals(true, incremental.nextBatch.isNotBlank())

        val roomId = initial.rooms.firstOrNull()?.roomId
            ?: System.getenv("MATRIX_LIVE_ROOM_ID")
        assumeTrue("no joined room available for live send test", !roomId.isNullOrBlank())
        val marker = "maodouchat-live-send-${System.currentTimeMillis()}"
        val sent = api.sendTextMessage(session, roomId!!, marker, transactionId = "live-${System.currentTimeMillis()}")
        assertTrue(sent.eventId.isNotBlank())
        val messages = api.fetchMessages(session, roomId)
        assertTrue(
            "sent event ${sent.eventId} not found in room history",
            messages.any { it.eventId == sent.eventId && it.body == marker },
        )
    }
}
