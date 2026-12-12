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
 * 未读摘要的前置门：AI 未开启、模型未配置都必须明确失败，不能开一个空面板。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouUnreadDigestTest {

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        MaodouUnreadDigest.close()
    }

    @After
    fun tearDown() {
        MaodouUnreadDigest.close()
        unmockkAll()
    }

    @Test
    fun `ai disabled fails before any read`() {
        mockkObject(AiPrivacyPreferences)
        every { AiPrivacyPreferences.userEnabled(any()) } returns false
        every { AiPrivacyPreferences.consentAccepted(any()) } returns false

        MaodouUnreadDigest.open(context)

        assertEquals(
            MaodouUnreadDigest.State.Failed(AgentErrorPresentationPolicy.Kind.DISABLED),
            MaodouUnreadDigest.state.value,
        )
    }

    @Test
    fun `missing provider fails before any read`() {
        mockkObject(AiPrivacyPreferences)
        every { AiPrivacyPreferences.userEnabled(any()) } returns true
        every { AiPrivacyPreferences.consentAccepted(any()) } returns true
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.activeProvider(any()) } returns null

        MaodouUnreadDigest.open(context)

        assertEquals(
            MaodouUnreadDigest.State.Failed(AgentErrorPresentationPolicy.Kind.PROVIDER_MISSING),
            MaodouUnreadDigest.state.value,
        )
    }

    @Test
    fun `close returns to idle`() {
        mockkObject(AiPrivacyPreferences)
        every { AiPrivacyPreferences.userEnabled(any()) } returns true
        every { AiPrivacyPreferences.consentAccepted(any()) } returns true
        mockkObject(LocalAiProviderStore)
        every { LocalAiProviderStore.activeProvider(any()) } returns null
        MaodouUnreadDigest.open(context)
        assertTrue(MaodouUnreadDigest.state.value !is MaodouUnreadDigest.State.Idle)

        MaodouUnreadDigest.close()

        assertEquals(MaodouUnreadDigest.State.Idle, MaodouUnreadDigest.state.value)
    }
}
