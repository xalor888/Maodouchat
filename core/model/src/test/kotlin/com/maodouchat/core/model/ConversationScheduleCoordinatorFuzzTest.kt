package com.maodouchat.core.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Fuzz / random-oracle tests for [ConversationScheduleCoordinator] (checklist line 931,
 * 215th block). Test-only, zero production changes.
 *
 * The oracle is a hand-written state machine (rows + jobs maps, explicit branches)
 * that mirrors the coordinator's guards, fault paths and compensating rollbacks
 * without sharing its code. A Python mini-model differentially checks this oracle
 * against an independent reimplementation on random op sequences (0 diffs).
 * The fake backend's id counters are deterministic ("sch_N" / "rem_N") so the
 * oracle can predict created ids; production never sees a UUID here.
 */
class ConversationScheduleCoordinatorFuzzTest {

    // Kotlin Char.isWhitespace == Character.isWhitespace || Character.isSpaceChar.
    // Hand-written, never calls Char.isWhitespace / String.isBlank / String.trim.
    private val blankUnits = setOf(
        0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x1C, 0x1D, 0x1E, 0x1F, 0x20,
        0xA0, 0x1680,
        0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007,
        0x2008, 0x2009, 0x200A,
        0x2028, 0x2029, 0x202F, 0x205F, 0x3000
    )

    private fun isBlankOracle(s: String): Boolean {
        for (c in s) if (c.code !in blankUnits) return false
        return true
    }

    private fun trimOracle(s: String): String {
        var start = 0
        var end = s.length
        while (start < end && s[start].code in blankUnits) start++
        while (end > start && s[end - 1].code in blankUnits) end--
        return s.substring(start, end)
    }

    private fun oracleIsValidText(raw: String?): Boolean {
        val t = trimOracle(raw ?: "").take(ScheduledMessagePolicy.MAX_TEXT_LENGTH)
        return t.isNotEmpty() && t.length <= ScheduledMessagePolicy.MAX_TEXT_LENGTH
    }

    private fun buildItem(owner: String, request: ScheduledMessageRequest, id: String) =
        ScheduledMessage(
            id = id,
            chatId = request.chatId,
            peerUserId = request.peerUserId,
            text = request.text,
            sendAtMillis = request.sendAtMillis,
            createdAtMillis = 1000L,
            isGroup = request.isGroup,
            ownerUserId = owner,
            repeatIntervalMs = request.repeatIntervalMs,
            repeatCount = request.repeatCount,
            weekdaysOnly = request.weekdaysOnly,
        )

    private class FakeBackend : ConversationScheduleBackend {
        val scheduled = mutableMapOf<String, ScheduledMessage>()
        val scheduledJobs = mutableSetOf<String>()
        val reminders = mutableMapOf<String, MessageReminder>()
        val reminderJobs = mutableSetOf<String>()
        var addSeq = 0
        var failAddScheduled: Throwable? = null
        var returnNullOnAdd: Boolean = false
        var failScheduleJob: Throwable? = null
        var failCancelJob: Throwable? = null
        var failRescheduleJob: Throwable? = null
        var failUpdateScheduled: Throwable? = null
        var returnNullOnUpdate: Boolean = false
        var failRemoveScheduled: Throwable? = null
        var failClearScheduled: Throwable? = null
        var failUpsertReminder: Throwable? = null
        var failScheduleReminderJob: Throwable? = null

        override fun listAllScheduled(ownerUserId: String): List<ScheduledMessage> =
            scheduled.values.filter { it.ownerUserId == ownerUserId }

        override fun listScheduled(ownerUserId: String, chatId: String): List<ScheduledMessage> =
            scheduled.values.filter { it.ownerUserId == ownerUserId && it.chatId == chatId }

        override fun getScheduled(ownerUserId: String, id: String): ScheduledMessage? =
            scheduled[id]?.takeIf { it.ownerUserId == ownerUserId }

