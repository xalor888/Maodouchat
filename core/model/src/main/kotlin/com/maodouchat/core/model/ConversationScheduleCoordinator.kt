package com.maodouchat.core.model

import java.util.UUID

class ConversationScheduleCoordinator(
    private val ownerUserId: () -> String,
    private val backend: ConversationScheduleBackend,
    private val now: () -> Long = System::currentTimeMillis,
    private val reminderId: () -> String = { "mr_${UUID.randomUUID()}" },
) {
    fun listAllScheduled(): List<ScheduledMessage> {
        val owner = ownerUserId().trim()
        if (owner.isBlank()) return emptyList()
        return backend.listAllScheduled(owner)
    }

    fun listScheduled(chatId: String): List<ScheduledMessage> {
        val owner = ownerUserId().trim()
        if (owner.isBlank() || chatId.isBlank()) return emptyList()
        return backend.listScheduled(owner, chatId)
    }

    fun queue(request: ScheduledMessageRequest): ConversationScheduleResult<ScheduledMessage> =
        withOwner { owner ->
            if (request.chatId.isBlank() || !ScheduledMessagePolicy.isValidText(request.text)) {
                return@withOwner failure(ConversationScheduleFailure.INVALID_REQUEST)
            }
            if (!ScheduledMessagePolicy.canAddMore(backend.listScheduled(owner, request.chatId).size)) {
                return@withOwner failure(ConversationScheduleFailure.LIMIT_REACHED)
            }
            val item = when (val added = runStorage { backend.addScheduled(owner, request) }) {
                is ConversationScheduleResult.Failure -> return@withOwner added
                is ConversationScheduleResult.Success -> added.value
                    ?: return@withOwner failure(ConversationScheduleFailure.STORAGE)
            }
            runStorage(onError = { backend.removeScheduled(owner, item.id) }) {
                backend.scheduleJob(item)
                item
            }
        }

    fun cancel(id: String): ConversationScheduleResult<Unit> =
        withOwner { owner ->
            if (id.isBlank()) return@withOwner failure(ConversationScheduleFailure.INVALID_REQUEST)
            val removed = when (val result = runStorage { backend.removeScheduled(owner, id) }) {
                is ConversationScheduleResult.Failure -> return@withOwner result
                is ConversationScheduleResult.Success -> result.value
            }
            if (!removed) return@withOwner failure(ConversationScheduleFailure.NOT_FOUND)
            // The row is already gone. A stale Worker safely exits when it cannot load the item.
            runCatching { backend.cancelJob(id) }
            ConversationScheduleResult.Success(Unit)
        }

    fun cancelAll(chatId: String): ConversationScheduleResult<Int> {
        return cancelAllForOwner(ownerUserId(), chatId)
    }

    fun cancelAllForOwner(
        ownerUserId: String,
        chatId: String,
    ): ConversationScheduleResult<Int> =
        withOwner(ownerUserId) { owner ->
            if (chatId.isBlank()) return@withOwner failure(ConversationScheduleFailure.INVALID_REQUEST)
            val removed = when (val result = runStorage { backend.clearScheduled(owner, chatId) }) {
                is ConversationScheduleResult.Failure -> return@withOwner result
                is ConversationScheduleResult.Success -> result.value
            }
            removed.forEach { runCatching { backend.cancelJob(it) } }
            ConversationScheduleResult.Success(removed.size)
        }

    fun reschedule(
        id: String,
        sendAtMillis: Long,
        text: String? = null,
    ): ConversationScheduleResult<ScheduledMessage> =
        withOwner { owner ->
            val previous = backend.getScheduled(owner, id)
                ?: return@withOwner failure(ConversationScheduleFailure.NOT_FOUND)
            val updated = when (val result = runStorage { backend.updateScheduled(owner, id, text, sendAtMillis) }) {
                is ConversationScheduleResult.Failure -> return@withOwner result
                is ConversationScheduleResult.Success -> result.value
                    ?: return@withOwner failure(ConversationScheduleFailure.INVALID_REQUEST)
            }
            runStorage(onError = {
                backend.updateScheduled(owner, id, previous.text, previous.sendAtMillis)
                backend.rescheduleJob(previous)
            }) {
                backend.rescheduleJob(updated)
                updated
            }
        }

    /** Pauses the Worker but keeps the row until the durable outbox commit succeeds. */
    fun beginImmediateSend(id: String): ConversationScheduleResult<ScheduledMessage> =
        withOwner { owner ->
            val item = backend.getScheduled(owner, id)
                ?: return@withOwner failure(ConversationScheduleFailure.NOT_FOUND)
            runStorage {
                backend.cancelJob(id)
                item
            }
        }

    fun completeImmediateSend(id: String) {
        completeImmediateSend(ownerUserId(), id)
    }

    fun completeImmediateSend(ownerUserId: String, id: String) {
        val owner = ownerUserId.trim()
        if (owner.isBlank() || id.isBlank()) return
        runCatching { backend.removeScheduled(owner, id) }
        runCatching { backend.cancelJob(id) }
    }

    fun restoreImmediateSend(id: String) {
        restoreImmediateSend(ownerUserId(), id)
    }

    fun restoreImmediateSend(ownerUserId: String, id: String) {
        val owner = ownerUserId.trim()
        if (owner.isBlank() || id.isBlank()) return
        runCatching {
            backend.getScheduled(owner, id)?.let { backend.scheduleJob(it) }
        }
    }

    fun scheduleReminder(
        request: MessageReminderRequest,
    ): ConversationScheduleResult<MessageReminder> =
        withOwner { owner ->
            if (request.chatId.isBlank() || request.messageId.isBlank()) {
                return@withOwner failure(ConversationScheduleFailure.INVALID_REQUEST)
            }
            val currentTime = now()
            val reminder = MessageReminder(
                id = reminderId(),
                chatId = request.chatId,
                messageId = request.messageId,
                messagePreview = request.messagePreview.trim().take(80),
                remindAtMillis = request.remindAtMillis.coerceIn(
                    currentTime + MessageReminderPolicy.MIN_DELAY_MS,
                    currentTime + MessageReminderPolicy.MAX_DELAY_MS,
                ),
                createdAtMillis = currentTime,
                ownerUserId = owner,
            )
            runStorage(onError = { backend.removeReminder(owner, reminder.id) }) {
                backend.upsertReminder(reminder)
                backend.scheduleReminderJob(reminder)
                reminder
            }
        }

    fun listReminders(chatId: String): List<MessageReminder> {
        val owner = ownerUserId().trim()
        if (owner.isBlank() || chatId.isBlank()) return emptyList()
        val currentTime = now()
        return backend.listReminders(owner)
            .filter { it.chatId == chatId && it.remindAtMillis > currentTime }
            .sortedBy { it.remindAtMillis }
    }

    fun cancelReminder(id: String) {
        val owner = ownerUserId().trim()
        if (owner.isBlank() || id.isBlank()) return
        backend.removeReminder(owner, id)
        runCatching { backend.cancelReminderJob(id) }
    }

    fun clearReminders(chatId: String) {
        clearRemindersForOwner(ownerUserId(), chatId)
    }

    fun clearRemindersForOwner(ownerUserId: String, chatId: String) {
        val owner = ownerUserId.trim()
        if (owner.isBlank() || chatId.isBlank()) return
        val reminders = backend.listReminders(owner).filter { it.chatId == chatId }
        backend.clearReminders(owner, chatId)
        reminders.forEach { runCatching { backend.cancelReminderJob(it.id) } }
    }

    private inline fun <T> withOwner(
        ownerUserId: String = this.ownerUserId(),
        block: (owner: String) -> ConversationScheduleResult<T>,
    ): ConversationScheduleResult<T> {
        val owner = ownerUserId.trim()
        if (owner.isBlank()) return failure(ConversationScheduleFailure.SESSION_MISSING)
        return block(owner)
    }

    private inline fun <T> runStorage(
        onError: () -> Unit = {},
        block: () -> T,
    ): ConversationScheduleResult<T> = try {
        ConversationScheduleResult.Success(block())
    } catch (error: Exception) {
        runCatching(onError)
        failure(ConversationScheduleFailure.STORAGE, error)
    }

    private fun failure(
        reason: ConversationScheduleFailure,
        cause: Throwable? = null,
    ): ConversationScheduleResult.Failure = ConversationScheduleResult.Failure(reason, cause)
}
