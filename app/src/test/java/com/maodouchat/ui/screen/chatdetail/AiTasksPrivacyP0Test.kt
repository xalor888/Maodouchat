package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import com.maodouchat.data.repository.AiTaskRepository
import com.maodouchat.data.repository.AppRepositories
import com.maodouchat.data.repository.ChatLockRepository
import com.maodouchat.data.repository.NotificationCenterRepository
import com.maodouchat.domain.messaging.SessionSnapshot
import com.maodouchat.network.TokenManager
import com.maodouchat.notification.NotificationCenterAccess
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.security.ChatLockSession
import com.maodouchat.security.SecretChatCapabilities
import com.maodouchat.session.CurrentSession
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiTasksPrivacyP0Test {

    private val mainDispatcher = StandardTestDispatcher()
    private val application = mockk<Application>(relaxed = true)
    private val aiTaskRepository = mockk<AiTaskRepository>(relaxed = true)
    private val chatLockRepository = mockk<ChatLockRepository>(relaxed = true)
    private val notificationRepository = mockk<NotificationCenterRepository>(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
        CurrentSession.override = { SessionSnapshot(token = "token-1", userId = "owner-1") }
        ChatLockSession.clearAll()
        mockkObject(AppRepositories)
        mockkObject(NotificationCenterAccess)
        mockkObject(BackgroundSessionGate)
        mockkObject(SecretChatCapabilities)
        mockkObject(TokenManager.Companion)
        every { AppRepositories.aiTasks(any()) } returns aiTaskRepository
        every { AppRepositories.chatLocks } returns chatLockRepository
        coEvery { AppRepositories.chatEntityOrNull(any()) } returns null
        coEvery { chatLockRepository.get(any()) } returns null
        every { NotificationCenterAccess.repository } returns notificationRepository
        every { BackgroundSessionGate.mayContinue(any()) } returns true
        every { TokenManager.getInstanceOrNull() } returns null
        every { aiTaskRepository.observeTasks(any()) } returns flowOf(emptyList())
    }

    @After
    fun tearDown() {
        CurrentSession.override = null
        ChatLockSession.clearAll()
        Dispatchers.resetMain()
        unmockkAll()
    }

    @Test
    fun `capability lookup exception renders locked instead of exposing tasks`() = runTest(mainDispatcher) {
        every { SecretChatCapabilities.forChat("chat-1") } throws IllegalStateException("db unavailable")

        val viewModel = AiTasksViewModel(
            application = application,
            savedStateHandle = SavedStateHandle(mapOf("chatId" to "chat-1")),
        )
        advanceUntilIdle()

        assertTrue(
            "能力查询失败时必须降级为锁定态",
            viewModel.uiState.value.isChatLocked == true
        )
        assertTrue(
            "锁定态不得展示任何 AI 任务",
            viewModel.uiState.value.tasks.isEmpty()
        )
        coVerify(exactly = 0) { notificationRepository.markAiTasksRead(any()) }
    }
}
