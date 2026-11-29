// Fuzz / random-oracle tests for the ChatDetailGateways resId mappings (checklist line
// 931, 235th block). Test-only, zero production changes. Oracles are the hand-written
// enum -> R tables read from the production file; the pinned test nails all 60 entries
// so a swapped resource shows up even if the random draw misses it.
package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatModerationMessage
import com.maodouchat.domain.conversation.ChatReminderMessage
import com.maodouchat.domain.conversation.PinStarMessage
import com.maodouchat.domain.groups.BotGroupActionMessage
import com.maodouchat.domain.messaging.ChatOutgoingHydrationText
import com.maodouchat.domain.messaging.ChatSenderMessage
import com.maodouchat.domain.messaging.ScheduledMessageText
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun pinStarResIdOracle235(key: PinStarMessage): Int = when (key) {
    PinStarMessage.FEATURE_DISABLED_BY_ADMIN -> R.string.feature_disabled_by_admin
    PinStarMessage.SESSION_EXPIRED -> R.string.error_session_expired
    PinStarMessage.PIN_FORBIDDEN -> R.string.chat_pin_forbidden
    PinStarMessage.PIN_LIMIT -> R.string.chat_pin_limit
    PinStarMessage.PIN_SUCCESS -> R.string.chat_pin_success
    PinStarMessage.UNPIN_SUCCESS -> R.string.chat_unpin_success
    PinStarMessage.PIN_FAILED -> R.string.chat_pin_failed
    PinStarMessage.BATCH_PIN_PARTIAL -> R.string.chat_batch_pin_partial
    PinStarMessage.BATCH_UNPIN_PARTIAL -> R.string.chat_batch_unpin_partial
    PinStarMessage.BATCH_PIN_SUCCESS -> R.string.chat_batch_pin_success
    PinStarMessage.BATCH_UNPIN_SUCCESS -> R.string.chat_batch_unpin_success
    PinStarMessage.STARRING_DISABLED -> R.string.message_starring_disabled
    PinStarMessage.SECRET_STAR_BLOCKED -> R.string.secret_star_blocked
    PinStarMessage.STARRED -> R.string.chat_starred_status
    PinStarMessage.UNSTARRED -> R.string.chat_unstarred_status
    PinStarMessage.STAR_FAILED -> R.string.chat_star_failed
}

private fun botGroupActionResIdOracle235(key: BotGroupActionMessage): Int = when (key) {
    BotGroupActionMessage.SESSION_EXPIRED -> R.string.error_session_expired
    BotGroupActionMessage.CONTACTS_LOAD_FAILED -> R.string.contacts_load_failed
    BotGroupActionMessage.GROUP_NAME_LENGTH -> R.string.chat_group_name_length
    BotGroupActionMessage.GROUP_NAME_UPDATED -> R.string.chat_group_name_updated
    BotGroupActionMessage.GROUP_NAME_FAILED -> R.string.chat_group_name_failed
    BotGroupActionMessage.GROUP_MEMBER_ADDED_KEY -> R.string.chat_group_member_added_key
    BotGroupActionMessage.GROUP_MEMBER_REMOVED_KEY -> R.string.chat_group_member_removed_key
    BotGroupActionMessage.GROUP_ADD_FAILED -> R.string.chat_group_add_failed
    BotGroupActionMessage.GROUP_REMOVE_FAILED -> R.string.chat_group_remove_failed
    BotGroupActionMessage.BOT_INVITE_FAILED -> R.string.group_play_bot_invite_failed
    BotGroupActionMessage.BOT_INVITED -> R.string.group_play_bot_invited
    BotGroupActionMessage.GROUP_FALLBACK_NAME -> R.string.chat_group
    BotGroupActionMessage.CHAT_MEMBERS_COUNT -> R.plurals.chat_members_count
}

