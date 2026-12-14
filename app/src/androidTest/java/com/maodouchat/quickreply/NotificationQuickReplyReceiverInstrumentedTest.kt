package com.maodouchat.quickreply

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.MaodouchatApp
import com.maodouchat.R
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.network.ApiService
import com.maodouchat.network.TokenManager
import com.maodouchat.notification.MessageNotificationService
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P0-14 回归：API 34+ 通知栏「回复」动作必须能穿过 Receiver 的发送者校验并落库。
 *
 * 用例走生产通知构造与生产 PendingIntent/RemoteInput：从 [MessageNotificationService] 挂出的
 * 通知里取出 action，用系统同款 fill-in Intent 触发。API 34+ 本应用 PendingIntent 的
 * `getSentFromUid()` 是 INVALID_UID(-1)，修复前 Receiver 直接丢弃，消息不会入库。
 */
@RunWith(AndroidJUnit4::class)
class NotificationQuickReplyReceiverInstrumentedTest {

    companion object {
        private const val TAG = "P014QuickReply"
        private const val OWNER = "u-p014-owner"
        private const val CHAT_ID = "chat-p014-quickreply"
        private const val NOTIFY_ID = 0
    }

    private val replyText = "p014-quick-reply-${System.currentTimeMillis()}"
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext
    private val app: MaodouchatApp get() = context.applicationContext as MaodouchatApp
    private val tokenManager: TokenManager get() = TokenManager.getInstance(context)
    private val notificationManager: NotificationManager
        get() = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    @Before
    fun setUp() {
        ApiService.clearSessionTokens()
        tokenManager.clear()
        grantNotificationPermission()
        cleanup()
        seedLoggedIn()
        QuickReplyPolicy.setEnabled(context, true)
        runBlocking {
            app.database.chatDao().insertChats(
                listOf(
                    ChatEntity(
                        id = CHAT_ID,
                        lastMessage = "incoming",
                        lastMessageTime = System.currentTimeMillis(),
                        unreadCount = 1,
                        markedUnread = true,
                        participantIds = "$OWNER,u-p014-peer",
                    )
                )
            )
        }
    }

    @After
    fun tearDown() {
        cleanup()
        ApiService.clearSessionTokens()
        tokenManager.clear()
    }

    @Test
    fun notificationReplyActionPersistsQuickReply() {
        runBlocking {
            MessageNotificationService.showMessage(
                context = context,
                chatId = CHAT_ID,
                senderName = "P014 Sender",
                preview = "please reply",
                messageId = "m-p014-incoming",
                expectedUserId = OWNER,
                isGroup = false,
            )
        }

        val notification = awaitMessageNotification()
        assertNotNull("生产通知必须挂出（tag=maodouchat_<chatId>, id=0）", notification)
        val replyAction = notification!!.actions
            ?.firstOrNull { it.remoteInputs?.isNotEmpty() == true }
        assertNotNull("通知栏必须带 RemoteInput 回复动作", replyAction)

        val results = Bundle().apply {
            putCharSequence(NotificationQuickReplyReceiver.KEY_TEXT_REPLY, replyText)
        }
        val fillInIntent = Intent()
        android.app.RemoteInput.addResultsToIntent(replyAction!!.remoteInputs, fillInIntent, results)
        Log.i(TAG, "sending notification reply action for $CHAT_ID")
        replyAction.actionIntent.send(context, 0, fillInIntent)

        var persisted = emptyList<String>()
        val persistedOk = awaitUntil(10_000) {
            persisted = runBlocking {
                app.database.messageDao().getRecentMessages(CHAT_ID, 20).map { it.content }
            }
            persisted.contains(replyText)
        }
        assertTrue("通知栏回复必须落库；实际消息=$persisted", persistedOk)
        Log.i(TAG, "persisted quick reply: $persisted")
        val stored = runBlocking {
            app.database.messageDao().getRecentMessages(CHAT_ID, 20)
                .firstOrNull { it.content == replyText }
        }
        assertNotNull("落库消息必须可读回", stored)
        assertEquals(OWNER, stored!!.senderId)
        assertEquals(CHAT_ID, stored.chatId)
        assertTrue(
            "回复成功后该通知槽位应被取消",
            awaitUntil { findMessageNotification() == null },
        )
    }

    @Test
    fun notificationMarkReadActionCancelsNotification() {
        runBlocking {
            MessageNotificationService.showMessage(
                context = context,
                chatId = CHAT_ID,
                senderName = "P014 Sender",
                preview = "mark me read",
                messageId = "m-p014-unread",
                expectedUserId = OWNER,
                isGroup = false,
            )
        }

        val notification = awaitMessageNotification()
        assertNotNull("生产通知必须挂出", notification)
        val markReadAction = notification!!.actions
            ?.firstOrNull { it.title == context.getString(R.string.chat_mark_read) }
        assertNotNull("通知栏必须带「标为已读」动作", markReadAction)
        markReadAction!!.actionIntent.send()

        assertTrue(
            "「标为已读」必须走完协调器（写库并取消该通知槽位）",
            awaitUntil {
                val markedUnread = runBlocking {
                    app.database.chatDao().getChatById(CHAT_ID)?.markedUnread
                }
                markedUnread == false && findMessageNotification() == null
            },
        )
        Log.i(TAG, "mark read action completed for $CHAT_ID")
    }

    private fun awaitMessageNotification(timeoutMs: Long = 5_000): Notification? {
        var found: Notification? = null
        awaitUntil(timeoutMs) {
            found = findMessageNotification()
            found != null
        }
        return found
    }

    private fun findMessageNotification(): Notification? =
        notificationManager.activeNotifications
            .firstOrNull { it.tag == "maodouchat_$CHAT_ID" && it.id == NOTIFY_ID }
            ?.notification

    private fun seedLoggedIn() {
        val now = System.currentTimeMillis()
        val saved = tokenManager.saveAuthSession(
            token = "p014-token",
            refreshToken = "p014-refresh",
            userId = OWNER,
            accessTokenExpiresAt = now + 3_600_000L,
            refreshTokenExpiresAt = now + 30L * 24 * 3_600_000L,
        )
        check(saved) { "测试前置失败：会话未写入 TokenManager" }
    }

    private fun grantNotificationPermission() {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val granted = runCatching {
            instrumentation.uiAutomation.grantRuntimePermission(
                context.packageName,
                Manifest.permission.POST_NOTIFICATIONS,
            )
        }.isSuccess
        assertTrue("测试前置：授予 POST_NOTIFICATIONS 失败", granted)
    }

    private fun cleanup() {
        MessageNotificationService.cancelMessage(context, CHAT_ID)
        NotificationManagerCompat.from(context).cancel("maodouchat_$CHAT_ID", NOTIFY_ID)
        runBlocking {
            app.database.chatDao().deleteChatById(CHAT_ID)
        }
    }

    private fun awaitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(50)
        }
        return condition()
    }
}
