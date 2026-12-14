package com.maodouchat.contacts.sync

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.realtime.RealtimeDomainEvent
import com.maodouchat.data.local.dao.UserDao
import com.maodouchat.domain.messaging.SessionSnapshot
import com.maodouchat.session.CurrentSession
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * P0-16：实时事件门禁必须读实时会话，不能拿事件携带的期望账号冒充实时账号。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ContactsRealtimeSyncGatewaysTest {

    private var previousOverride: (() -> SessionSnapshot)? = null
    private val visibilityWrites = mutableListOf<String>()
    private val userDao = mockk<UserDao>()

    @Before
    fun setUp() {
        previousOverride = CurrentSession.override
        coEvery {
            userDao.applyRealtimeVisibility(any(), any(), any(), any(), any())
        } coAnswers {
            visibilityWrites += firstArg<String>()
        }
    }

    @After
    fun tearDown() {
        CurrentSession.override = previousOverride
    }

    @Test
    fun switchedAccount_dropsStaleRealtimePresence() = runBlocking {
        CurrentSession.override = { SessionSnapshot("token-alice", "alice") }
        val coordinator = createAndroidContactsRealtimeSyncCoordinator(
            ApplicationProvider.getApplicationContext(),
            userDao,
        )

        // 事件属于 alice；处理前账号已切到 bob。
        CurrentSession.override = { SessionSnapshot("token-bob", "bob") }
        coordinator.handleEvent(
            RealtimeDomainEvent.Presence(userId = "bob", isOnline = true),
            expectedOwnerUserId = "alice",
            currentToken = "token-alice",
        )

        assertEquals("切号后旧账号事件不得写库", emptyList<String>(), visibilityWrites)
    }
}