private fun chatReminderResIdOracle235(key: ChatReminderMessage): Int = when (key) {
    ChatReminderMessage.REMINDER_SCHEDULED -> R.string.message_reminder_scheduled
    ChatReminderMessage.SESSION_EXPIRED -> R.string.error_session_expired
    ChatReminderMessage.SCHEDULE_FAILED -> R.string.schedule_failed
}

private fun scheduledMessageResIdOracle235(key: ScheduledMessageText): Int = when (key) {
    ScheduledMessageText.QUEUED_AT -> R.string.schedule_queued_at
    ScheduledMessageText.CANCELLED -> R.string.schedule_cancelled
    ScheduledMessageText.FAILED -> R.string.schedule_failed
    ScheduledMessageText.SENT_NOW -> R.string.schedule_sent_now
    ScheduledMessageText.CANCELLED_ALL -> R.string.schedule_cancelled_all
    ScheduledMessageText.RESCHEDULED -> R.string.schedule_rescheduled
    ScheduledMessageText.DISABLED -> R.string.scheduled_messages_disabled
    ScheduledMessageText.SESSION_EXPIRED -> R.string.error_session_expired
    ScheduledMessageText.BLOCKED -> R.string.chat_blocked_user_status
    ScheduledMessageText.LIMIT_REACHED -> R.string.schedule_limit_reached
}

private fun chatOutgoingHydrationResIdOracle235(key: ChatOutgoingHydrationText): Int = when (key) {
    ChatOutgoingHydrationText.RECIPIENT_NOT_READY -> R.string.chat_recipient_not_ready
    ChatOutgoingHydrationText.GROUP_NAME -> R.string.chat_group
    ChatOutgoingHydrationText.MEMBERS_COUNT -> R.plurals.chat_members_count
}

private fun chatModerationResIdOracle235(key: ChatModerationMessage): Int = when (key) {
    ChatModerationMessage.FEATURE_DISABLED_BY_ADMIN -> R.string.feature_disabled_by_admin
    ChatModerationMessage.SESSION_EXPIRED -> R.string.error_session_expired
    ChatModerationMessage.CHAT_BLOCKED_USER_STATUS -> R.string.chat_blocked_user_status
    ChatModerationMessage.CHAT_BLOCK_FAILED -> R.string.chat_block_failed
    ChatModerationMessage.CHAT_UNBLOCKED_USER_STATUS -> R.string.chat_unblocked_user_status
    ChatModerationMessage.CHAT_UNBLOCK_FAILED -> R.string.chat_unblock_failed
    ChatModerationMessage.CHAT_REPORT_SUBMITTED -> R.string.chat_report_submitted
    ChatModerationMessage.CHAT_REPORT_FAILED -> R.string.chat_report_failed
}

private fun chatSenderResIdOracle235(key: ChatSenderMessage): Int = when (key) {
    ChatSenderMessage.SECRET_CHAT_FORWARD_BLOCKED -> R.string.secret_chat_forward_blocked
    ChatSenderMessage.NUDGE_DISABLED -> R.string.nudge_disabled
    ChatSenderMessage.CHAT_WS_SEND_FAILED -> R.string.chat_ws_send_failed
    ChatSenderMessage.ERROR_SESSION_EXPIRED -> R.string.error_session_expired
    ChatSenderMessage.CHAT_OTHER_PERSON -> R.string.chat_other_person
    ChatSenderMessage.CHAT_NUDGE_YOU_NUDGED -> R.string.chat_nudge_you_nudged
    ChatSenderMessage.CHAT_SEND_FAILED -> R.string.chat_send_failed
}

class ChatDetailGatewaysMappingFuzzTest {

