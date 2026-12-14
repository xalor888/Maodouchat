package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.domain.messaging.ConversationPrivacyCapabilities
import com.maodouchat.security.SecretChatCapabilities
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

class ChatDetailAiPrivacyP0Test {

    @Before
    fun setUp() {
        mockkObject(SecretChatCapabilities)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `blank active chat id fails closed for ai intents`() {
        val viewModel = mockk<ChatDetailViewModel>()
        every { viewModel.activeChatId } returns ""
        every { viewModel.chatId } returns ""
        every { viewModel._uiState } returns MutableStateFlow(
            ChatDetailUiState(isSecretChat = false)
        )

        assertFalse(
            "没有可查询的真实会话时，AI 入口不得按未锁定放行",
            viewModel.isAiAllowed()
        )
    }

    @Test
    fun `capability lookup exception fails closed for ai intents`() {
        val viewModel = mockk<ChatDetailViewModel>()
        every { viewModel.activeChatId } returns "locked-chat"
        every { viewModel.chatId } returns "locked-chat"
        every { SecretChatCapabilities.forChat("locked-chat") } throws IllegalStateException("db unavailable")

        assertFalse(
            "真实 PIN 状态查询失败时必须拒绝 AI 入口",
            viewModel.isAiAllowed()
        )
    }

    @Test
    fun `locked normal chat is rejected for ai intents`() {
        val viewModel = mockk<ChatDetailViewModel>()
        every { viewModel.activeChatId } returns "locked-chat"
        every { viewModel.chatId } returns "locked-chat"
        every { SecretChatCapabilities.forChat("locked-chat") } returns
            ConversationPrivacyCapabilities(isSecretChat = false, isLocked = true)

        assertFalse(
            "普通会话配了 PIN 且当前未解锁时，AI 入口必须拒绝",
            viewModel.isAiAllowed()
        )
    }
}
