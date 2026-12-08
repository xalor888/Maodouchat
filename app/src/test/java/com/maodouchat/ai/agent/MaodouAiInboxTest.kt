package com.maodouchat.ai.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.ai.AiPrivacyPreferences
import com.maodouchat.domain.messaging.AgentErrorPresentationPolicy
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 收件箱入口：一个入口打开摘要页签，切页签只触发对应任务的加载，关闭同时清掉两个页签。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouAiInboxTest {

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        MaodouAiInbox.close()
        MaodouInboxExtract.clearHandled()
        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(any()) } returns mockk(relaxed = true) {
            every { getUserId() } returns "u1"
        }
        context.getSharedPreferences("ai_inbox_handled", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @After
    fun tearDown() {
        MaodouAiInbox.close()
        MaodouInboxExtract.clearHandled()
        unmockkAll()
    }

    private fun mockAiReadyWithoutProvider() {
        mockkObject(AiPrivacyPreferences)
        every { AiPrivacyPreferences.userEnabled(any()) } returns true
        every { AiPrivacyPreferences.consentAccepted(any()) } returns true
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.activeProvider(any()) } returns null
    }

    @Test
    fun `open starts on digest and selecting extract loads the second task`() {
        mockAiReadyWithoutProvider()

        MaodouAiInbox.open(context)

        assertTrue(MaodouAiInbox.state.value.open)
        assertEquals(MaodouAiInbox.Tab.DIGEST, MaodouAiInbox.state.value.tab)
        assertEquals(
            MaodouUnreadDigest.State.Failed(AgentErrorPresentationPolicy.Kind.PROVIDER_MISSING),
            MaodouUnreadDigest.state.value,
        )
        assertEquals(MaodouInboxExtract.State.Idle, MaodouInboxExtract.state.value)

        MaodouAiInbox.select(context, MaodouAiInbox.Tab.EXTRACT)

        assertEquals(MaodouAiInbox.Tab.EXTRACT, MaodouAiInbox.state.value.tab)
        assertEquals(
            MaodouInboxExtract.State.Failed(AgentErrorPresentationPolicy.Kind.PROVIDER_MISSING),
            MaodouInboxExtract.state.value,
        )
    }

    @Test
    fun `close resets both tabs and the panel`() {
        mockAiReadyWithoutProvider()
        MaodouAiInbox.open(context)
        MaodouAiInbox.select(context, MaodouAiInbox.Tab.EXTRACT)

        MaodouAiInbox.close()

        assertFalse(MaodouAiInbox.state.value.open)
        assertEquals(MaodouUnreadDigest.State.Idle, MaodouUnreadDigest.state.value)
        assertEquals(MaodouInboxExtract.State.Idle, MaodouInboxExtract.state.value)
    }

    @Test
    fun `toggle handled reaches the extract task`() {
        MaodouAiInbox.toggleHandled(context, "k")

        assertEquals(setOf("k"), MaodouInboxExtract.handled.value)
    }
}
