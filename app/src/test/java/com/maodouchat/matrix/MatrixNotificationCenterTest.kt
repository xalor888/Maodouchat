package com.maodouchat.matrix

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.feature.matrix.domain.MatrixIncomingMessage
import com.maodouchat.feature.matrix.domain.MatrixMessageKind
import com.maodouchat.feature.matrix.domain.MatrixRuntimeHooks
import com.maodouchat.network.TokenManager
import com.maodouchat.notification.NotificationInfrastructure
import com.maodouchat.notification.NotificationPreferences
import com.maodouchat.ui.matrix.MatrixNotificationCenter
import com.maodouchat.util.RuntimeFlags
import com.maodouchat.feature.matrix.R as MatrixR
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Phase 3 通知设置对标的自证：Matrix 投递的通知必须与主应用走同一套偏好判定，
 * 而不是只读自己那一半开关。
 *
 * 断言的是**真的被投出去的那条通知**（渠道、正文脱敏、静音），不是策略函数本身。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MatrixNotificationCenterTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(any()) } returns mockk(relaxed = true) {
            every { getUserId() } returns "matrix-user"
        }
        MatrixRuntimeHooks.appForeground = false
        MatrixRuntimeHooks.openRoomId = null
        NotificationPreferences.save(
            context = app,
            enableNotifications = true,
            soundEnabled = true,
            previewEnabled = true,
            ringtoneEnabled = true,
            dndStartHour = 0,
            dndEndHour = 0,
            taskRemindersEnabled = true,
            dndEnabled = false,
            dndStartMinute = 0,
            dndEndMinute = 0,
        )
        RuntimeFlags.setEnabled(app, RuntimeFlags.NOTIFICATION_SOUND, true)
        RuntimeFlags.setEnabled(app, RuntimeFlags.NOTIFICATION_PREVIEW, true)
        RuntimeFlags.setEnabled(app, RuntimeFlags.APP_LOCK, false)
        // 合并计数与已投递集合是模块级状态，跨用例必须清掉，否则计数会串味。
        MatrixNotificationCenter.clearRoom(app, ROOM_ID)
    }

    @After
    fun tearDown() {
        MatrixRuntimeHooks.appForeground = false
        MatrixRuntimeHooks.openRoomId = null
        unmockkObject(TokenManager.Companion)
    }

    @Test
    fun `posted notification uses the app wide messages channel and the real preview`() {
        MatrixNotificationCenter.post(app, event(eventId = "\$n1"))

        val posted = postedNotifications().single()
        assertEquals(NotificationInfrastructure.CHANNEL_MESSAGES, posted.channelId)
        assertEquals("Beta Room", posted.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Alice: hello", posted.extras.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun `app lock hides the preview like the main app does`() {
        RuntimeFlags.setEnabled(app, RuntimeFlags.APP_LOCK, true)
        app.getSharedPreferences("app_lock", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("enabled:matrix-user", true)
            .commit()

        MatrixNotificationCenter.post(app, event(eventId = "\$n2"))

        val posted = postedNotifications().single()
        assertEquals("Beta Room", posted.extras.getString(Notification.EXTRA_TITLE))
        val mutedBody = app.getString(MatrixR.string.matrix_notification_muted_body)
        assertTrue(
            "App 锁开启时正文必须脱敏，实际为 ${posted.extras.getString(Notification.EXTRA_TEXT)}",
            mutedBody == posted.extras.getString(Notification.EXTRA_TEXT),
        )
    }

    @Test
    fun `server side notification sound flag silences the tray tone`() {
        RuntimeFlags.setEnabled(app, RuntimeFlags.NOTIFICATION_SOUND, false)

        MatrixNotificationCenter.post(app, event(eventId = "\$n3"))

        val posted = postedNotifications().single()
        // NotificationCompat 的 setSilent(true) 会把分组提醒行为压成「仅子通知」，
        // 这是可观测且不依赖系统铃声实现的静音证据。
        assertEquals(
            "服务端关掉通知声音后必须静音",
            Notification.GROUP_ALERT_SUMMARY,
            posted.groupAlertBehavior,
        )
    }

    @Test
    fun `global notification switch drops the delivery entirely`() {
        NotificationPreferences.save(
            context = app,
            enableNotifications = false,
            soundEnabled = true,
            previewEnabled = true,
            ringtoneEnabled = true,
            dndStartHour = 0,
            dndEndHour = 0,
            taskRemindersEnabled = true,
            dndEnabled = false,
            dndStartMinute = 0,
            dndEndMinute = 0,
        )

        MatrixNotificationCenter.post(app, event(eventId = "\$n4"))

        assertTrue("全局关闭后不应投递任何通知", postedNotifications().isEmpty())
    }

    private fun postedNotifications(): List<Notification> =
        Shadows.shadowOf(app.getSystemService(NotificationManager::class.java))
            .allNotifications

    private val ROOM_ID = "!beta:mdmatrix.local"

    private fun event(eventId: String) = MatrixIncomingMessage(
        eventId = eventId,
        roomId = ROOM_ID,
        roomName = "Beta Room",
        senderId = "@e2e_alice:mdmatrix.local",
        senderName = "Alice",
        body = "hello",
        kind = MatrixMessageKind.TEXT,
        timestamp = 1_700_000_000_000,
        isOwn = false,
        isMuted = false,
        isEncryptedRoom = true,
    )
}
