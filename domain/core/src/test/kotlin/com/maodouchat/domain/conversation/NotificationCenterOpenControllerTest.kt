package com.maodouchat.domain.conversation

import com.maodouchat.core.model.NotificationCenterItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NotificationCenterOpenControllerTest {

    private class Recorder {
        val clearedMessages = mutableListOf<String>()
        val clearedMissedCalls = mutableListOf<String>()
        val clearedAiReminders = mutableListOf<String>()
        val clearedPostInteractions = mutableListOf<String>()
        val markedPostsRead = mutableListOf<String>()
        var missedCallsEmits = 0
        var contactsEmits = 0

        fun controller(
            hasSessionToken: Boolean = true,
        ) = NotificationCenterOpenController(
            hasSessionToken = { hasSessionToken },
            clearMessageTray = { clearedMessages += it },
            clearMissedCallTray = { clearedMissedCalls += it },
            clearAiTaskReminders = { clearedAiReminders += it },
            clearPostInteractionTray = { clearedPostInteractions += it },
            markPostInteractionsRead = { markedPostsRead += it },
            emitOpenMissedCalls = { missedCallsEmits += 1 },
            emitOpenContacts = { contactsEmits += 1 },
        )

        /** 托盘清理/标记已读全部未发生（不检查 emit 计数，有的用例就该 emit）。 */
        fun assertNoTraySideEffects() {
            assertTrue(clearedMessages.isEmpty())
            assertTrue(clearedMissedCalls.isEmpty())
            assertTrue(clearedAiReminders.isEmpty())
            assertTrue(clearedPostInteractions.isEmpty())
            assertTrue(markedPostsRead.isEmpty())
        }

        fun assertNoSideEffects() {
            assertNoTraySideEffects()
            assertEquals(0, missedCallsEmits)
            assertEquals(0, contactsEmits)
        }
    }

    private fun item(
        type: String,
        deeplink: String? = null,
        extra: Map<String, String> = emptyMap(),
    ) = NotificationCenterItem(
        id = "n1",
        type = type,
        mergeKey = "k1",
        title = "t",
        deeplink = deeplink,
        extra = extra,
    )

    @Test
    fun loggedOutSendsUserToLoginWithoutSideEffects() {
        val rec = Recorder()
        val outcome = rec.controller(hasSessionToken = false).onOpenItem(item("MESSAGE"))
        assertEquals(NotificationCenterOpenOutcome.GoLogin, outcome)
        rec.assertNoSideEffects()
    }

    @Test
    fun messageRowOpensChatAndClearsItsTray() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("MESSAGE", extra = mapOf("chatId" to "c-1")))
        assertEquals("chat_detail/c-1", (outcome as NotificationCenterOpenOutcome.Navigate).route)
        assertEquals(listOf("c-1"), rec.clearedMessages)
    }

    @Test
    fun messageRowCarriesMessageIdIntoTheChatRoute() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(
            item("MESSAGE", extra = mapOf("chatId" to "c-1", "messageId" to "m-9")),
        )
        assertEquals("chat_detail/c-1?messageId=m-9", (outcome as NotificationCenterOpenOutcome.Navigate).route)
        assertEquals(listOf("c-1"), rec.clearedMessages)
    }

    @Test
    fun messageRowWithoutChatIdDoesNothing() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("MESSAGE"))
        assertEquals(NotificationCenterOpenOutcome.None, outcome)
        rec.assertNoSideEffects()
    }

    @Test
    fun messageRowWithBlankChatIdDoesNothing() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("MESSAGE", extra = mapOf("chatId" to "   ")))
        assertEquals(NotificationCenterOpenOutcome.None, outcome)
        rec.assertNoSideEffects()
    }

    @Test
    fun emptyDeeplinkDoesNothing() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("MESSAGE", deeplink = "", extra = mapOf("chatId" to "c-1")))
        assertEquals(NotificationCenterOpenOutcome.None, outcome)
        rec.assertNoSideEffects()
    }

    @Test
    fun missedCallRowClearsTrayByCallIdAndOpensInbox() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("MISSED_CALL", extra = mapOf("callId" to "call-1")))
        assertEquals(NotificationCenterOpenOutcome.PopBackStack, outcome)
        assertEquals(listOf("call-1"), rec.clearedMissedCalls)
        assertEquals(1, rec.missedCallsEmits)
    }

    @Test
    fun missedCallRowWithoutCallIdStillOpensInbox() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("MISSED_CALL"))
        assertEquals(NotificationCenterOpenOutcome.PopBackStack, outcome)
        assertTrue(rec.clearedMissedCalls.isEmpty())
        assertEquals(1, rec.missedCallsEmits)
    }

    @Test
    fun friendRequestRowOpensContacts() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("FRIEND_REQUEST"))
        assertEquals(NotificationCenterOpenOutcome.PopBackStack, outcome)
        assertEquals(1, rec.contactsEmits)
        rec.assertNoTraySideEffects()
    }

    @Test
    fun chatDeeplinkOpensChatAndClearsItsTray() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("MESSAGE", deeplink = "maodouchat:chat:c-9"))
        assertEquals("chat_detail/c-9", (outcome as NotificationCenterOpenOutcome.Navigate).route)
        assertEquals(listOf("c-9"), rec.clearedMessages)
    }

    @Test
    fun chatDeeplinkAlsoCarriesMessageIdFromExtra() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(
            item(
                "MESSAGE",
                deeplink = "maodouchat:chat:c-9",
                extra = mapOf("chatId" to "c-9", "messageId" to "m-9"),
            ),
        )
        assertEquals("chat_detail/c-9?messageId=m-9", (outcome as NotificationCenterOpenOutcome.Navigate).route)
        assertEquals(listOf("c-9"), rec.clearedMessages)
    }

    @Test
    fun blankMessageIdKeepsThePlainChatRoute() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(
            item("MESSAGE", extra = mapOf("chatId" to "c-1", "messageId" to "   ")),
        )
        assertEquals("chat_detail/c-1", (outcome as NotificationCenterOpenOutcome.Navigate).route)
    }

    @Test
    fun messageRowCarriesTopicIdWithAndWithoutDeeplink() {
        val rec = Recorder()
        val noDeeplink = rec.controller().onOpenItem(
            item("MESSAGE", extra = mapOf("chatId" to "c-1", "messageId" to "m-9", "topicId" to "t-2")),
        )
        assertEquals("chat_detail/c-1?messageId=m-9&topicId=t-2", (noDeeplink as NotificationCenterOpenOutcome.Navigate).route)

        val withDeeplink = rec.controller().onOpenItem(
            item(
                "MESSAGE",
                deeplink = "maodouchat:chat:c-9",
                extra = mapOf("chatId" to "c-9", "messageId" to "m-9", "topicId" to "t-7"),
            ),
        )
        assertEquals("chat_detail/c-9?messageId=m-9&topicId=t-7", (withDeeplink as NotificationCenterOpenOutcome.Navigate).route)

        val topicOnly = rec.controller().onOpenItem(
            item("MESSAGE", deeplink = "maodouchat:chat:c-9", extra = mapOf("chatId" to "c-9", "topicId" to "t-7")),
        )
        assertEquals("chat_detail/c-9?topicId=t-7", (topicOnly as NotificationCenterOpenOutcome.Navigate).route)
    }

    @Test
    fun malformedOrBlankTopicIdIsDroppedWithoutBreakingChatOpen() {
        val rec = Recorder()
        val malformed = rec.controller().onOpenItem(
            item(
                "MESSAGE",
                deeplink = "maodouchat:chat:c-9",
                extra = mapOf("chatId" to "c-9", "messageId" to "m-9", "topicId" to "t-1/evil#frag"),
            ),
        )
        assertEquals("chat_detail/c-9?messageId=m-9", (malformed as NotificationCenterOpenOutcome.Navigate).route)

        val blank = rec.controller().onOpenItem(
            item("MESSAGE", extra = mapOf("chatId" to "c-1", "topicId" to "   ")),
        )
        assertEquals("chat_detail/c-1", (blank as NotificationCenterOpenOutcome.Navigate).route)
    }

    @Test
    fun aiTasksDeeplinkClearsRemindersAndOpensTasks() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("AI_TASK", deeplink = "maodouchat:ai_tasks:c-7"))
        assertEquals("ai_tasks/c-7", (outcome as NotificationCenterOpenOutcome.Navigate).route)
        assertEquals(listOf("c-7"), rec.clearedAiReminders)
    }

    @Test
    fun postDeeplinkClearsTrayAndMarksInteractionsRead() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("POST_INTERACTION", deeplink = "maodouchat:post:p-3"))
        assertEquals("post/p-3?comment=", (outcome as NotificationCenterOpenOutcome.Navigate).route)
        assertEquals(listOf("p-3"), rec.clearedPostInteractions)
        assertEquals(listOf("p-3"), rec.markedPostsRead)
    }

    @Test
    fun missedCallsTabDeeplinkOpensInbox() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(
            item("MISSED_CALL", deeplink = "maodouchat:missed_calls", extra = mapOf("callId" to "call-2")),
        )
        assertEquals(NotificationCenterOpenOutcome.PopBackStack, outcome)
        assertEquals(listOf("call-2"), rec.clearedMissedCalls)
        assertEquals(1, rec.missedCallsEmits)
    }

    @Test
    fun contactsTabDeeplinkOpensContacts() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("FRIEND_REQUEST", deeplink = "maodouchat:contacts"))
        assertEquals(NotificationCenterOpenOutcome.PopBackStack, outcome)
        assertEquals(1, rec.contactsEmits)
    }

    @Test
    fun groupInvitesTabDeeplinkOpensGroupInvitesInContacts() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("GROUP_INVITE", deeplink = "maodouchat:group_invites"))
        assertEquals(NotificationCenterOpenOutcome.PopBackStack, outcome)
        assertEquals(1, rec.contactsEmits)
        rec.assertNoTraySideEffects()
    }

    @Test
    fun groupInviteRowWithoutDeeplinkOpensGroupInvitesInContacts() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("GROUP_INVITE"))
        assertEquals(NotificationCenterOpenOutcome.PopBackStack, outcome)
        assertEquals(1, rec.contactsEmits)
        rec.assertNoTraySideEffects()
    }

    @Test
    fun groupInviteRowWithBlankDeeplinkOpensGroupInvitesInContacts() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("GROUP_INVITE", deeplink = "   "))
        assertEquals(NotificationCenterOpenOutcome.PopBackStack, outcome)
        assertEquals(1, rec.contactsEmits)
        rec.assertNoTraySideEffects()
    }

    @Test
    fun unknownTypeWithoutDeeplinkStillDoesNothing() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("SECURITY"))
        assertEquals(NotificationCenterOpenOutcome.None, outcome)
        rec.assertNoSideEffects()
    }

    @Test
    fun unparsableDeeplinkDoesNothing() {
        val rec = Recorder()
        val outcome = rec.controller().onOpenItem(item("MESSAGE", deeplink = "https://example.com/x"))
        assertEquals(NotificationCenterOpenOutcome.None, outcome)
        rec.assertNoSideEffects()
    }
}
