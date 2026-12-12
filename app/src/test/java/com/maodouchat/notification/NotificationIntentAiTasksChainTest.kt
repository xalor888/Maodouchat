package com.maodouchat.notification

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.AppLinkDestination
import com.maodouchat.domain.conversation.NotificationTarget
import com.maodouchat.domain.conversation.toDestination
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 提醒点击链路的两段本机测试：
 * 1) `ReminderNotificationService` 产出的 intent 带 AI tasks chatId 与 taskId；
 * 2) `NotificationIntentConsumer` 把该 extra 映射成 `NotificationTarget.AiTasks`，
 *    并沿用严格 chatId 清洗（`maodouchat:ai_tasks:<bad>` 不得导航）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NotificationIntentAiTasksChainTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val tokenManager = mockk<TokenManager>(relaxed = true)
    private val targets = mutableListOf<NotificationTarget?>()

    private val consumer = NotificationIntentConsumer(
        appContext = context,
        packageName = context.packageName,
        tokenManager = tokenManager,
        setTarget = { targets += it },
        applyCallLockScreenFlags = {},
    )

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun reminderTapIntentCarriesAiTasksChatIdOwnerAndTaskUri() {
        val intent = ReminderNotificationService.aiTaskTapIntent(
            context = context,
            taskId = "t-1",
            chatId = "c9",
            expectedUserId = "u1",
        )

        assertEquals("c9", intent.getStringExtra(NotificationIntents.EXTRA_OPEN_AI_TASKS_CHAT_ID))
        assertEquals(
            "u1",
            intent.getStringExtra(NotificationIntents.EXTRA_NOTIFICATION_OWNER_USER_ID),
        )
        assertNotNull("点击 intent 必须带 taskId 的 data URI，供同任务通知去重", intent.data)
        assertTrue(
            "data URI 必须包含 taskId",
            intent.data.toString().contains("t-1"),
        )
    }

    @Test
    fun consumerMapsAiTasksExtraToNavigationTarget() {
        every { tokenManager.getUserId() } returns "u1"
        every { tokenManager.isLoggedIn() } returns true
        every { tokenManager.getToken() } returns "token"
        val intent = Intent().apply {
            putExtra(NotificationIntents.EXTRA_OPEN_AI_TASKS_CHAT_ID, "c9")
            putExtra(NotificationIntents.EXTRA_NOTIFICATION_OWNER_USER_ID, "u1")
        }

        consumer.consume(intent, callingPackage = context.packageName, callingActivityPackage = null)

        val target = targets.singleOrNull() as? NotificationTarget.AiTasks
        assertNotNull(target)
        assertEquals("c9", target!!.chatId)
        assertEquals("u1", target.ownerUserId)
        assertEquals(AppLinkDestination.AiTasksChat("c9"), target.toDestination())
        assertEquals("ai_tasks/c9", target.toDestination().toRoute())
        assertNull("消费后必须清掉 AI tasks extra", intent.getStringExtra(NotificationIntents.EXTRA_OPEN_AI_TASKS_CHAT_ID))
    }

    @Test
    fun pathologicalAiTasksChatIdIsRejectedBeforeNavigation() {
        every { tokenManager.getUserId() } returns "u1"
        every { tokenManager.isLoggedIn() } returns true
        every { tokenManager.getToken() } returns "token"
        val intent = Intent().apply {
            putExtra(NotificationIntents.EXTRA_OPEN_AI_TASKS_CHAT_ID, "bad/chat#frag")
            putExtra(NotificationIntents.EXTRA_NOTIFICATION_OWNER_USER_ID, "u1")
        }

        consumer.consume(intent, callingPackage = context.packageName, callingActivityPackage = null)

        assertEquals(listOf<NotificationTarget?>(null), targets)
        assertNull(intent.getStringExtra(NotificationIntents.EXTRA_OPEN_AI_TASKS_CHAT_ID))
    }
}