        override fun addScheduled(ownerUserId: String, request: ScheduledMessageRequest): ScheduledMessage? {
            failAddScheduled?.let { throw it }
            if (returnNullOnAdd) return null
            val item = ScheduledMessage(
                id = "sch_${++addSeq}",
                chatId = request.chatId,
                peerUserId = request.peerUserId,
                text = request.text,
                sendAtMillis = request.sendAtMillis,
                createdAtMillis = 1000L,
                isGroup = request.isGroup,
                ownerUserId = ownerUserId,
                repeatIntervalMs = request.repeatIntervalMs,
                repeatCount = request.repeatCount,
                weekdaysOnly = request.weekdaysOnly,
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
            failUpdateScheduled?.let { throw it }
            val current = getScheduled(ownerUserId, id) ?: return null
            if (returnNullOnUpdate) return null
            val updated = current.copy(
                text = text ?: current.text,
                sendAtMillis = sendAtMillis ?: current.sendAtMillis,
            )
            scheduled[id] = updated
            return updated
        }

        override fun removeScheduled(ownerUserId: String, id: String): Boolean {
            failRemoveScheduled?.let { throw it }
            val item = scheduled[id]
            if (item != null && item.ownerUserId == ownerUserId) {
                scheduled.remove(id)
                return true
            }
            return false
        }

        override fun clearScheduled(ownerUserId: String, chatId: String): List<String> {
            failClearScheduled?.let { throw it }
            val toRemove = scheduled.values
                .filter { it.ownerUserId == ownerUserId && it.chatId == chatId }.map { it.id }
            toRemove.forEach { scheduled.remove(it) }
            return toRemove
        }

        override fun scheduleJob(item: ScheduledMessage) {
            failScheduleJob?.let { throw it }
            scheduledJobs.add(item.id)
        }

        override fun cancelJob(id: String) {
            failCancelJob?.let { throw it }
            scheduledJobs.remove(id)
        }

        override fun rescheduleJob(item: ScheduledMessage) {
            failRescheduleJob?.let { throw it }
            scheduledJobs.add(item.id)
        }

        override fun listReminders(ownerUserId: String): List<MessageReminder> =
            reminders.values.filter { it.ownerUserId == ownerUserId }

        override fun upsertReminder(reminder: MessageReminder) {
            failUpsertReminder?.let { throw it }
            reminders[reminder.id] = reminder
        }

        override fun removeReminder(ownerUserId: String, id: String) {
            reminders.remove(id)
        }

        override fun clearReminders(ownerUserId: String, chatId: String) {
            val toRemove = reminders.values
                .filter { it.ownerUserId == ownerUserId && it.chatId == chatId }.map { it.id }
            toRemove.forEach { reminders.remove(it) }
        }

        override fun scheduleReminderJob(reminder: MessageReminder) {
            failScheduleReminderJob?.let { throw it }
            reminderJobs.add(reminder.id)
        }

        override fun cancelReminderJob(id: String) {
            reminderJobs.remove(id)
        }
    }