    @Test
    fun randomResIdMatchesOracle() {
        val r = Random(235201)
        repeat(300) {
            when (r.nextInt(7)) {
                0 -> {
                    val key = PinStarMessage.entries.random(r)
                    assertEquals(pinStarResIdOracle235(key), pinStarMessageResId(key), key.name)
                }
                1 -> {
                    val key = BotGroupActionMessage.entries.random(r)
                    assertEquals(botGroupActionResIdOracle235(key), botGroupActionMessageResId(key), key.name)
                }
                2 -> {
                    val key = ChatReminderMessage.entries.random(r)
                    assertEquals(chatReminderResIdOracle235(key), chatReminderMessageResId(key), key.name)
                }
                3 -> {
                    val key = ScheduledMessageText.entries.random(r)
                    assertEquals(scheduledMessageResIdOracle235(key), scheduledMessageResId(key), key.name)
                }
                4 -> {
                    val key = ChatOutgoingHydrationText.entries.random(r)
                    assertEquals(chatOutgoingHydrationResIdOracle235(key), chatOutgoingHydrationTextResId(key), key.name)
                }
                5 -> {
                    val key = ChatModerationMessage.entries.random(r)
                    assertEquals(chatModerationResIdOracle235(key), chatModerationMessageResId(key), key.name)
                }
                else -> {
                    val key = ChatSenderMessage.entries.random(r)
                    assertEquals(chatSenderResIdOracle235(key), chatSenderMessageResId(key), key.name)
                }
            }
        }
    }

