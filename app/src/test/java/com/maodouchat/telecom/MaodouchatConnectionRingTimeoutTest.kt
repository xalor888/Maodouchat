package com.maodouchat.telecom

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.maodouchat.domain.calls.IncomingCallCoordinator
import com.maodouchat.domain.calls.PendingIncomingCall
import com.maodouchat.core.model.CallType
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * P0-13：MaodouchatConnection 的 35s 振铃自毁定时器必须在应用内接听/结束时取消。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MaodouchatConnectionRingTimeoutTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var connection: MaodouchatConnection

    @Before
    fun setUp() {
        IncomingCallCoordinator.clear()
        connection = MaodouchatConnection(context, "Bob", CALL_ID, false)
        setActiveConnection(connection)
    }

    @After
    fun tearDown() {
        setActiveConnection(null)
        IncomingCallCoordinator.clear()
    }

    @Test
    fun `unanswered ring self-destructs at the 35s boundary`() {
        IncomingCallCoordinator.setPending(pendingCall())

        shadowOf(Looper.getMainLooper()).idleFor(34_999, TimeUnit.MILLISECONDS)
        assertFalse("34.999s 时不得提前结束", shadowOf(connection).isDestroyed)
        assertNotNull(IncomingCallCoordinator.peekPending())

        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.MILLISECONDS)
        assertTrue("到 35s 必须自毁", shadowOf(connection).isDestroyed)
        assertNull("超时自毁必须清 pending", IncomingCallCoordinator.peekPending())
    }

    @Test
    fun `finishConnection removes the pending ring timer`() {
        IncomingCallCoordinator.setPending(pendingCall())

        MaodouchatConnectionService.finishConnection(CALL_ID)
        shadowOf(Looper.getMainLooper()).idleFor(35, TimeUnit.SECONDS)

        assertNotNull(
            "finishConnection 后 35s 定时器必须被移除，不能再清 pending",
            IncomingCallCoordinator.peekPending(),
        )
    }

    @Test
    fun `in-app answer removes the pending ring timer`() {
        IncomingCallCoordinator.setPending(pendingCall())

        connection.markAnswered()
        shadowOf(Looper.getMainLooper()).idleFor(35, TimeUnit.SECONDS)

        assertFalse("应用内接听后 35 秒不得自毁挂断", shadowOf(connection).isDestroyed)
        assertNotNull(IncomingCallCoordinator.peekPending())
    }

    private fun pendingCall() = PendingIncomingCall(
        contactId = "u1",
        contactName = "Bob",
        callType = CallType.AUDIO,
        offerSdp = "v=0\r\n",
        callId = CALL_ID,
    )

    private fun setActiveConnection(target: MaodouchatConnection?) {
        val field = MaodouchatConnectionService::class.java.declaredFields
            .firstOrNull { it.name == "activeConnection" }
            ?: error("activeConnection field not found")
        field.isAccessible = true
        field.set(null, target)
    }

    private companion object {
        const val CALL_ID = "call-p0-13"
    }
}
