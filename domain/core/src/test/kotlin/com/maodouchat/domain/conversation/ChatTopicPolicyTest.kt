package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChatTopicPolicyTest {

    private fun msg(
        id: String,
        content: String,
        timestamp: Long,
        replyToId: String? = null,
    ): Message {
        return Message(
            id = id,
            chatId = "chat-1",
            senderId = "user-1",
            content = content,
            type = MessageType.TEXT,
            meta = MessageMeta(replyToId = replyToId),
            timestamp = timestamp,
        )
    }

    @Test
    fun `createTopic normalizes whitespace, rejects invalid drafts, and deduplicates ids`() {
        val empty = ChatTopicStoreData()
        assertEquals(
            ChatTopicValidationError.BLANK_TITLE,
            ChatTopicPolicy.createTopic(empty, "   ", "📌", 10L) { "t1" }.error,
        )
        assertEquals(
            ChatTopicValidationError.TITLE_TOO_LONG,
            ChatTopicPolicy.createTopic(empty, "a".repeat(ChatTopicPolicy.MAX_TITLE_LENGTH + 1), "📌", 10L) { "t1" }.error,
        )

        val created = ChatTopicPolicy.createTopic(empty, "  Release   Plan ", "  ", 100L) { "t1" }
        assertTrue(created.isSuccess)
        assertEquals("Release Plan", created.topic?.title)
        assertEquals(ChatTopicPolicy.DEFAULT_ICON_EMOJI, created.topic?.iconEmoji)

        val duplicate = ChatTopicPolicy.createTopic(created.data, "release plan", "💡", 200L) { "t2" }
        assertEquals(ChatTopicValidationError.DUPLICATE_TITLE, duplicate.error)

        val collidingId = ChatTopicPolicy.createTopic(created.data, "QA", "❓", 200L) { "t1" }
        assertTrue(collidingId.isSuccess)
        assertEquals("t1_1", collidingId.topic?.id)
    }

    @Test
    fun `createTopic enforces per chat topic cap`() {
        val seedTopics = (1..ChatTopicPolicy.MAX_TOPICS_PER_CHAT).map { index ->
            ChatTopic(id = "t$index", title = "Topic $index", createdAtMs = index.toLong(), updatedAtMs = index.toLong())
        }
        val result = ChatTopicPolicy.createTopic(
            data = ChatTopicStoreData(topics = seedTopics),
            title = "Overflow",
            nowMs = 999L,
            idGenerator = { "overflow" },
        )
        assertEquals(ChatTopicValidationError.LIMIT_REACHED, result.error)
    }

    @Test
    fun `updateTopic supports self rename and rejects missing or colliding titles`() {
        val initial = ChatTopicStoreData(
            topics = listOf(
                ChatTopic(id = "t1", title = "General", iconEmoji = "💬", createdAtMs = 1L, updatedAtMs = 1L),
                ChatTopic(id = "t2", title = "Design", iconEmoji = "💡", createdAtMs = 2L, updatedAtMs = 2L),
            ),
        )
        assertEquals(
            ChatTopicValidationError.NOT_FOUND,
            ChatTopicPolicy.updateTopic(initial, "missing", "Valid", "💬", 3L).error,
        )
        assertEquals(
            ChatTopicValidationError.DUPLICATE_TITLE,
            ChatTopicPolicy.updateTopic(initial, "t1", "design", "💬", 3L).error,
        )
        val renamed = ChatTopicPolicy.updateTopic(initial, "t1", "general", "📢", 5L)
        assertTrue(renamed.isSuccess)
        assertEquals("general", renamed.topic?.title)
        assertEquals("📢", renamed.topic?.iconEmoji)
        assertEquals(5L, renamed.topic?.updatedAtMs)
    }

    @Test
    fun `pinning sorts ahead of unpinned and close toggles state`() {
        val initial = ChatTopicStoreData(
            topics = listOf(
                ChatTopic(id = "t1", title = "Older", updatedAtMs = 10L),
                ChatTopic(id = "t2", title = "Newer", updatedAtMs = 20L),
            ),
        )
        val pinned = ChatTopicPolicy.togglePinned(initial, "t1", 15L)
        assertTrue(pinned.isSuccess)
        assertEquals(listOf("t1", "t2"), pinned.data.topics.map { it.id })

        val closed = ChatTopicPolicy.toggleClosed(pinned.data, "t2", 25L)
        assertTrue(closed.isSuccess)
        assertTrue(closed.data.topics.first { it.id == "t2" }.isClosed)
        assertFalse(closed.data.topics.first { it.id == "t1" }.isClosed)
    }

    @Test
    fun `deleteTopic removes topic and cascades message assignments`() {
        val initial = ChatTopicStoreData(
            topics = listOf(
                ChatTopic(id = "t1", title = "Alpha"),
                ChatTopic(id = "t2", title = "Beta"),
            ),
            messageTopicIds = mapOf("m1" to "t1", "m2" to "t2", "m3" to "t1"),
        )
        val deleted = ChatTopicPolicy.deleteTopic(initial, "t1")
        assertEquals(listOf("t2"), deleted.topics.map { it.id })
        assertEquals(mapOf("m2" to "t2"), deleted.messageTopicIds)
    }

    @Test
    fun `assignMessage enforces cap, ignores unknown topics, and supports unassign`() {
        val topic = ChatTopic(id = "t1", title = "Alpha", updatedAtMs = 1L)
        val initial = ChatTopicStoreData(topics = listOf(topic))
        assertEquals(initial, ChatTopicPolicy.assignMessage(initial, "m1", "unknown", 10L))

        val assigned = ChatTopicPolicy.assignMessage(initial, "m1", "t1", 20L)
        assertEquals("t1", assigned.messageTopicIds["m1"])
        assertEquals(20L, assigned.topics.first().updatedAtMs)

        val unassigned = ChatTopicPolicy.assignMessage(assigned, "m1", null, 30L)
        assertTrue(unassigned.messageTopicIds.isEmpty())

        val fullAssignments = (1..ChatTopicPolicy.MAX_ASSIGNMENTS_PER_CHAT)
            .associate { index -> "m$index" to "t1" }
        val capped = ChatTopicPolicy.assignMessage(
            ChatTopicStoreData(topics = listOf(topic), messageTopicIds = fullAssignments),
            "newest",
            "t1",
            100L,
        )
        assertEquals(ChatTopicPolicy.MAX_ASSIGNMENTS_PER_CHAT, capped.messageTopicIds.size)
        assertEquals("t1", capped.messageTopicIds["newest"])
        assertNull(capped.messageTopicIds["m1"])
    }

    @Test
    fun `resolveTopicForMessage inherits reply chains, respects overrides, and guards cycles`() {
        val alpha = ChatTopic(id = "alpha", title = "Alpha", updatedAtMs = 10L)
        val beta = ChatTopic(id = "beta", title = "Beta", updatedAtMs = 20L)
        val root = msg("m1", "Root", 1L)
        val reply = msg("m2", "Reply", 2L, replyToId = "m1")
        val nestedOverride = msg("m3", "Moved", 3L, replyToId = "m2")
        val cycleA = msg("c1", "Cycle A", 4L, replyToId = "c2")
        val cycleB = msg("c2", "Cycle B", 5L, replyToId = "c1")
        val messages = listOf(root, reply, nestedOverride, cycleA, cycleB)
        val byId = messages.associateBy { it.id }

        val data = ChatTopicStoreData(
            topics = listOf(alpha, beta),
            messageTopicIds = mapOf("m1" to "alpha", "m3" to "beta"),
        )
        assertEquals("alpha", ChatTopicPolicy.resolveTopicForMessage(data, "m1", byId)?.id)
        assertEquals("alpha", ChatTopicPolicy.resolveTopicForMessage(data, "m2", byId)?.id)
        assertEquals("beta", ChatTopicPolicy.resolveTopicForMessage(data, "m3", byId)?.id)
        assertNull(ChatTopicPolicy.resolveTopicForMessage(data, "c1", byId))

        val alphaMessages = ChatTopicPolicy.messagesInTopic(data, "alpha", messages)
        assertEquals(listOf("m1", "m2"), alphaMessages.map { it.id })

        val summaries = ChatTopicPolicy.summarizeTopics(data, messages) { it.content }
        val alphaSummary = summaries.first { it.topic.id == "alpha" }
        assertEquals(2, alphaSummary.messageCount)
        assertEquals(2L, alphaSummary.latestTimestampMs)
        assertEquals("Reply", alphaSummary.latestMessagePreview)
    }

    @Test
    fun `json codec round trips and strips malformed or dangling entries`() {
        val original = ChatTopicStoreData(
            topics = listOf(
                ChatTopic(id = "t1", title = "Pinned", iconEmoji = "📌", isPinned = true, isClosed = false, createdAtMs = 1L, updatedAtMs = 9L),
                ChatTopic(id = "t2", title = "Archive", iconEmoji = "📋", isPinned = false, isClosed = true, createdAtMs = 2L, updatedAtMs = 5L),
            ),
            messageTopicIds = mapOf("m1" to "t1", "m2" to "t2"),
        )
        val encoded = ChatTopicJsonPolicy.encodeChatData(original)
        assertEquals(original, ChatTopicJsonPolicy.decodeChatData(encoded))

        assertEquals(ChatTopicStoreData(), ChatTopicJsonPolicy.decodeChatData("{not json"))

        val dirty = """{"topics":[{"id":"t1","title":"Keep"},{"id":"","title":"Drop"}],"messageTopicIds":{"m1":"t1","m2":"ghost"}}"""
        val decoded = ChatTopicJsonPolicy.decodeChatData(dirty)
        assertNotNull(decoded)
        assertEquals(listOf("t1"), decoded.topics.map { it.id })
        assertEquals(mapOf("m1" to "t1"), decoded.messageTopicIds)
    }

    @Test
    fun `permission helpers distinguish local mode, managers, members, muted, and closed topics`() {
        assertTrue(ChatTopicPolicy.canManageTopics(isSyncedGroup = false, myMemberRole = "MEMBER"))
        assertTrue(ChatTopicPolicy.canManageTopics(isSyncedGroup = true, myMemberRole = "owner"))
        assertTrue(ChatTopicPolicy.canManageTopics(isSyncedGroup = true, myMemberRole = "ADMIN"))
        assertFalse(ChatTopicPolicy.canManageTopics(isSyncedGroup = true, myMemberRole = "MEMBER"))
        assertFalse(ChatTopicPolicy.canManageTopics(isSyncedGroup = true, myMemberRole = null))

        assertTrue(ChatTopicPolicy.canAssignMessage(true, "ADMIN", "admin", "other", isMuted = true))
        assertTrue(ChatTopicPolicy.canAssignMessage(true, "MEMBER", "u1", "u1", isMuted = false))
        assertFalse(ChatTopicPolicy.canAssignMessage(true, "MEMBER", "u1", "u2", isMuted = false))
        assertFalse(ChatTopicPolicy.canAssignMessage(true, "MEMBER", "u1", "u1", isMuted = true))

        assertTrue(ChatTopicPolicy.canUnassignMessage(true, "OWNER", "o1", "u2", isMuted = true, topicIsClosed = true))
        assertTrue(ChatTopicPolicy.canUnassignMessage(true, "MEMBER", "u1", "u1", isMuted = false, topicIsClosed = false))
        assertFalse(ChatTopicPolicy.canUnassignMessage(true, "MEMBER", "u1", "u1", isMuted = false, topicIsClosed = true))
        assertFalse(ChatTopicPolicy.canUnassignMessage(true, "MEMBER", "u1", "u1", isMuted = true, topicIsClosed = false))

        assertTrue(ChatTopicPolicy.canSelectTopic(isSyncedGroup = false, myMemberRole = "MEMBER", topicIsClosed = true))
        assertTrue(ChatTopicPolicy.canSelectTopic(isSyncedGroup = true, myMemberRole = "ADMIN", topicIsClosed = true))
        assertTrue(ChatTopicPolicy.canSelectTopic(isSyncedGroup = true, myMemberRole = "MEMBER", topicIsClosed = false))
        assertFalse(ChatTopicPolicy.canSelectTopic(isSyncedGroup = true, myMemberRole = "MEMBER", topicIsClosed = true))

        assertFalse(ChatTopicPolicy.canSendInTopic(isSyncedGroup = false, myMemberRole = "MEMBER", topicIsClosed = false, isMuted = false, isContactBlocked = true))
        assertTrue(ChatTopicPolicy.canSendInTopic(isSyncedGroup = false, myMemberRole = "MEMBER", topicIsClosed = true, isMuted = true))
        assertTrue(ChatTopicPolicy.canSendInTopic(isSyncedGroup = true, myMemberRole = "OWNER", topicIsClosed = true, isMuted = false))
        assertFalse(ChatTopicPolicy.canSendInTopic(isSyncedGroup = true, myMemberRole = "OWNER", topicIsClosed = false, isMuted = true))
        assertTrue(ChatTopicPolicy.canSendInTopic(isSyncedGroup = true, myMemberRole = "ADMIN", topicIsClosed = true, isMuted = false))
        assertTrue(ChatTopicPolicy.canSendInTopic(isSyncedGroup = true, myMemberRole = "MEMBER", topicIsClosed = false, isMuted = false))
        assertFalse(ChatTopicPolicy.canSendInTopic(isSyncedGroup = true, myMemberRole = "MEMBER", topicIsClosed = true, isMuted = false))
        assertFalse(ChatTopicPolicy.canSendInTopic(isSyncedGroup = true, myMemberRole = "MEMBER", topicIsClosed = false, isMuted = true))
    }

    @Test
    fun `visibleMessagesInTopic includes only own pending or failed topic messages without mutating summaries`() {
        val topic = ChatTopic(id = "t1", title = "Launch", updatedAtMs = 10L)
        val confirmed = msg("m1", "Confirmed", 1L).copy(status = MessageStatus.SENT)
        val ownSending = msg("m2", "Sending", 2L).copy(
            senderId = "u1",
            status = MessageStatus.SENDING,
            meta = MessageMeta(topicId = "t1"),
        )
        val ownFailed = msg("m3", "Failed", 3L).copy(
            senderId = "u1",
            status = MessageStatus.FAILED,
            meta = MessageMeta(topicId = "t1"),
        )
        val ownSentUnassigned = msg("m4", "MovedOut", 4L).copy(
            senderId = "u1",
            status = MessageStatus.SENT,
            meta = MessageMeta(topicId = "t1"),
        )
        val otherSending = msg("m5", "Other", 5L).copy(
            senderId = "u2",
            status = MessageStatus.SENDING,
            meta = MessageMeta(topicId = "t1"),
        )
        val all = listOf(confirmed, ownSending, ownFailed, ownSentUnassigned, otherSending)
        val data = ChatTopicStoreData(topics = listOf(topic), messageTopicIds = mapOf("m1" to "t1"))

        assertEquals(
            listOf("m1", "m2", "m3"),
            ChatTopicPolicy.visibleMessagesInTopic(data, "t1", all, currentUserId = "u1").map { it.id },
        )
        assertEquals(
            listOf("m1"),
            ChatTopicPolicy.messagesInTopic(data, "t1", all).map { it.id },
        )
        assertEquals(
            1,
            ChatTopicPolicy.summarizeTopics(data, all) { it.content }.single().messageCount,
        )
        assertTrue(ChatTopicPolicy.visibleMessagesInTopic(data, "missing", all, currentUserId = "u1").isEmpty())
    }

    @Test
    fun `mergeReadState is monotonic for watermarks and handles tie unread count and LWW markedUnread`() {
        val localRead = ChatTopicReadState(
            topicId = "t1",
            lastReadMessageId = "m1",
            lastReadTimestampMs = 100L,
            markedUnread = false,
            unreadCount = 0,
            firstUnreadMessageId = null,
            updatedAtMs = 100L,
        )
        val newIncomingSameUpdatedAt = localRead.copy(unreadCount = 2, firstUnreadMessageId = "m2")
        val mergedIncoming = ChatTopicPolicy.mergeReadState(localRead, newIncomingSameUpdatedAt)
        assertEquals(2, mergedIncoming?.unreadCount)
        assertEquals("m2", mergedIncoming?.firstUnreadMessageId)

        val localMarkedUnread = localRead.copy(markedUnread = true, updatedAtMs = 200L)
        val staleSnapshot = localRead.copy(markedUnread = false, unreadCount = 0, updatedAtMs = 150L)
        val preservedUnread = ChatTopicPolicy.mergeReadState(localMarkedUnread, staleSnapshot)
        assertTrue(preservedUnread?.markedUnread == true)
        assertEquals("m1", preservedUnread?.lastReadMessageId)

        val siblingReadAhead = ChatTopicReadState(
            topicId = "t1",
            lastReadMessageId = "m3",
            lastReadTimestampMs = 300L,
            markedUnread = false,
            unreadCount = 0,
            firstUnreadMessageId = null,
            updatedAtMs = 180L,
        )
        val advanced = ChatTopicPolicy.mergeReadState(localMarkedUnread, siblingReadAhead)
        assertEquals("m3", advanced?.lastReadMessageId)
        assertEquals(300L, advanced?.lastReadTimestampMs)
        assertFalse(advanced?.markedUnread == true)
        assertEquals(0, advanced?.unreadCount)
    }

    @Test
    fun `synced unread calculation uses server timestamps to avoid clock skew and excludes own messages`() {
        val topic = ChatTopic(id = "t1", title = "Ops", updatedAtMs = 500L)
        val m1 = msg("m1", "Old", timestamp = 900_000L).copy(senderId = "u2")
        val m2 = msg("m2", "Skewed incoming", timestamp = 50L).copy(senderId = "u2")
        val m3 = msg("m3", "Own message", timestamp = 1_000_000L).copy(senderId = "u1")
        val data = ChatTopicStoreData(
            topics = listOf(topic),
            messageTopicIds = mapOf("m1" to "t1", "m2" to "t1", "m3" to "t1"),
            messageMetaById = mapOf(
                "m1" to ChatTopicMessageMeta(senderUserId = "u2", serverTimestampMs = 100L),
                "m2" to ChatTopicMessageMeta(senderUserId = "u2", serverTimestampMs = 200L),
                "m3" to ChatTopicMessageMeta(senderUserId = "u1", serverTimestampMs = 300L),
            ),
            readStates = mapOf(
                "t1" to ChatTopicReadState(
                    topicId = "t1",
                    lastReadMessageId = "m1",
                    lastReadTimestampMs = 100L,
                    unreadCount = 1,
                    firstUnreadMessageId = "m2",
                    updatedAtMs = 100L,
                ),
            ),
        )
        val summary = ChatTopicPolicy.summarizeTopics(
            data = data,
            messages = listOf(m1, m2, m3),
            previewOf = { it.content },
            currentUserId = "u1",
            isSyncedGroup = true,
        ).single()
        assertEquals(1, summary.unreadCount)
        assertEquals("m2", summary.firstUnreadMessageId)
        assertTrue(summary.hasUnread)

        val readData = ChatTopicPolicy.markTopicReadLocal(
            data = data,
            topicId = "t1",
            messageId = "m2",
            timestampMs = 0L,
            nowMs = 400L,
            isSyncedGroup = true,
            messages = listOf(m1, m2, m3),
            currentUserId = "u1",
        )
        assertEquals(0, readData.readStates["t1"]?.unreadCount)
        assertEquals(200L, readData.readStates["t1"]?.lastReadTimestampMs)

        val unreadData = ChatTopicPolicy.markTopicUnreadLocal(
            data = readData,
            topicId = "t1",
            nowMs = 500L,
            messages = listOf(m1, m2, m3),
            isSyncedGroup = true,
        )
        assertTrue(unreadData.readStates["t1"]?.markedUnread == true)
        assertEquals(0, unreadData.readStates["t1"]?.unreadCount)
        assertEquals(1, ChatTopicPolicy.totalUnreadTopics(
            ChatTopicPolicy.summarizeTopics(unreadData, listOf(m1, m2, m3), { it.content }, "u1", true),
        ))
    }

    @Test
    fun `json codec round trips message meta and read states and cascades deletes`() {
        val original = ChatTopicStoreData(
            topics = listOf(
                ChatTopic(id = "t1", title = "Pinned", iconEmoji = "📌", isPinned = true, updatedAtMs = 9L),
                ChatTopic(id = "t2", title = "Archive", iconEmoji = "📋", isClosed = true, updatedAtMs = 5L),
            ),
            messageTopicIds = mapOf("m1" to "t1", "m2" to "t2"),
            messageMetaById = mapOf(
                "m1" to ChatTopicMessageMeta(senderUserId = "u2", serverTimestampMs = 100L),
                "m2" to ChatTopicMessageMeta(senderUserId = "u3", serverTimestampMs = 200L),
            ),
            readStates = mapOf(
                "t1" to ChatTopicReadState(
                    topicId = "t1",
                    lastReadMessageId = "m1",
                    lastReadTimestampMs = 100L,
                    markedUnread = true,
                    unreadCount = 3,
                    firstUnreadMessageId = "m9",
                    updatedAtMs = 300L,
                ),
            ),
        )
        val encoded = ChatTopicJsonPolicy.encodeChatData(original)
        assertEquals(original, ChatTopicJsonPolicy.decodeChatData(encoded))

        val deleted = ChatTopicPolicy.deleteTopic(original, "t1")
        assertNull(deleted.readStates["t1"])
        assertNull(deleted.messageMetaById["m1"])
        assertEquals("u3", deleted.messageMetaById["m2"]?.senderUserId)

        val unassigned = ChatTopicPolicy.assignMessage(deleted, "m2", null, 400L)
        assertTrue(unassigned.messageMetaById.isEmpty())
    }
}