    /**
     * Independent model of the coordinator: same guards and rollbacks, explicit
     * loops and branches, no shared code with production. [backend] is only
     * peeked for its fault flags (to predict which branch the throw takes).
     */
    private inner class ScheduleOracle(
        private val backend: FakeBackend,
        private val now: Long,
    ) {
        val rows = mutableMapOf<String, ScheduledMessage>()
        val jobs = mutableSetOf<String>()
        val reminders = mutableMapOf<String, MessageReminder>()
        val reminderJobs = mutableSetOf<String>()
        var addSeq = 0
        var reminderSeq = 0

        private fun storage(cause: Throwable?) =
            ConversationScheduleResult.Failure(ConversationScheduleFailure.STORAGE, cause)

        private fun ownedRow(owner: String, id: String): ScheduledMessage? {
            val row = rows[id] ?: return null
            return if (row.ownerUserId == owner) row else null
        }

        fun queue(ownerRaw: String, request: ScheduledMessageRequest): ConversationScheduleResult<ScheduledMessage> {
            val owner = trimOracle(ownerRaw)
            if (isBlankOracle(owner)) return ConversationScheduleResult.Failure(ConversationScheduleFailure.SESSION_MISSING)
            if (isBlankOracle(request.chatId) || !oracleIsValidText(request.text)) {
                return ConversationScheduleResult.Failure(ConversationScheduleFailure.INVALID_REQUEST)
            }
            var pending = 0
            for (row in rows.values) if (row.ownerUserId == owner && row.chatId == request.chatId) pending++
            if (!ScheduledMessagePolicy.canAddMore(pending)) {
                return ConversationScheduleResult.Failure(ConversationScheduleFailure.LIMIT_REACHED)
            }
            if (backend.failAddScheduled != null) return storage(backend.failAddScheduled)
            if (backend.returnNullOnAdd) return storage(null)
            val item = buildItem(owner, request, "sch_${++addSeq}")
            rows[item.id] = item
            if (backend.failScheduleJob != null) {
                // Compensating remove runs under runCatching: it only cleans the
                // row when removeScheduled itself does not throw.
                if (backend.failRemoveScheduled == null) rows.remove(item.id)
                return storage(backend.failScheduleJob)
            }
            jobs.add(item.id)
            return ConversationScheduleResult.Success(item)
        }

        fun cancel(ownerRaw: String, id: String): ConversationScheduleResult<Unit> {
            val owner = trimOracle(ownerRaw)
            if (isBlankOracle(owner)) return ConversationScheduleResult.Failure(ConversationScheduleFailure.SESSION_MISSING)
            if (isBlankOracle(id)) return ConversationScheduleResult.Failure(ConversationScheduleFailure.INVALID_REQUEST)
            if (backend.failRemoveScheduled != null) return storage(backend.failRemoveScheduled)
            val removed = ownedRow(owner, id) != null
            if (removed) rows.remove(id)
            if (!removed) return ConversationScheduleResult.Failure(ConversationScheduleFailure.NOT_FOUND)
            // cancelJob throws after the row is gone: still Success, job stays.
            if (backend.failCancelJob == null) jobs.remove(id)
            return ConversationScheduleResult.Success(Unit)
        }

        fun cancelAll(ownerRaw: String, chatId: String): ConversationScheduleResult<Int> {
            val owner = trimOracle(ownerRaw)
            if (isBlankOracle(owner)) return ConversationScheduleResult.Failure(ConversationScheduleFailure.SESSION_MISSING)
            if (isBlankOracle(chatId)) return ConversationScheduleResult.Failure(ConversationScheduleFailure.INVALID_REQUEST)
            if (backend.failClearScheduled != null) return storage(backend.failClearScheduled)
            val removedIds = mutableListOf<String>()
            for (row in rows.values) {
                if (row.ownerUserId == owner && row.chatId == chatId) removedIds.add(row.id)
            }
            for (id in removedIds) rows.remove(id)
            // Each cancelJob runs under runCatching: a throw leaves that job.
            for (id in removedIds) if (backend.failCancelJob == null) jobs.remove(id)
            return ConversationScheduleResult.Success(removedIds.size)
        }

        fun reschedule(
            ownerRaw: String,
            id: String,
            sendAtMillis: Long,
            text: String?,
        ): ConversationScheduleResult<ScheduledMessage> {
            val owner = trimOracle(ownerRaw)
            if (isBlankOracle(owner)) return ConversationScheduleResult.Failure(ConversationScheduleFailure.SESSION_MISSING)
            val previous = ownedRow(owner, id)
                ?: return ConversationScheduleResult.Failure(ConversationScheduleFailure.NOT_FOUND)
            if (backend.failUpdateScheduled != null) return storage(backend.failUpdateScheduled)
            if (backend.returnNullOnUpdate) {
                return ConversationScheduleResult.Failure(ConversationScheduleFailure.INVALID_REQUEST)
            }
            val updated = previous.copy(text = text ?: previous.text, sendAtMillis = sendAtMillis)
            rows[id] = updated
            if (backend.failRescheduleJob != null) {
                // Rollback restores the row (updateScheduled is not failing here,
                // it already succeeded above); rescheduleJob(previous) throws and
                // is swallowed, so the job set is unchanged.
                rows[id] = previous
                return storage(backend.failRescheduleJob)
            }
            jobs.add(id)
            return ConversationScheduleResult.Success(updated)
        }

        fun beginImmediateSend(ownerRaw: String, id: String): ConversationScheduleResult<ScheduledMessage> {
            val owner = trimOracle(ownerRaw)
            if (isBlankOracle(owner)) return ConversationScheduleResult.Failure(ConversationScheduleFailure.SESSION_MISSING)
            val item = ownedRow(owner, id)
                ?: return ConversationScheduleResult.Failure(ConversationScheduleFailure.NOT_FOUND)
            if (backend.failCancelJob != null) return storage(backend.failCancelJob)
            jobs.remove(id)
            return ConversationScheduleResult.Success(item)
        }

        fun completeImmediateSend(ownerRaw: String, id: String) {
            val owner = trimOracle(ownerRaw)
            if (isBlankOracle(owner) || isBlankOracle(id)) return
            // Both calls run under runCatching: a throw leaves that half undone.
            if (backend.failRemoveScheduled == null) {
                if (ownedRow(owner, id) != null) rows.remove(id)
            }
            if (backend.failCancelJob == null) jobs.remove(id)
        }

        fun restoreImmediateSend(ownerRaw: String, id: String) {
            val owner = trimOracle(ownerRaw)
            if (isBlankOracle(owner) || isBlankOracle(id)) return
            val item = ownedRow(owner, id) ?: return
            if (backend.failScheduleJob == null) jobs.add(item.id)
        }

        fun scheduleReminder(
            ownerRaw: String,
            request: MessageReminderRequest,
        ): ConversationScheduleResult<MessageReminder> {
            val owner = trimOracle(ownerRaw)
            if (isBlankOracle(owner)) return ConversationScheduleResult.Failure(ConversationScheduleFailure.SESSION_MISSING)
            if (isBlankOracle(request.chatId) || isBlankOracle(request.messageId)) {
                return ConversationScheduleResult.Failure(ConversationScheduleFailure.INVALID_REQUEST)
            }
            val reminder = MessageReminder(
                id = "rem_${reminderSeq + 1}",
                chatId = request.chatId,
                messageId = request.messageId,
                messagePreview = trimOracle(request.messagePreview).take(80),
                remindAtMillis = request.remindAtMillis.coerceIn(
                    now + MessageReminderPolicy.MIN_DELAY_MS,
                    now + MessageReminderPolicy.MAX_DELAY_MS,
                ),
                createdAtMillis = now,
                ownerUserId = owner,
            )
            reminderSeq++
            if (backend.failUpsertReminder != null) return storage(backend.failUpsertReminder)
            reminders[reminder.id] = reminder
            if (backend.failScheduleReminderJob != null) {
                // Rollback removeReminder runs under runCatching and succeeds here.
                reminders.remove(reminder.id)
                return storage(backend.failScheduleReminderJob)
            }
            reminderJobs.add(reminder.id)
            return ConversationScheduleResult.Success(reminder)
        }

        fun listReminders(ownerRaw: String, chatId: String): List<MessageReminder> {
            val owner = trimOracle(ownerRaw)
            if (isBlankOracle(owner) || isBlankOracle(chatId)) return emptyList()
            val out = mutableListOf<MessageReminder>()
            for (r in reminders.values) {
                if (r.ownerUserId == owner && r.chatId == chatId && r.remindAtMillis > now) out.add(r)
            }
            out.sortBy { it.remindAtMillis }
            return out
        }

        fun cancelReminder(ownerRaw: String, id: String) {
            val owner = trimOracle(ownerRaw)
            if (isBlankOracle(owner) || isBlankOracle(id)) return
            reminders.remove(id)
            reminderJobs.remove(id)
        }

        fun clearReminders(ownerRaw: String, chatId: String) {
            val owner = trimOracle(ownerRaw)
            if (isBlankOracle(owner) || isBlankOracle(chatId)) return
            val toRemove = mutableListOf<String>()
            for (r in reminders.values) {
                if (r.ownerUserId == owner && r.chatId == chatId) toRemove.add(r.id)
            }
            for (id in toRemove) reminders.remove(id)
            for (id in toRemove) reminderJobs.remove(id)
        }
    }

