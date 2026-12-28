package com.maodouchat.notification

import android.content.Context
import android.content.Intent
import android.net.Uri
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NotificationTopicIntentFlowTest {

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
    fun messageTapIntentCarriesSanitizedTopicIdAndClearsItOnConsume() {
        every { tokenManager.getUserId() } returns "u1"
        every { tokenManager.isLoggedIn() } returns true
        every { tokenManager.getToken() } returns "token"

        val intent = MessageNotificationService.messageTapIntent(
            context = context,
            chatId = "g1",
            messageId = "m9",
            expectedUserId = "u1",
            topicId = "t1",
        )
        assertEquals("t1", intent.getStringExtra(NotificationIntents.EXTRA_OPEN_TOPIC_ID))

        consumer.consume(intent, callingPackage = context.packageName, callingActivityPackage = null)

        val target = targets.singleOrNull() as? NotificationTarget.Chat
        assertNotNull(target)
        assertEquals("g1", target!!.id)
        assertEquals("m9", target.messageId)
        assertEquals("t1", target.topicId)
        assertEquals(AppLinkDestination.ChatDetail("g1", "m9", "t1"), target.toDestination())
        assertEquals("chat_detail/g1?messageId=m9&topicId=t1", target.toDestination().toRoute())
        assertNull(intent.getStringExtra(NotificationIntents.EXTRA_OPEN_TOPIC_ID))
    }

    @Test
    fun malformedTopicIdIsDroppedWithoutBreakingChatOrMessageNavigation() {
        every { tokenManager.getUserId() } returns "u1"
        every { tokenManager.isLoggedIn() } returns true
        every { tokenManager.getToken() } returns "token"

        val builtIntent = MessageNotificationService.messageTapIntent(
            context = context,
            chatId = "g1",
            messageId = "m9",
            expectedUserId = "u1",
            topicId = "t1/evil#frag",
        )
        assertNull(builtIntent.getStringExtra(NotificationIntents.EXTRA_OPEN_TOPIC_ID))

        val incoming = Intent().apply {
            putExtra(NotificationIntents.EXTRA_OPEN_CHAT_ID, "g1")
            putExtra(NotificationIntents.EXTRA_OPEN_MESSAGE_ID, "m9")
            putExtra(NotificationIntents.EXTRA_OPEN_TOPIC_ID, "t1/evil#frag")
            putExtra(NotificationIntents.EXTRA_NOTIFICATION_OWNER_USER_ID, "u1")
        }
        consumer.consume(incoming, callingPackage = context.packageName, callingActivityPackage = null)

        val target = targets.singleOrNull() as? NotificationTarget.Chat
        assertNotNull(target)
        assertEquals("g1", target!!.id)
        assertEquals("m9", target.messageId)
        assertNull(target.topicId)
        assertNull(incoming.getStringExtra(NotificationIntents.EXTRA_OPEN_TOPIC_ID))
    }

    @Test
    fun messageCenterItemIncludesTopicContextAndRedactsTopicTitleWhenHidden() {
        val visible = MessageNotificationService.buildMessageCenterItem(
            chatId = "g1",
            messageId = "m9",
            title = "QA Team · Design",
            subtitle = "Bob",
            preview = "Bob: hi",
            hideDetails = false,
            topicId = "t1",
            topicName = "Design",
        )
        assertEquals("maodouchat:chat:g1", visible.deeplink)
        assertEquals("t1", visible.extra["topicId"])
        assertEquals("Design", visible.extra["topicTitle"])

        val hidden = MessageNotificationService.buildMessageCenterItem(
            chatId = "g1",
            messageId = "m9",
            title = "Maodouchat",
            subtitle = null,
            preview = "Encrypted message",
            hideDetails = true,
            topicId = "t1",
            topicName = "Design",
        )
        assertEquals("t1", hidden.extra["topicId"])
        assertFalse(hidden.extra.containsKey("topicTitle"))
    }

    @Test
    fun chatDeepLinkCarriesTopicIdThroughConsumer() {
        every { tokenManager.getUserId() } returns "u1"
        every { tokenManager.isLoggedIn() } returns true
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("maodouchat://chat/g1?messageId=m9&topicId=t1"))

        consumer.consume(intent, callingPackage = "com.android.chrome", callingActivityPackage = null)

        val target = targets.singleOrNull() as? NotificationTarget.Chat
        assertNotNull(target)
        assertEquals("g1", target!!.id)
        assertEquals("m9", target.messageId)
        assertEquals("t1", target.topicId)
        assertEquals("chat_detail/g1?messageId=m9&topicId=t1", target.toDestination().toRoute())
    }
}