    @Test
    fun pinnedAllEntries() {
        assertEquals(16, PinStarMessage.entries.size)
        assertEquals(R.string.feature_disabled_by_admin, pinStarMessageResId(PinStarMessage.FEATURE_DISABLED_BY_ADMIN))
        assertEquals(R.string.error_session_expired, pinStarMessageResId(PinStarMessage.SESSION_EXPIRED))
        assertEquals(R.string.chat_pin_forbidden, pinStarMessageResId(PinStarMessage.PIN_FORBIDDEN))
        assertEquals(R.string.chat_pin_limit, pinStarMessageResId(PinStarMessage.PIN_LIMIT))
        assertEquals(R.string.chat_pin_success, pinStarMessageResId(PinStarMessage.PIN_SUCCESS))
        assertEquals(R.string.chat_unpin_success, pinStarMessageResId(PinStarMessage.UNPIN_SUCCESS))
        assertEquals(R.string.chat_pin_failed, pinStarMessageResId(PinStarMessage.PIN_FAILED))
        assertEquals(R.string.chat_batch_pin_partial, pinStarMessageResId(PinStarMessage.BATCH_PIN_PARTIAL))
        assertEquals(R.string.chat_batch_unpin_partial, pinStarMessageResId(PinStarMessage.BATCH_UNPIN_PARTIAL))
        assertEquals(R.string.chat_batch_pin_success, pinStarMessageResId(PinStarMessage.BATCH_PIN_SUCCESS))
        assertEquals(R.string.chat_batch_unpin_success, pinStarMessageResId(PinStarMessage.BATCH_UNPIN_SUCCESS))
        assertEquals(R.string.message_starring_disabled, pinStarMessageResId(PinStarMessage.STARRING_DISABLED))
        assertEquals(R.string.secret_star_blocked, pinStarMessageResId(PinStarMessage.SECRET_STAR_BLOCKED))
        assertEquals(R.string.chat_starred_status, pinStarMessageResId(PinStarMessage.STARRED))
        assertEquals(R.string.chat_unstarred_status, pinStarMessageResId(PinStarMessage.UNSTARRED))
        assertEquals(R.string.chat_star_failed, pinStarMessageResId(PinStarMessage.STAR_FAILED))

        assertEquals(13, BotGroupActionMessage.entries.size)
        assertEquals(R.string.error_session_expired, botGroupActionMessageResId(BotGroupActionMessage.SESSION_EXPIRED))
        assertEquals(R.string.contacts_load_failed, botGroupActionMessageResId(BotGroupActionMessage.CONTACTS_LOAD_FAILED))
        assertEquals(R.string.chat_group_name_length, botGroupActionMessageResId(BotGroupActionMessage.GROUP_NAME_LENGTH))
        assertEquals(R.string.chat_group_name_updated, botGroupActionMessageResId(BotGroupActionMessage.GROUP_NAME_UPDATED))
        assertEquals(R.string.chat_group_name_failed, botGroupActionMessageResId(BotGroupActionMessage.GROUP_NAME_FAILED))
        assertEquals(R.string.chat_group_member_added_key, botGroupActionMessageResId(BotGroupActionMessage.GROUP_MEMBER_ADDED_KEY))
        assertEquals(R.string.chat_group_member_removed_key, botGroupActionMessageResId(BotGroupActionMessage.GROUP_MEMBER_REMOVED_KEY))
        assertEquals(R.string.chat_group_add_failed, botGroupActionMessageResId(BotGroupActionMessage.GROUP_ADD_FAILED))
        assertEquals(R.string.chat_group_remove_failed, botGroupActionMessageResId(BotGroupActionMessage.GROUP_REMOVE_FAILED))
        assertEquals(R.string.group_play_bot_invite_failed, botGroupActionMessageResId(BotGroupActionMessage.BOT_INVITE_FAILED))
        assertEquals(R.string.group_play_bot_invited, botGroupActionMessageResId(BotGroupActionMessage.BOT_INVITED))
        assertEquals(R.string.chat_group, botGroupActionMessageResId(BotGroupActionMessage.GROUP_FALLBACK_NAME))
        assertEquals(R.plurals.chat_members_count, botGroupActionMessageResId(BotGroupActionMessage.CHAT_MEMBERS_COUNT))

        assertEquals(3, ChatReminderMessage.entries.size)
        assertEquals(R.string.message_reminder_scheduled, chatReminderMessageResId(ChatReminderMessage.REMINDER_SCHEDULED))
        assertEquals(R.string.error_session_expired, chatReminderMessageResId(ChatReminderMessage.SESSION_EXPIRED))
        assertEquals(R.string.schedule_failed, chatReminderMessageResId(ChatReminderMessage.SCHEDULE_FAILED))

        assertEquals(10, ScheduledMessageText.entries.size)
        assertEquals(R.string.schedule_queued_at, scheduledMessageResId(ScheduledMessageText.QUEUED_AT))
        assertEquals(R.string.schedule_cancelled, scheduledMessageResId(ScheduledMessageText.CANCELLED))
        assertEquals(R.string.schedule_failed, scheduledMessageResId(ScheduledMessageText.FAILED))
        assertEquals(R.string.schedule_sent_now, scheduledMessageResId(ScheduledMessageText.SENT_NOW))
        assertEquals(R.string.schedule_cancelled_all, scheduledMessageResId(ScheduledMessageText.CANCELLED_ALL))
        assertEquals(R.string.schedule_rescheduled, scheduledMessageResId(ScheduledMessageText.RESCHEDULED))
        assertEquals(R.string.scheduled_messages_disabled, scheduledMessageResId(ScheduledMessageText.DISABLED))
        assertEquals(R.string.error_session_expired, scheduledMessageResId(ScheduledMessageText.SESSION_EXPIRED))
        assertEquals(R.string.chat_blocked_user_status, scheduledMessageResId(ScheduledMessageText.BLOCKED))
        assertEquals(R.string.schedule_limit_reached, scheduledMessageResId(ScheduledMessageText.LIMIT_REACHED))

        assertEquals(3, ChatOutgoingHydrationText.entries.size)
        assertEquals(R.string.chat_recipient_not_ready, chatOutgoingHydrationTextResId(ChatOutgoingHydrationText.RECIPIENT_NOT_READY))
        assertEquals(R.string.chat_group, chatOutgoingHydrationTextResId(ChatOutgoingHydrationText.GROUP_NAME))
        assertEquals(R.plurals.chat_members_count, chatOutgoingHydrationTextResId(ChatOutgoingHydrationText.MEMBERS_COUNT))

        assertEquals(8, ChatModerationMessage.entries.size)
        assertEquals(R.string.feature_disabled_by_admin, chatModerationMessageResId(ChatModerationMessage.FEATURE_DISABLED_BY_ADMIN))
        assertEquals(R.string.error_session_expired, chatModerationMessageResId(ChatModerationMessage.SESSION_EXPIRED))
        assertEquals(R.string.chat_blocked_user_status, chatModerationMessageResId(ChatModerationMessage.CHAT_BLOCKED_USER_STATUS))
        assertEquals(R.string.chat_block_failed, chatModerationMessageResId(ChatModerationMessage.CHAT_BLOCK_FAILED))
        assertEquals(R.string.chat_unblocked_user_status, chatModerationMessageResId(ChatModerationMessage.CHAT_UNBLOCKED_USER_STATUS))
        assertEquals(R.string.chat_unblock_failed, chatModerationMessageResId(ChatModerationMessage.CHAT_UNBLOCK_FAILED))
        assertEquals(R.string.chat_report_submitted, chatModerationMessageResId(ChatModerationMessage.CHAT_REPORT_SUBMITTED))
        assertEquals(R.string.chat_report_failed, chatModerationMessageResId(ChatModerationMessage.CHAT_REPORT_FAILED))

        assertEquals(7, ChatSenderMessage.entries.size)
        assertEquals(R.string.secret_chat_forward_blocked, chatSenderMessageResId(ChatSenderMessage.SECRET_CHAT_FORWARD_BLOCKED))
        assertEquals(R.string.nudge_disabled, chatSenderMessageResId(ChatSenderMessage.NUDGE_DISABLED))
        assertEquals(R.string.chat_ws_send_failed, chatSenderMessageResId(ChatSenderMessage.CHAT_WS_SEND_FAILED))
        assertEquals(R.string.error_session_expired, chatSenderMessageResId(ChatSenderMessage.ERROR_SESSION_EXPIRED))
        assertEquals(R.string.chat_other_person, chatSenderMessageResId(ChatSenderMessage.CHAT_OTHER_PERSON))
        assertEquals(R.string.chat_nudge_you_nudged, chatSenderMessageResId(ChatSenderMessage.CHAT_NUDGE_YOU_NUDGED))
        assertEquals(R.string.chat_send_failed, chatSenderMessageResId(ChatSenderMessage.CHAT_SEND_FAILED))
    }

