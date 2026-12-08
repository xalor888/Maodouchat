package com.maodouchat.ai.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.ai.AiPrivacyPreferences
import com.maodouchat.domain.messaging.AgentErrorPresentationPolicy
import io.mockk.every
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
        MaodouInboxExtract.handled.value = emptySet()
    }

    @After
    fun tearDown() {
        MaodouInboxExtract.close()
        MaodouInboxExtract.handled.value = emptySet()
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

    @Test
    fun `handled keys toggle on and off`() {
        MaodouInboxExtract.toggleHandled("a")
        MaodouInboxExtract.toggleHandled("b")
        assertEquals(setOf("a", "b"), MaodouInboxExtract.handled.value)

        MaodouInboxExtract.toggleHandled("a")
        assertEquals(setOf("b"), MaodouInboxExtract.handled.value)
    }
}
