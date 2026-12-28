package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertCountEquals
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.core.model.AiAuditLogResponse
import com.maodouchat.core.model.AiPrivacySettingsUiState
import com.maodouchat.core.model.Preset
import com.maodouchat.domain.messaging.LocalAiProtocol
import com.maodouchat.domain.messaging.LocalAiProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class AiPrivacyRefactorTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test
    fun `provider draft applies defaults and normalizes fields on save`() {
        val emptyDraft = AiProviderFormDraft.fromProvider(null)
        assertEquals(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, emptyDraft.protocol)
        assertEquals("2023-06-01", emptyDraft.anthropicVersion)
        assertEquals("{}", emptyDraft.extraHeadersJson)
        assertEquals("4096", emptyDraft.maxTokens)
        assertEquals("128000", emptyDraft.contextWindowTokens)
        assertEquals("24", emptyDraft.historyMessageLimit)
        assertEquals("120", emptyDraft.timeoutSeconds)
        assertTrue(emptyDraft.stream)

        val base = LocalAiProvider(
            id = "p1",
            name = "Fallback",
            baseUrl = "https://old.example.com",
            apiKey = "old",
            model = "old-model",
        )
        val normalized = AiProviderFormDraft(
            name = "   ",
            baseUrl = " https://api.example.com/v1/// ",
            model = " gpt-4o-mini ",
            apiKey = " sk-test ",
            protocol = LocalAiProtocol.ANTHROPIC_MESSAGES,
            organization = " org-1 ",
            anthropicVersion = "   ",
            extraHeadersJson = "  ",
            temperature = "not-a-number",
            topP = "0.85",
            maxTokens = "bad",
            contextWindowTokens = "64000",
            historyMessageLimit = "bad",
            timeoutSeconds = "45",
            stream = false,
            supportsVision = true,
        ).applyTo(base)

        assertEquals("Fallback", normalized.name)
        assertEquals("https://api.example.com/v1", normalized.baseUrl)
        assertEquals("gpt-4o-mini", normalized.model)
        assertEquals("sk-test", normalized.apiKey)
        assertEquals(LocalAiProtocol.ANTHROPIC_MESSAGES, normalized.protocol)
        assertEquals("org-1", normalized.organization)
        assertEquals("2023-06-01", normalized.anthropicVersion)
        assertEquals("{}", normalized.extraHeadersJson)
        assertNull(normalized.temperature)
        assertEquals(0.85, normalized.topP!!, 0.0001)
        assertEquals(4096, normalized.maxTokens)
        assertEquals(64000, normalized.contextWindowTokens)
        assertEquals(24, normalized.historyMessageLimit)
        assertEquals(45, normalized.timeoutSeconds)
        assertEquals(false, normalized.stream)
        assertEquals(true, normalized.supportsVision)
    }

    @Test
    fun `provider section swaps organization and anthropic version fields by protocol`() {
        var draft by mutableStateOf(AiProviderFormDraft())
        var saveClicks = 0
        var openClicks = 0
        compose.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AiPrivacyProviderSection(
                        draft = draft,
                        showOpenAgent = true,
                        onDraftChange = { draft = it },
                        onSave = { saveClicks += 1 },
                        onOpenAgent = { openClicks += 1 },
                    )
                }
            }
        }
        compose.onNodeWithText(str(R.string.agent_provider_organization))
            .performScrollTo()
            .assertIsDisplayed()
        compose.onAllNodesWithText(str(R.string.agent_provider_anthropic_version)).assertCountEquals(0)

        compose.onNodeWithText(str(R.string.agent_protocol_anthropic))
            .performScrollTo()
            .performClick()
        compose.waitForIdle()
        assertEquals(LocalAiProtocol.ANTHROPIC_MESSAGES, draft.protocol)
        compose.onNodeWithText(str(R.string.agent_provider_anthropic_version))
            .performScrollTo()
            .assertIsDisplayed()
        compose.onAllNodesWithText(str(R.string.agent_provider_organization)).assertCountEquals(0)

        compose.onNodeWithText(str(R.string.agent_provider_save))
            .performScrollTo()
            .performClick()
        compose.onNodeWithText(str(R.string.agent_open))
            .performScrollTo()
            .performClick()
        assertEquals(1, saveClicks)
        assertEquals(1, openClicks)
    }

    @Test
    fun `audit section filters logs when five or more entries exist`() {
        val logs = (1..5).map { index ->
            AiAuditLogResponse(
                id = "id_$index",
                feature = if (index == 5) "summarize" else "rewrite",
                status = "success",
                model = if (index == 5) "special-model" else "base-model",
                inputChars = index * 10,
                createdAt = 1_700_000_000_000L + index,
            )
        }
        compose.setContent {
            MaterialTheme {
                AiPrivacyAuditSection(
                    state = AiPrivacySettingsUiState(isLoading = false, auditLogs = logs),
                )
            }
        }
        compose.onNodeWithText(str(R.string.ai_privacy_history_unavailable_short)).assertIsNotEnabled()
        compose.onNodeWithText(str(R.string.ai_privacy_audit_search_hint)).performTextInput("special-model")
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.ai_feature_summarize)).assertIsDisplayed()
        compose.onAllNodesWithText(str(R.string.ai_feature_rewrite)).assertCountEquals(0)
    }

    @Test
    fun `writing style section reports preset and clear actions`() {
        var selectedPreset: String? = null
        var cleared = false
        compose.setContent {
            MaterialTheme {
                AiPrivacyWritingStyleSection(
                    state = AiPrivacySettingsUiState(
                        isLoading = false,
                        writingStyleEnabled = true,
                        writingStylePresetId = Preset.NONE.id,
                    ),
                    onEnabledChange = {},
                    onPresetSelect = { selectedPreset = it },
                    onCustomNoteChange = {},
                    onClear = { cleared = true },
                )
            }
        }
        compose.onNodeWithText(str(R.string.ai_privacy_writing_style)).assertIsOn()
        compose.onNodeWithText(str(R.string.ai_privacy_writing_style_preset_concise)).performClick()
        compose.onNodeWithText(str(R.string.ai_privacy_writing_style_clear)).performClick()
        assertEquals(Preset.CONCISE.id, selectedPreset)
        assertTrue(cleared)
    }
}
