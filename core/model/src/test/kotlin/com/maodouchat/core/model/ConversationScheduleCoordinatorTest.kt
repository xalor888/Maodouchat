package com.maodouchat.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConversationScheduleCoordinatorTest {

    private class FakeScheduleBackend : ConversationScheduleBackend {
        val scheduled = linkedMapOf<String, ScheduledMessage>()
        val reminders = linkedMapOf<String, MessageReminder>()
        val scheduledJobs = mutableListOf<String>()
        val rescheduledJobs = mutableListOf<ScheduledMessage>()
        val cancelledJobs = mutableListOf<String>()
        val scheduledReminderJobs = mutableListOf<String>()
        val cancelledReminderJobs = mutableListOf<String>()
        var failScheduleJob: Exception? = null
        var failRescheduleJob: Exception? = null
        var failCancelJob: Exception? = null
        var failScheduleReminderJob: Exception? = null
        var nextAddedItem: ScheduledMessage? = null
        var returnNullOnAdd = false
        var returnNullOnUpdate = false

        override fun listAllScheduled(ownerUserId: String): List<ScheduledMessage> =
            scheduled.values.filter { it.ownerUserId == ownerUserId }

        override fun listScheduled(ownerUserId: String, chatId: String): List<ScheduledMessage> =
            scheduled.values.filter { it.ownerUserId == ownerUserId && it.chatId == chatId }

        override fun getScheduled(ownerUserId: String, id: String): ScheduledMessage? =
            scheduled[id]?.takeIf { it.ownerUserId == ownerUserId }

        override fun addScheduled(ownerUserId: String, request: ScheduledMessageRequest): ScheduledMessage? {
            if (returnNullOnAdd) return null
            val item = nextAddedItem ?: ScheduledMessage(
                id = "sch-1",
                chatId = request.chatId,
                peerUserId = request.peerUserId,
                text = request.text,
                sendAtMillis = request.sendAtMillis,
                createdAtMillis = 1_000L,
                isGroup = request.isGroup,
                ownerUserId = ownerUserId,
            )
            scheduled[item.id] = item
            return item
        }

        override fun updateScheduled(
            ownerUserId: String,
            id: String,
            text: String?,
            sendAtMillis: Long?,
        ): ScheduledMessage? {
            if (returnNullOnUpdate) return null
            val existing = getScheduled(ownerUserId, id) ?: return null
            val updated = existing.copy(
                text = text ?: existing.text,
                sendAtMillis = sendAtMillis ?: existing.sendAtMillis,
            )
            scheduled[id] = updated
            return updated
        }

        override fun removeScheduled(ownerUserId: String, id: String): Boolean {
            val existing = getScheduled(ownerUserId, id) ?: return false
            scheduled.remove(existing.id)
            return true
        }

        override fun clearScheduled(ownerUserId: String, chatId: String): List<String> {
            val ids = listScheduled(ownerUserId, chatId).map { it.id }
            ids.forEach { scheduled.remove(it) }
            return ids
        }

        override fun scheduleJob(item: ScheduledMessage) {
            failScheduleJob?.let { throw it }
            scheduledJobs += item.id
        }

        override fun cancelJob(id: String) {
            failCancelJob?.let { throw it }
            cancelledJobs += id
        }

        override fun rescheduleJob(item: ScheduledMessage) {
            failRescheduleJob?.let { error ->
                failRescheduleJob = null
                throw error
            }
            rescheduledJobs += item
        }

        override fun listReminders(ownerUserId: String): List<MessageReminder> =
            reminders.values.filter { it.ownerUserId == ownerUserId }

        override fun upsertReminder(reminder: MessageReminder) {
            reminders[reminder.id] = reminder
        }

        override fun removeReminder(ownerUserId: String, id: String) {
            if (reminders[id]?.ownerUserId == ownerUserId) {
                reminders.remove(id)
            }
        }

        override fun clearReminders(ownerUserId: String, chatId: String) {
            val ids = reminders.values
                .filter { it.ownerUserId == ownerUserId && it.chatId == chatId }
                .map { it.id }
            ids.forEach { reminders.remove(it) }
        }

        override fun scheduleReminderJob(reminder: MessageReminder) {
            failScheduleReminderJob?.let { throw it }
            scheduledReminderJobs += reminder.id
        }

        override fun cancelReminderJob(id: String) {
            cancelledReminderJobs += id
        }
    }

    private fun coordinator(
        owner: String = "owner-1",
        backend: FakeScheduleBackend = FakeScheduleBackend(),
        nowMs: Long = 10_000L,
    ) = ConversationScheduleCoordinator(
        ownerUserId = { owner },
        backend = backend,
        now = { nowMs },
        reminderId = { "mr-1" },
    ) to backend

    private fun request(chatId: String = "c1", text: String = "hello") = ScheduledMessageRequest(
        chatId = chatId,
        peerUserId = "peer-1",
        text = text,
        sendAtMillis = 120_000L,
        isGroup = false,
    )

    @Test
    fun `blank owner rejects schedule and reminder mutations with SESSION_MISSING`() {
        val (target, backend) = coordinator(owner = "   ")
        assertEquals(
            ConversationScheduleFailure.SESSION_MISSING,
            assertIs<ConversationScheduleResult.Failure>(target.queue(request())).reason,
        )
        assertEquals(
            ConversationScheduleFailure.SESSION_MISSING,
            assertIs<ConversationScheduleResult.Failure>(target.cancel("sch-1")).reason,
        )
        assertEquals(
            ConversationScheduleFailure.SESSION_MISSING,
            assertIs<ConversationScheduleResult.Failure>(target.cancelAll("c1")).reason,
        )
        assertEquals(
            ConversationScheduleFailure.SESSION_MISSING,
            assertIs<ConversationScheduleResult.Failure>(target.reschedule("sch-1", 200_000L)).reason,
        )
        assertEquals(
            ConversationScheduleFailure.SESSION_MISSING,
            assertIs<ConversationScheduleResult.Failure>(target.beginImmediateSend("sch-1")).reason,
        )
        assertEquals(
            ConversationScheduleFailure.SESSION_MISSING,
            assertIs<ConversationScheduleResult.Failure>(
                target.scheduleReminder(MessageReminderRequest("c1", "m1", "preview", 200_000L)),
            ).reason,
        )
        assertTrue(backend.scheduled.isEmpty())
        assertTrue(backend.reminders.isEmpty())
    }

    @Test
    fun `queue rolls back row when scheduling job fails and rejects null insert`() {
        val (target, backend) = coordinator()
        val boom = IllegalStateException("scheduler down")
        backend.failScheduleJob = boom
        val failed = assertIs<ConversationScheduleResult.Failure>(target.queue(request()))
        assertEquals(ConversationScheduleFailure.STORAGE, failed.reason)
        assertEquals(boom, failed.cause)
        assertTrue(backend.scheduled.isEmpty())

        backend.failScheduleJob = null
        backend.returnNullOnAdd = true
        assertEquals(
            ConversationScheduleFailure.STORAGE,
            assertIs<ConversationScheduleResult.Failure>(target.queue(request())).reason,
        )
    }

    @Test
    fun `cancel succeeds even if job cancellation throws and returns NOT_FOUND when absent`() {
        val (target, backend) = coordinator()
        assertEquals(
            ConversationScheduleFailure.NOT_FOUND,
            assertIs<ConversationScheduleResult.Failure>(target.cancel("missing")).reason,
        )
        val item = assertIs<ConversationScheduleResult.Success<ScheduledMessage>>(target.queue(request())).value
        backend.failCancelJob = IllegalStateException("worker gone")
        assertIs<ConversationScheduleResult.Success<Unit>>(target.cancel(item.id))
        assertNull(backend.scheduled[item.id])
    }

    @Test
    fun `reschedule rolls back previous row and job when rescheduling fails`() {
        val (target, backend) = coordinator()
        val original = assertIs<ConversationScheduleResult.Success<ScheduledMessage>>(target.queue(request())).value
        val boom = IllegalStateException("reschedule failed")
        backend.failRescheduleJob = boom

        val failed = assertIs<ConversationScheduleResult.Failure>(target.reschedule(original.id, 300_000L, "edited"))
        assertEquals(ConversationScheduleFailure.STORAGE, failed.reason)
        assertEquals(boom, failed.cause)
        assertEquals(original, backend.scheduled[original.id])
        assertEquals(listOf(original), backend.rescheduledJobs)
    }

    @Test
    fun `scheduleReminder clamps delay rolls back on error and filters expired reminders`() {
        val (target, backend) = coordinator(nowMs = 10_000L)
        val boom = IllegalStateException("reminder job failed")
        backend.failScheduleReminderJob = boom
        val failed = assertIs<ConversationScheduleResult.Failure>(
            target.scheduleReminder(MessageReminderRequest("c1", "m1", "  hi  ", 10_001L)),
        )
        assertEquals(ConversationScheduleFailure.STORAGE, failed.reason)
        assertTrue(backend.reminders.isEmpty())

        backend.failScheduleReminderJob = null
        val saved = assertIs<ConversationScheduleResult.Success<MessageReminder>>(
            target.scheduleReminder(MessageReminderRequest("c1", "m1", "  " + "x".repeat(90), 10_001L)),
        ).value
        assertEquals(80, saved.messagePreview.length)
        assertEquals(10_000L + MessageReminderPolicy.MIN_DELAY_MS, saved.remindAtMillis)
        assertEquals(listOf(saved), target.listReminders("c1"))
        backend.upsertReminder(saved.copy(id = "mr-expired", remindAtMillis = 9_999L))
        assertEquals(listOf(saved), target.listReminders("c1"))
    }
}
