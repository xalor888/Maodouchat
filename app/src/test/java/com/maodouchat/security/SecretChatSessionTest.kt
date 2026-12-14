package com.maodouchat.security

import android.content.Context
import com.maodouchat.MaodouchatApp
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.dao.ChatDao
import com.maodouchat.data.local.dao.MessageSearchDao
import com.maodouchat.util.MediaCache
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test

class SecretChatSessionTest {

    private val context = mockk<Context>(relaxed = true)
    private val app = mockk<MaodouchatApp>(relaxed = true)
    private val database = mockk<AppDatabase>()
    private val chatDao = mockk<ChatDao>()
    private val messageSearchDao = mockk<MessageSearchDao>()

    @Before
    fun setUp() {
        SecretChatSession.clearSurfaceMarkers()
        every { context.applicationContext } returns app
        every { app.database } returns database
        every { database.chatDao() } returns chatDao
        every { database.messageSearchDao() } returns messageSearchDao
        coEvery { chatDao.listSecretChatIds() } returns listOf("secret-a", "secret-b")
        coEvery { messageSearchDao.deleteChatIndex(any()) } returns Unit
        mockkObject(MediaCache)
        every { MediaCache.deleteAllSecretChatMedia(context) } returns true
    }

    @After
    fun tearDown() {
        SecretChatSession.clearSurfaceMarkers()
        unmockkAll()
    }

    @Test
    fun `clearAllSurfaces wipes all secret media and every secret chat index`() = runBlocking {
        SecretChatSession.clearAllSurfaces(context)

        verify(exactly = 1) { MediaCache.deleteAllSecretChatMedia(context) }
        coVerify(exactly = 1) { messageSearchDao.deleteChatIndex("secret-a") }
        coVerify(exactly = 1) { messageSearchDao.deleteChatIndex("secret-b") }
    }
}