    private fun assertStateMatches(backend: FakeBackend, oracle: ScheduleOracle, where: String) {
        assertEquals(oracle.rows, backend.scheduled, "$where rows")
        assertEquals(oracle.jobs, backend.scheduledJobs, "$where jobs")
        assertEquals(oracle.reminders, backend.reminders, "$where reminders")
        assertEquals(oracle.reminderJobs, backend.reminderJobs, "$where reminderJobs")
        assertEquals(oracle.addSeq, backend.addSeq, "$where addSeq")
    }

    private val ownerPool = listOf("user-1", "user-2", "   ", "", " user-1 ", "\t")
    private val chatPool = listOf("chat-1", "chat-2", "", "  ", "chat-3")
    private val textPool = listOf("hello", "", "   ", "x".repeat(5000), "  padded  ", "a", "multi\nline")

    private fun randomRequest(rnd: Random): ScheduledMessageRequest =
        ScheduledMessageRequest(
            chatId = chatPool.random(rnd),
            peerUserId = listOf("peer-1", "peer-2", "").random(rnd),
            text = textPool.random(rnd),
            sendAtMillis = listOf(60_000L, 90_000L, 1L, 0L, 604_800_000L, 1_000_000L).random(rnd),
            isGroup = rnd.nextBoolean(),
            repeatIntervalMs = listOf(0L, 86_400_000L).random(rnd),
            repeatCount = listOf(0, 3).random(rnd),
            weekdaysOnly = rnd.nextBoolean(),
        )

    @Test
    fun scheduleLifecycleRandomOracle() {
        val rnd = Random(215001)
        repeat(200) { iter ->
            val backend = FakeBackend()
            val owner = ownerPool.random(rnd)
            val coordinator = ConversationScheduleCoordinator(
                ownerUserId = { owner },
                backend = backend,
                now = { 10_000L },
            )
            val oracle = ScheduleOracle(backend, now = 10_000L)
            repeat(rnd.nextInt(1, 7)) { step ->
                val where = "iter=$iter step=$step owner=<$owner>"
                when (rnd.nextInt(7)) {
                    0 -> {
                        val req = randomRequest(rnd)
                        val got = coordinator.queue(req)
                        val want = oracle.queue(owner, req)
                        assertEquals(want, got, "$where queue req=$req")
                    }
                    1 -> {
                        val id = (backend.scheduled.keys + listOf("missing", "", "sch_99")).random(rnd)
                        val got = coordinator.cancel(id)
                        val want = oracle.cancel(owner, id)
                        assertEquals(want, got, "$where cancel id=<$id>")
                    }
                    2 -> {
                        val chatId = chatPool.random(rnd)
                        val got = coordinator.cancelAll(chatId)
                        val want = oracle.cancelAll(owner, chatId)
                        assertEquals(want, got, "$where cancelAll chat=<$chatId>")
                    }
                    3 -> {
                        val id = (backend.scheduled.keys + listOf("missing", "", "sch_99")).random(rnd)
                        val sendAt = listOf(120_000L, 60_000L, 0L, 999_999L).random(rnd)
                        val text = listOf<String?>(null, "v2", "", "  ").random(rnd)
                        val got = coordinator.reschedule(id, sendAt, text)
                        val want = oracle.reschedule(owner, id, sendAt, text)
                        assertEquals(want, got, "$where reschedule id=<$id> sendAt=$sendAt text=<$text>")
                    }
                    4 -> {
                        val id = (backend.scheduled.keys + listOf("missing", "", "sch_99")).random(rnd)
                        val got = coordinator.beginImmediateSend(id)
                        val want = oracle.beginImmediateSend(owner, id)
                        assertEquals(want, got, "$where beginImmediateSend id=<$id>")
                    }
                    5 -> {
                        val id = (backend.scheduled.keys + listOf("missing", "", "sch_99")).random(rnd)
                        coordinator.completeImmediateSend(id)
                        oracle.completeImmediateSend(owner, id)
                    }
                    else -> {
                        val id = (backend.scheduled.keys + listOf("missing", "", "sch_99")).random(rnd)
                        coordinator.restoreImmediateSend(id)
                        oracle.restoreImmediateSend(owner, id)
                    }
                }
                assertStateMatches(backend, oracle, where)
                // Pure reads must agree with the oracle's rows too.
                assertEquals(
                    oracle.rows.values.filter { it.ownerUserId == trimOracle(owner) }.sortedBy { it.id },
                    coordinator.listAllScheduled().sortedBy { it.id },
                    "$where listAllScheduled",
                )
                assertEquals(
                    oracle.rows.values.filter { it.ownerUserId == trimOracle(owner) && it.chatId == "chat-1" }.sortedBy { it.id },
                    coordinator.listScheduled("chat-1").sortedBy { it.id },
                    "$where listScheduled",
                )
            }
        }
    }

