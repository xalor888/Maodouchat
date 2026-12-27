package com.maodouchat.domain.groups

import com.maodouchat.core.model.ChatDto
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.UserDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatDtoMappingTest {

    @Test
    fun toDomainChatPreservesAllSettingsAndGroupLimitFields() {
        val dto = ChatDto(
            id = "chat-1",
            participants = listOf(UserDto(id = "u1", name = "Alice", avatar = "a.png", email = "a@b.c", isOnline = true, status = "hi", lastSeen = 55L)),
            lastMessage = "hey",
            lastMessageType = "image",
            lastMessageTime = 1234L,
            unreadCount = 3,
            isGroup = true,
            chatType = "GROUP",
            groupName = "Team",
            groupAnnouncement = "Welcome",
            groupAvatar = "g.png",
            memberRevision = 9L,
            pinnedAt = 777L,
            notificationsMuted = true,
            archived = true,
            markedUnread = true,
            settingsUpdatedAt = 888L,
            disappearingMessageSeconds = 60,
            memberLimit = 250,
            memberLimitDefault = 500,
        )

        val chat = dto.toDomainChat()
        assertEquals("chat-1", chat.id)
        assertEquals("Alice", chat.participants.single().name)
        assertEquals(55L, chat.participants.single().lastSeen)
        assertEquals(MessageType.IMAGE, chat.lastMessageType)
        assertEquals(1234L, chat.lastMessageTime)
        assertEquals(3, chat.unreadCount)
        assertTrue(chat.isGroup)
        assertEquals("Team", chat.groupName)
        assertEquals("Welcome", chat.groupAnnouncement)
        assertEquals("g.png", chat.groupAvatar)
        assertEquals(9L, chat.memberRevision)
        assertEquals(777L, chat.pinnedAt)
        assertTrue(chat.notificationsMuted)
        assertTrue(chat.archived)
        assertTrue(chat.markedUnread)
        assertEquals(888L, chat.settingsUpdatedAt)
        assertEquals(60, chat.disappearingMessageSeconds)
        assertEquals(250, chat.memberLimit)
        assertEquals(500, chat.memberLimitDefault)
    }

    @Test
    fun toDomainChatFallsBackToTextForUnknownMessageType() {
        val chat = ChatDto(id = "chat-2", lastMessageType = "UNKNOWN_KIND").toDomainChat()
        assertEquals(MessageType.TEXT, chat.lastMessageType)
    }
}
