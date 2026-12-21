package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiSettingsSyncPolicyTest {

    @Test
    fun `remote wins only when it is newer than the last local edit`() {
        assertTrue(AiSettingsSyncPolicy.shouldApplyRemote(localDirtyAt = 0, remoteUpdatedAt = 10))
        assertTrue(AiSettingsSyncPolicy.shouldApplyRemote(localDirtyAt = 9, remoteUpdatedAt = 10))
        assertFalse(AiSettingsSyncPolicy.shouldApplyRemote(localDirtyAt = 10, remoteUpdatedAt = 10))
        assertFalse(AiSettingsSyncPolicy.shouldApplyRemote(localDirtyAt = 11, remoteUpdatedAt = 10))
        assertFalse(AiSettingsSyncPolicy.shouldApplyRemote(localDirtyAt = 0, remoteUpdatedAt = 0))
    }

    @Test
    fun `system prompt and model are trimmed and capped`() {
        assertEquals("回答简洁", AiSettingsSyncPolicy.normalizeSystemPrompt("  回答简洁  "))
        assertEquals("", AiSettingsSyncPolicy.normalizeSystemPrompt("   "))
        assertEquals(4000, AiSettingsSyncPolicy.normalizeSystemPrompt("x".repeat(5000)).length)
        assertEquals("gpt-4o", AiSettingsSyncPolicy.normalizeModel(" gpt-4o "))
        assertEquals(200, AiSettingsSyncPolicy.normalizeModel("m".repeat(300)).length)
    }

    @Test
    fun `sampling values are clamped to the shared provider range`() {
        assertEquals(2.0, AiSettingsSyncPolicy.clampTemperature(9.0))
        assertEquals(0.0, AiSettingsSyncPolicy.clampTemperature(-1.0))
        assertNull(AiSettingsSyncPolicy.clampTemperature(null))
        assertEquals(1.0, AiSettingsSyncPolicy.clampTopP(3.0))
        assertEquals(16, AiSettingsSyncPolicy.clampMaxTokens(1))
        assertEquals(128_000, AiSettingsSyncPolicy.clampMaxTokens(999_999))
    }

    @Test
    fun `applying remote settings never touches endpoint or credentials`() {
        val local = LocalAiProvider(
            id = "p1",
            name = "Mine",
            baseUrl = "https://example.test/v1",
            apiKey = "sk-local",
            model = "old-model",
            temperature = 0.1,
            topP = null,
            maxTokens = 1_024,
        )
        val applied = AiSettingsApplyPolicy.apply(local, " new-model ", 0.7, 0.8, 2_048)
        assertEquals("new-model", applied.model)
        assertEquals(0.7, applied.temperature)
        assertEquals(0.8, applied.topP)
        assertEquals(2_048, applied.maxTokens)
        assertEquals(local.baseUrl, applied.baseUrl)
        assertEquals(local.apiKey, applied.apiKey)
        assertEquals(local.id, applied.id)
    }
}