    @Test
    fun reminderRandomOracle() {
        val rnd = Random(215002)
        repeat(200) { iter ->
            val backend = FakeBackend()
            val owner = ownerPool.random(rnd)
            val now = listOf(100_000L, 1_000_000L, 0L).random(rnd)
            var reminderSeq = 0
            val coordinator = ConversationScheduleCoordinator(
                ownerUserId = { owner },
                backend = backend,
                now = { now },
                reminderId = { "rem_${++reminderSeq}" },
            )
            val oracle = ScheduleOracle(backend, now = now)
            repeat(rnd.nextInt(1, 7)) { step ->
                val where = "iter=$iter step=$step owner=<$owner> now=$now"
                when (rnd.nextInt(4)) {
                    0 -> {
                        val req = MessageReminderRequest(
                            chatId = chatPool.random(rnd),
                            messageId = listOf("msg-1", "msg-2", "", "  ").random(rnd),
                            messagePreview = listOf(
                                "hello world", "  padded preview  ", "x".repeat(100),
                                "", "   ", "a".repeat(79), "b".repeat(81),
                            ).random(rnd),
                            remindAtMillis = listOf(
                                now + 30_000L, now + 300_000L, now + 40L * 24 * 60 * 60 * 1000,
                                now - 1_000L, now + 60_000L, Long.MAX_VALUE,
                            ).random(rnd),
                        )
                        val got = coordinator.scheduleReminder(req)
                        val want = oracle.scheduleReminder(owner, req)
                        assertEquals(want, got, "$where scheduleReminder req=$req")
                        assertEquals(oracle.reminderSeq, reminderSeq, "$where reminderSeq")
                    }
                    1 -> {
                        val chatId = chatPool.random(rnd)
                        assertEquals(
                            oracle.listReminders(owner, chatId),
                            coordinator.listReminders(chatId),
                            "$where listReminders chat=<$chatId>",
                        )
                    }
                    2 -> {
                        val id = (backend.reminders.keys + listOf("missing", "", "rem_99")).random(rnd)
                        coordinator.cancelReminder(id)
                        oracle.cancelReminder(owner, id)
                    }
                    else -> {
                        val chatId = chatPool.random(rnd)
                        coordinator.clearReminders(chatId)
                        oracle.clearReminders(owner, chatId)
                    }
                }
                assertStateMatches(backend, oracle, where)
            }
        }
    }

