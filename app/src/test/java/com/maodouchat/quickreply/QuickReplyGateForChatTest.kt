package com.maodouchat.quickreply

import com.maodouchat.MaodouchatApp
import com.maodouchat.domain.messaging.ChatGateVerdict
import com.maodouchat.domain.messaging.ConversationPrivacyCapabilities
import com.maodouchat.network.TokenManager
import com.maodouchat.security.BackgroundSessionGate
import com.maodouchat.security.DefaultSecretConversationController
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * 定时消息 worker 在 IO 线程调用 gateForChat。冷启动时能力缓存可能尚未就绪，
 * 后台门禁必须走 getCapabilities() 查库，而不是同步 capabilities() 的 fail-closed 回退，
 * 否则正常会话会被误判成密聊并放弃发送。
 */
class QuickReplyGateForChatTest {

    private val app = mockk<MaodouchatApp>(relaxed = true)
    private val controller = mockk<DefaultSecretConversationController>(relaxed = true)
    private val tokenManager = mockk<TokenManager>()

    @Before
    fun setUp() {
        mockkObject(TokenManager.Companion)
        mockkObject(BackgroundSessionGate)
        every { TokenManager.getInstance(app) } returns tokenManager
        every { tokenManager.getToken() } returns "token"
        every { tokenManager.getUserId() } returns "owner-1"
        every { BackgroundSessionGate.mayContinue(any(), any(), any()) } returns true
        every { app.secretConversationController } returns controller
        // 冷启动缓存未就绪时同步入口会 fail-closed；后台门禁不得走到这里。
        every { controller.capabilities(any()) } returns
            ConversationPrivacyCapabilities(isSecretChat = true, isLocked = true)
    }

    @After
    fun tearDown() {
        unmockkAll()
    }

    @Test
    fun `cold capability cache still allows normal chat and rejects real secret chat`() = runTest {
        coEvery { controller.getCapabilities("normal-1") } returns
            ConversationPrivacyCapabilities(isSecretChat = false, isLocked = false)
        coEvery { controller.getCapabilities("secret-1") } returns
            ConversationPrivacyCapabilities(isSecretChat = true, isLocked = false)

        assertEquals(
            ChatGateVerdict.Allowed,
            QuickReplyPolicy.gateForChat(app, "normal-1", "owner-1"),
        )
        assertEquals(
            ChatGateVerdict.Rejected("secret_chat"),
            QuickReplyPolicy.gateForChat(app, "secret-1", "owner-1"),
        )

        // 正/负对照都来自 suspend 查库入口；同步 fail-closed 入口一次都不能碰。
        coVerify(exactly = 1) { controller.getCapabilities("normal-1") }
        coVerify(exactly = 1) { controller.getCapabilities("secret-1") }
        verify(exactly = 0) { controller.capabilities(any()) }
    }
}
