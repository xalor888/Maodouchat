package com.maodouchat.data

import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.dao.ChatDao
import com.maodouchat.data.local.dao.ChatLockDao
import com.maodouchat.data.local.dao.MessageDao
import com.maodouchat.data.local.dao.MessageSearchDao
import com.maodouchat.data.local.entity.ChatLockEntity
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.data.repository.MessageSearchRepository
import com.maodouchat.security.ChatLockSession
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MessageSearchSecretChatTest {

    @Before
    fun setUp() {
        ChatLockSession.clearAll()
    }

    @After
    fun tearDown() {
        ChatLockSession.clearAll()
    }

    @Test
    fun `secret chat message deletes stale index and is never upserted`() = runTest {
        val database = mockk<AppDatabase>()
        val messageDao = mockk<MessageDao>()
        val searchDao = mockk<MessageSearchDao>()
        val chatDao = mockk<ChatDao>()
        every { database.messageDao() } returns messageDao
        every { database.messageSearchDao() } returns searchDao
        every { database.chatDao() } returns chatDao
        coEvery { chatDao.isSecretChat("secret-chat") } returns true
        coEvery { searchDao.deleteDocument("m1") } returns Unit

        val repo = MessageSearchRepository(database)
        val changed = repo.indexMessage(
            Message(id = "m1", chatId = "secret-chat", senderId = "u", content = "top secret", type = MessageType.TEXT)
        )

        assertFalse(changed)
        coVerify(exactly = 1) { searchDao.deleteDocument("m1") }
        coVerify(exactly = 0) { searchDao.upsertDocument(any()) }
        coVerify(exactly = 0) { searchDao.replaceDocument(any(), any()) }
    }

    @Test
    fun `preloaded secret chat ids skip per message dao lookup`() = runTest {
        val database = mockk<AppDatabase>()
        val messageDao = mockk<MessageDao>()
        val searchDao = mockk<MessageSearchDao>()
        val chatDao = mockk<ChatDao>()
        every { database.messageDao() } returns messageDao
        every { database.messageSearchDao() } returns searchDao
        every { database.chatDao() } returns chatDao
        coEvery { searchDao.deleteDocument("m1") } returns Unit

        val repo = MessageSearchRepository(database)
        repo.indexMessage(
            Message(id = "m1", chatId = "secret-chat", senderId = "u", content = "top secret", type = MessageType.TEXT),
            secretChatIds = setOf("secret-chat")
        )

        coVerify(exactly = 0) { chatDao.isSecretChat(any()) }
        coVerify(exactly = 1) { searchDao.deleteDocument("m1") }
    }

    @Test
    fun `normal chat message still enters index`() = runTest {
        val database = mockk<AppDatabase>()
        val messageDao = mockk<MessageDao>()
        val searchDao = mockk<MessageSearchDao>()
        val chatDao = mockk<ChatDao>()
        val chatLockDao = mockk<ChatLockDao>()
        every { database.messageDao() } returns messageDao
        every { database.messageSearchDao() } returns searchDao
        every { database.chatDao() } returns chatDao
        every { database.chatLockDao() } returns chatLockDao
        coEvery { chatDao.isSecretChat("normal-chat") } returns false
        coEvery { chatLockDao.get("normal-chat") } returns null
        coEvery { searchDao.getFingerprint("m2") } returns null
        coEvery { searchDao.replaceDocument(any(), any()) } returns Unit

        val repo = MessageSearchRepository(database)
        val changed = repo.indexMessage(
            Message(id = "m2", chatId = "normal-chat", senderId = "u", content = "hello", type = MessageType.TEXT)
        )

        assertTrue(changed)
        coVerify(exactly = 0) { searchDao.deleteDocument("m2") }
        coVerify(exactly = 1) { searchDao.replaceDocument(any(), any()) }
    }

    @Test
    fun `pin locked chat message deletes stale index and is never upserted`() = runTest {
        val database = mockk<AppDatabase>()
        val messageDao = mockk<MessageDao>()
        val searchDao = mockk<MessageSearchDao>()
        val chatDao = mockk<ChatDao>()
        val chatLockDao = mockk<ChatLockDao>()
        every { database.messageDao() } returns messageDao
        every { database.messageSearchDao() } returns searchDao
        every { database.chatDao() } returns chatDao
        every { database.chatLockDao() } returns chatLockDao
        coEvery { chatDao.isSecretChat("locked-chat") } returns false
        coEvery { chatLockDao.get("locked-chat") } returns ChatLockEntity(
            chatId = "locked-chat",
            pinHash = "pbkdf2-hash",
            salt = "salt",
        )
        coEvery { searchDao.deleteDocument("m-locked") } returns Unit
        coEvery { searchDao.getFingerprint("m-locked") } returns null
        coEvery { searchDao.replaceDocument(any(), any()) } returns Unit

        val changed = MessageSearchRepository(database).indexMessage(
            Message(
                id = "m-locked",
                chatId = "locked-chat",
                senderId = "u",
                content = "pin protected plaintext",
                type = MessageType.TEXT,
            )
        )

        assertFalse("PIN 锁定会话不得写入全局搜索索引", changed)
        coVerify(exactly = 1) { searchDao.deleteDocument("m-locked") }
        coVerify(exactly = 0) { searchDao.replaceDocument(any(), any()) }
    }

    @Test
    fun `lock lookup exception fails closed instead of indexing`() = runTest {
        val database = mockk<AppDatabase>()
        val messageDao = mockk<MessageDao>()
        val searchDao = mockk<MessageSearchDao>()
        val chatDao = mockk<ChatDao>()
        val chatLockDao = mockk<ChatLockDao>()
        every { database.messageDao() } returns messageDao
        every { database.messageSearchDao() } returns searchDao
        every { database.chatDao() } returns chatDao
        every { database.chatLockDao() } returns chatLockDao
        coEvery { chatDao.isSecretChat("locked-chat") } returns false
        coEvery { chatLockDao.get("locked-chat") } throws IllegalStateException("db unavailable")
        coEvery { searchDao.deleteDocument("m-locked") } returns Unit
        coEvery { searchDao.getFingerprint("m-locked") } returns null
        coEvery { searchDao.replaceDocument(any(), any()) } returns Unit

        val changed = MessageSearchRepository(database).indexMessage(
            Message(
                id = "m-locked",
                chatId = "locked-chat",
                senderId = "u",
                content = "pin state unknown",
                type = MessageType.TEXT,
            )
        )

        assertFalse("锁定态查询失败时必须按锁定处理，不得写索引", changed)
        coVerify(exactly = 1) { searchDao.deleteDocument("m-locked") }
        coVerify(exactly = 0) { searchDao.replaceDocument(any(), any()) }
    }
}