    @Test
    fun faultInjectionPinnedOracle() {
        // Blank owner: every mutating call reports SESSION_MISSING, reads stay empty.
        val blankBackend = FakeBackend()
        val blank = ConversationScheduleCoordinator(
            ownerUserId = { "   " }, backend = blankBackend, now = { 10_000L },
        )
        val blankOracle = ScheduleOracle(blankBackend, now = 10_000L)
        val req = ScheduledMessageRequest("chat-1", "peer-1", "hi", 60_000L, false)
        assertEquals(
            ConversationScheduleResult.Failure(ConversationScheduleFailure.SESSION_MISSING),
            blank.queue(req),
        )
        assertEquals(blankOracle.queue("   ", req), blank.queue(req))
        assertEquals(
            ConversationScheduleResult.Failure(ConversationScheduleFailure.SESSION_MISSING),
            blank.cancel("sch_1"),
        )
        assertEquals(
            ConversationScheduleResult.Failure(ConversationScheduleFailure.SESSION_MISSING),
            blank.cancelAll("chat-1"),
        )
        assertEquals(
            ConversationScheduleResult.Failure(ConversationScheduleFailure.SESSION_MISSING),
            blank.reschedule("sch_1", 90_000L, "v2"),
        )
        assertEquals(
            ConversationScheduleResult.Failure(ConversationScheduleFailure.SESSION_MISSING),
            blank.beginImmediateSend("sch_1"),
        )
        assertEquals(
            ConversationScheduleResult.Failure(ConversationScheduleFailure.SESSION_MISSING),
            blank.scheduleReminder(MessageReminderRequest("chat-1", "msg-1", "p", 400_000L)),
        )
        assertTrue(blank.listAllScheduled().isEmpty())
        assertTrue(blank.listScheduled("chat-1").isEmpty())
        assertTrue(blank.listReminders("chat-1").isEmpty())
        assertTrue(blankBackend.scheduled.isEmpty())
        assertTrue(blankBackend.scheduledJobs.isEmpty())

        // Invalid text: blank is rejected, 5000 chars are truncated-valid.
        val backend = FakeBackend()
        val coordinator = ConversationScheduleCoordinator(
            ownerUserId = { "user-1" }, backend = backend, now = { 10_000L },
        )
        val oracle = ScheduleOracle(backend, now = 10_000L)
        for (bad in listOf("", "   ", "\t\n")) {
            val got = coordinator.queue(req.copy(text = bad))
            val want = oracle.queue("user-1", req.copy(text = bad))
            assertEquals(want, got, "text=<$bad>")
            assertEquals(
                ConversationScheduleResult.Failure(ConversationScheduleFailure.INVALID_REQUEST), got,
            )
        }
        val longGot = coordinator.queue(req.copy(text = "x".repeat(5000)))
        assertTrue(longGot is ConversationScheduleResult.Success, "5000 chars truncate to valid")
        assertEquals(oracle.queue("user-1", req.copy(text = "x".repeat(5000))), longGot)
        assertEquals("x".repeat(5000), (longGot as ConversationScheduleResult.Success).value.text)
        assertEquals(
            ConversationScheduleResult.Failure(ConversationScheduleFailure.INVALID_REQUEST),
            coordinator.queue(req.copy(chatId = "  ")),
        )

        // Per-chat limit: chat-1 already holds the 5000-char row above, so 55
        // more fill it to 56; the 57th fails, chat-2 still takes.
        repeat(ScheduledMessagePolicy.MAX_PENDING_PER_CHAT - 1) { i ->
            val r = coordinator.queue(req.copy(chatId = "chat-1", text = "t$i"))
            assertTrue(r is ConversationScheduleResult.Success, "fill $i")
        }
        val limitOracle = ScheduleOracle(backend, now = 10_000L)
        limitOracle.rows.putAll(backend.scheduled)
        limitOracle.jobs.addAll(backend.scheduledJobs)
        limitOracle.addSeq = backend.addSeq
        assertEquals(
            ConversationScheduleResult.Failure(ConversationScheduleFailure.LIMIT_REACHED),
            coordinator.queue(req.copy(chatId = "chat-1", text = "one too many")),
        )
        assertEquals(
            limitOracle.queue("user-1", req.copy(chatId = "chat-1", text = "one too many")),
            coordinator.queue(req.copy(chatId = "chat-1", text = "one too many")),
        )
        assertTrue(coordinator.queue(req.copy(chatId = "chat-2", text = "other chat")) is ConversationScheduleResult.Success)

        // Faults, one at a time, each with the exact rollback the oracle predicts.
        val boom = RuntimeException("db down")
        val cancelBoom = RuntimeException("worker gone")
        fun freshPair(): Pair<FakeBackend, ConversationScheduleCoordinator> {
            val b = FakeBackend()
            val c = ConversationScheduleCoordinator(
                ownerUserId = { "user-1" }, backend = b, now = { 10_000L },
            )
            val queued = c.queue(req)
            assertTrue(queued is ConversationScheduleResult.Success)
            return b to c
        }
        fun freshOracle(b: FakeBackend): ScheduleOracle {
            val o = ScheduleOracle(b, now = 10_000L)
            o.rows.putAll(b.scheduled)
            o.jobs.addAll(b.scheduledJobs)
            o.addSeq = b.addSeq
            return o
        }

        run {
            val (b, c) = freshPair()
            b.failAddScheduled = boom
            val o = freshOracle(b)
            val got = c.queue(req.copy(chatId = "chat-9"))
            assertEquals(ConversationScheduleResult.Failure(ConversationScheduleFailure.STORAGE, boom), got)
            assertEquals(o.queue("user-1", req.copy(chatId = "chat-9")), got)
            assertStateMatches(b, o, "failAdd")
        }
        run {
            val b = FakeBackend()
            val c = ConversationScheduleCoordinator(
                ownerUserId = { "user-1" }, backend = b, now = { 10_000L },
            )
            b.returnNullOnAdd = true
            val o = ScheduleOracle(b, now = 10_000L)
            val got = c.queue(req)
            assertEquals(ConversationScheduleResult.Failure(ConversationScheduleFailure.STORAGE), got)
            assertEquals(o.queue("user-1", req), got)
            assertTrue(b.scheduled.isEmpty())
        }
        run {
            val (b, c) = freshPair()
            b.failScheduleJob = boom
            val o = freshOracle(b)
            val got = c.queue(req.copy(chatId = "chat-9"))
            assertEquals(ConversationScheduleResult.Failure(ConversationScheduleFailure.STORAGE, boom), got)
            assertEquals(o.queue("user-1", req.copy(chatId = "chat-9")), got)
            assertTrue(b.scheduled.none { it.value.chatId == "chat-9" }, "compensating remove must clean the row")
            assertStateMatches(b, o, "failScheduleJob")
        }
        run {
            val (b, c) = freshPair()
            val id = b.scheduled.keys.single()
            b.failCancelJob = cancelBoom
            val o = freshOracle(b)
            // cancel: row is gone, so a throwing cancelJob still reports Success,
            // but the job stays because the throw happened before the removal.
            val got = c.cancel(id)
            assertTrue(got is ConversationScheduleResult.Success)
            assertEquals(o.cancel("user-1", id), got)
            assertNull(b.scheduled[id])
            assertTrue(id in b.scheduledJobs, "cancelJob threw before removing the job")
            assertStateMatches(b, o, "failCancelJob on cancel")
        }
        run {
            val (b, c) = freshPair()
            val id = b.scheduled.keys.single()
            b.failCancelJob = cancelBoom
            val o = freshOracle(b)
            val got = c.beginImmediateSend(id)
            assertEquals(ConversationScheduleResult.Failure(ConversationScheduleFailure.STORAGE, cancelBoom), got)
            assertEquals(o.beginImmediateSend("user-1", id), got)
            assertTrue(id in b.scheduledJobs, "failed begin keeps the job")
            assertStateMatches(b, o, "failCancelJob on begin")
        }
        run {
            val (b, c) = freshPair()
            val id = b.scheduled.keys.single()
            b.failRescheduleJob = boom
            val o = freshOracle(b)
            val got = c.reschedule(id, 90_000L, "v2")
            assertEquals(ConversationScheduleResult.Failure(ConversationScheduleFailure.STORAGE, boom), got)
            assertEquals(o.reschedule("user-1", id, 90_000L, "v2"), got)
            assertEquals("hi", b.scheduled[id]?.text, "rollback restores the previous text")
            assertEquals(60_000L, b.scheduled[id]?.sendAtMillis)
            assertStateMatches(b, o, "failRescheduleJob")
        }
        run {
            val (b, c) = freshPair()
            val id = b.scheduled.keys.single()
            b.failUpdateScheduled = boom
            val o = freshOracle(b)
            val got = c.reschedule(id, 90_000L, "v2")
            assertEquals(ConversationScheduleResult.Failure(ConversationScheduleFailure.STORAGE, boom), got)
            assertEquals(o.reschedule("user-1", id, 90_000L, "v2"), got)
            assertEquals("hi", b.scheduled[id]?.text, "failed update leaves the row untouched")
            assertStateMatches(b, o, "failUpdateScheduled")
        }
        run {
            val (b, c) = freshPair()
            val id = b.scheduled.keys.single()
            b.returnNullOnUpdate = true
            val o = freshOracle(b)
            val got = c.reschedule(id, 90_000L, "v2")
            assertEquals(ConversationScheduleResult.Failure(ConversationScheduleFailure.INVALID_REQUEST), got)
            assertEquals(o.reschedule("user-1", id, 90_000L, "v2"), got)
            assertStateMatches(b, o, "returnNullOnUpdate")
        }
        run {
            val (b, c) = freshPair()
            val id = b.scheduled.keys.single()
            b.failRemoveScheduled = boom
            val o = freshOracle(b)
            val got = c.cancel(id)
            assertEquals(ConversationScheduleResult.Failure(ConversationScheduleFailure.STORAGE, boom), got)
            assertEquals(o.cancel("user-1", id), got)
            assertTrue(id in b.scheduled, "failed remove keeps the row")
            assertStateMatches(b, o, "failRemoveScheduled")
        }
        run {
            val (b, c) = freshPair()
            b.failClearScheduled = boom
            val o = freshOracle(b)
            val got = c.cancelAll("chat-1")
            assertEquals(ConversationScheduleResult.Failure(ConversationScheduleFailure.STORAGE, boom), got)
            assertEquals(o.cancelAll("user-1", "chat-1"), got)
            assertTrue(b.scheduled.isNotEmpty())
            assertStateMatches(b, o, "failClearScheduled")
        }
        run {
            // Missing rows: cancel -> NOT_FOUND, reschedule/begin -> NOT_FOUND,
            // blank cancel id -> INVALID_REQUEST, blank reschedule id -> NOT_FOUND.
            val b = FakeBackend()
            val c = ConversationScheduleCoordinator(
                ownerUserId = { "user-1" }, backend = b, now = { 10_000L },
            )
            val o = ScheduleOracle(b, now = 10_000L)
            assertEquals(
                ConversationScheduleResult.Failure(ConversationScheduleFailure.NOT_FOUND),
                c.cancel("sch_1"),
            )
            assertEquals(o.cancel("user-1", "sch_1"), c.cancel("sch_1"))
            assertEquals(
                ConversationScheduleResult.Failure(ConversationScheduleFailure.INVALID_REQUEST),
                c.cancel("  "),
            )
            assertEquals(
                ConversationScheduleResult.Failure(ConversationScheduleFailure.NOT_FOUND),
                c.reschedule("sch_1", 90_000L, "v2"),
            )
            assertEquals(
                ConversationScheduleResult.Failure(ConversationScheduleFailure.NOT_FOUND),
                c.beginImmediateSend("sch_1"),
            )
            assertEquals(
                ConversationScheduleResult.Failure(ConversationScheduleFailure.NOT_FOUND),
                c.reschedule("", 90_000L, "v2"),
            )
            assertEquals(ConversationScheduleResult.Success(0), c.cancelAll("chat-1"))
            assertEquals(o.cancelAll("user-1", "chat-1"), c.cancelAll("chat-1"))
        }

        // Reminders: clamp window, preview trim/take(80), faults, expiry filter.
        run {
            val b = FakeBackend()
            var seq = 0
            val c = ConversationScheduleCoordinator(
                ownerUserId = { "user-1" }, backend = b, now = { 100_000L },
                reminderId = { "rem_${++seq}" },
            )
            val o = ScheduleOracle(b, now = 100_000L)
            assertEquals(
                ConversationScheduleResult.Failure(ConversationScheduleFailure.INVALID_REQUEST),
                c.scheduleReminder(MessageReminderRequest("", "msg-1", "p", 400_000L)),
            )
            assertEquals(
                ConversationScheduleResult.Failure(ConversationScheduleFailure.INVALID_REQUEST),
                c.scheduleReminder(MessageReminderRequest("chat-1", "  ", "p", 400_000L)),
            )
            // Below the 60s floor clamps up, above the 30d ceiling clamps down.
            val low = c.scheduleReminder(
                MessageReminderRequest("chat-1", "m-low", "  low preview  ", 100_000L + 30_000L),
            )
            assertTrue(low is ConversationScheduleResult.Success)
            assertEquals(100_000L + 60_000L, (low as ConversationScheduleResult.Success).value.remindAtMillis)
            assertEquals("low preview", low.value.messagePreview)
            assertEquals(o.scheduleReminder("user-1", MessageReminderRequest("chat-1", "m-low", "  low preview  ", 100_000L + 30_000L)), low)
            val high = c.scheduleReminder(
                MessageReminderRequest("chat-1", "m-high", "x".repeat(100), 100_000L + 40L * 24 * 60 * 60 * 1000),
            )
            assertTrue(high is ConversationScheduleResult.Success)
            assertEquals(100_000L + MessageReminderPolicy.MAX_DELAY_MS, (high as ConversationScheduleResult.Success).value.remindAtMillis)
            assertEquals("x".repeat(80), high.value.messagePreview)
            assertEquals(o.scheduleReminder("user-1", MessageReminderRequest("chat-1", "m-high", "x".repeat(100), 100_000L + 40L * 24 * 60 * 60 * 1000)), high)
            // listReminders sorts by remindAt; expired rows are hidden.
            assertEquals(listOf("m-low", "m-high"), c.listReminders("chat-1").map { it.messageId })
            assertEquals(o.listReminders("user-1", "chat-1"), c.listReminders("chat-1"))
            c.cancelReminder("rem_1")
            o.cancelReminder("user-1", "rem_1")
            assertEquals(listOf("m-high"), c.listReminders("chat-1").map { it.messageId })
            assertFalse("rem_1" in b.reminderJobs)
            c.clearReminders("chat-1")
            o.clearReminders("user-1", "chat-1")
            assertTrue(c.listReminders("chat-1").isEmpty())
            assertTrue(b.reminderJobs.isEmpty())
            assertStateMatches(b, o, "reminder pinned")
        }
        run {
            // Reminder faults: upsert throws -> STORAGE, nothing stored;
            // scheduleReminderJob throws -> STORAGE, reminder rolled back.
            val b = FakeBackend()
            var seq = 0
            val c = ConversationScheduleCoordinator(
                ownerUserId = { "user-1" }, backend = b, now = { 100_000L },
                reminderId = { "rem_${++seq}" },
            )
            b.failUpsertReminder = boom
            val o = ScheduleOracle(b, now = 100_000L)
            val got = c.scheduleReminder(MessageReminderRequest("chat-1", "m1", "p", 400_000L))
            assertEquals(ConversationScheduleResult.Failure(ConversationScheduleFailure.STORAGE, boom), got)
            assertEquals(o.scheduleReminder("user-1", MessageReminderRequest("chat-1", "m1", "p", 400_000L)), got)
            assertTrue(b.reminders.isEmpty())
            assertTrue(b.reminderJobs.isEmpty())
            b.failUpsertReminder = null
            b.failScheduleReminderJob = boom
            val got2 = c.scheduleReminder(MessageReminderRequest("chat-1", "m2", "p", 400_000L))
            assertEquals(ConversationScheduleResult.Failure(ConversationScheduleFailure.STORAGE, boom), got2)
            assertEquals(o.scheduleReminder("user-1", MessageReminderRequest("chat-1", "m2", "p", 400_000L)), got2)
            assertTrue(b.reminders.isEmpty(), "failed job scheduling rolls the reminder back")
            assertTrue(b.reminderJobs.isEmpty())
            assertStateMatches(b, o, "reminder faults")
        }
        run {
            // Two-phase immediate send: begin pauses the job but keeps the row,
            // restore re-schedules, complete deletes the row and the job.
            val b = FakeBackend()
            val c = ConversationScheduleCoordinator(
                ownerUserId = { "user-1" }, backend = b, now = { 10_000L },
            )
            val queued = c.queue(req) as ConversationScheduleResult.Success
            val item = queued.value
            val o = ScheduleOracle(b, now = 10_000L)
            o.rows.putAll(b.scheduled)
            o.jobs.addAll(b.scheduledJobs)
            o.addSeq = b.addSeq
            assertTrue(item.id in b.scheduledJobs)
            assertEquals(o.beginImmediateSend("user-1", item.id), c.beginImmediateSend(item.id))
            assertTrue(item.id in b.scheduled, "row stays during staging")
            assertFalse(item.id in b.scheduledJobs, "job paused")
            c.restoreImmediateSend(item.id)
            o.restoreImmediateSend("user-1", item.id)
            assertTrue(item.id in b.scheduledJobs, "restore re-schedules the job")
            c.beginImmediateSend(item.id)
            o.beginImmediateSend("user-1", item.id)
            c.completeImmediateSend(item.id)
            o.completeImmediateSend("user-1", item.id)
            assertNull(b.scheduled[item.id])
            assertFalse(item.id in b.scheduledJobs)
            assertStateMatches(b, o, "two-phase")
        }
    }
}