    @Test
    fun distinctResIdsPerFunction() {
        val pinIds = PinStarMessage.entries.map { pinStarMessageResId(it) }
        assertEquals(16, pinIds.toSet().size)
        val botIds = BotGroupActionMessage.entries.map { botGroupActionMessageResId(it) }
        assertEquals(13, botIds.toSet().size)
        val reminderIds = ChatReminderMessage.entries.map { chatReminderMessageResId(it) }
        assertEquals(3, reminderIds.toSet().size)
        val scheduledIds = ScheduledMessageText.entries.map { scheduledMessageResId(it) }
        assertEquals(10, scheduledIds.toSet().size)
        val hydrationIds = ChatOutgoingHydrationText.entries.map { chatOutgoingHydrationTextResId(it) }
        assertEquals(3, hydrationIds.toSet().size)
        val moderationIds = ChatModerationMessage.entries.map { chatModerationMessageResId(it) }
        assertEquals(8, moderationIds.toSet().size)
        val senderIds = ChatSenderMessage.entries.map { chatSenderMessageResId(it) }
        assertEquals(7, senderIds.toSet().size)
    }

    @Test
    fun nonZeroResIds() {
        assertTrue(PinStarMessage.entries.all { pinStarMessageResId(it) != 0 })
        assertTrue(BotGroupActionMessage.entries.all { botGroupActionMessageResId(it) != 0 })
        assertTrue(ChatReminderMessage.entries.all { chatReminderMessageResId(it) != 0 })
        assertTrue(ScheduledMessageText.entries.all { scheduledMessageResId(it) != 0 })
        assertTrue(ChatOutgoingHydrationText.entries.all { chatOutgoingHydrationTextResId(it) != 0 })
        assertTrue(ChatModerationMessage.entries.all { chatModerationMessageResId(it) != 0 })
        assertTrue(ChatSenderMessage.entries.all { chatSenderMessageResId(it) != 0 })
    }
}
