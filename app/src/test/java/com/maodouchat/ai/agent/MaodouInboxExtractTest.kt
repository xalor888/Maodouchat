package com.maodouchat.ai.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.ai.AiPrivacyPreferences
import com.maodouchat.domain.messaging.AgentErrorPresentationPolicy
import com.maodouchat.domain.messaging.LocalAiProvider
import com.maodouchat.network.TokenManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 提取清单的前置门与本地勾选状态：AI 关闭 / 模型未配置必须在读库之前失败。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouInboxExtractTest {

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        MaodouInboxExtract.close()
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
        MaodouInboxExtract.close()
        MaodouInboxExtract.clearHandled()
        unmockkAll()
    }

    @Test
    fun `ai disabled fails before any read`() {
        mockkObject(AiPrivacyPreferences)
        every { AiPrivacyPreferences.userEnabled(any()) } returns false
        every { AiPrivacyPreferences.consentAccepted(any()) } returns false

        MaodouInboxExtract.open(context)

        assertEquals(
            MaodouInboxExtract.State.Failed(AgentErrorPresentationPolicy.Kind.DISABLED),
            MaodouInboxExtract.state.value,
        )
    }

    @Test
    fun `missing provider fails before any read`() {
        mockkObject(AiPrivacyPreferences)
        every { AiPrivacyPreferences.userEnabled(any()) } returns true
        every { AiPrivacyPreferences.consentAccepted(any()) } returns true
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.activeProvider(any()) } returns null

        MaodouInboxExtract.open(context)

        assertEquals(
            MaodouInboxExtract.State.Failed(AgentErrorPresentationPolicy.Kind.PROVIDER_MISSING),
            MaodouInboxExtract.state.value,
        )
    }

    @Test
    fun `handled keys toggle on and off`() {
        MaodouInboxExtract.toggleHandled(context, "a")
        MaodouInboxExtract.toggleHandled(context, "b")
        assertEquals(setOf("a", "b"), MaodouInboxExtract.handled.value)

        MaodouInboxExtract.toggleHandled(context, "a")
        assertEquals(setOf("b"), MaodouInboxExtract.handled.value)
    }

    @Test
    fun `close returns to idle`() {
        mockkObject(AiPrivacyPreferences)
        every { AiPrivacyPreferences.userEnabled(any()) } returns true
        every { AiPrivacyPreferences.consentAccepted(any()) } returns true
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.activeProvider(any()) } returns null
        MaodouInboxExtract.open(context)
        assertTrue(MaodouInboxExtract.state.value !is MaodouInboxExtract.State.Idle)

        MaodouInboxExtract.close()

        assertEquals(MaodouInboxExtract.State.Idle, MaodouInboxExtract.state.value)
    }

    /**
     * 第 19 轮欠账：`retry()` 清空 buildErrors 此前只有 close 的覆盖。
     * 直接调 retry 必须清掉旧失败提示，并立刻进入 Loading（而不是停在旧状态）。
     */
    @Test
    fun `retry clears build failures and enters loading`() {
        mockkObject(AiPrivacyPreferences)
        every { AiPrivacyPreferences.userEnabled(any()) } returns true
        every { AiPrivacyPreferences.consentAccepted(any()) } returns true
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.activeProvider(any()) } returns
            mockk<LocalAiProvider>(relaxed = true) {
                every { apiKey } returns "key"
            }
        // 读侧不落真库：进入 Loading 后立刻以 Unavailable 收尾，断言只看调用瞬间的状态。
        mockkObject(AgentInboxReads)
        coEvery { AgentInboxReads.collect(any(), any(), any()) } returns
            AgentInboxReads.Result.Unavailable
        MaodouInboxExtract.buildErrors.value =
            mapOf("k1" to MaodouInboxExtract.BuildFailure.WRITE_FAILED)
        try {
            MaodouInboxExtract.retry(context)

            assertTrue("retry 必须清空旧失败", MaodouInboxExtract.buildErrors.value.isEmpty())
            assertTrue(
                "retry 必须重新进入 Loading，实际 ${MaodouInboxExtract.state.value}",
                MaodouInboxExtract.state.value is MaodouInboxExtract.State.Loading,
            )
        } finally {
            MaodouInboxExtract.close()
        }
    }

}
