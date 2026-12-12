package com.maodouchat.ui.screen.ai

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.domain.messaging.AgentServiceMessagePolicy
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 首次使用没有可用模型时，欢迎页与错误横幅都能一键去设置。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentFirstRunSettingsEntryTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @After
    fun tearDown() {
        MaodouAgentService.errorMessage.value = null
    }

    @Test
    fun `unconfigured welcome pane offers a setup action`() {
        var opened = false
        compose.setContent {
            MaterialTheme {
                AgentWelcomePane(onPrompt = {}, onOpenSettings = { opened = true })
            }
        }

        compose.onNodeWithText(context.getString(R.string.ai_setup_needed_title)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.ai_setup_needed_action)).performClick()
        assertTrue(opened)
    }

    @Test
    fun `configuration error banner offers the settings action`() {
        var opened = false
        MaodouAgentService.errorMessage.value = AgentServiceMessagePolicy.MISSING_PROVIDER
        compose.setContent {
            MaterialTheme {
                AgentErrorBanner(onOpenSettings = { opened = true })
            }
        }

        compose.onNodeWithText(context.getString(R.string.agent_error_provider_missing)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.ai_setup_needed_action)).performClick()
        assertTrue(opened)
    }

    @Test
    fun `network failure does not pretend to be a configuration problem`() {
        MaodouAgentService.errorMessage.value = "Unable to resolve host"
        compose.setContent {
            MaterialTheme {
                AgentErrorBanner(onOpenSettings = {})
            }
        }

        compose.onNodeWithText(context.getString(R.string.agent_error_network)).assertIsDisplayed()
        assertTrue(
            compose.onAllNodesWithText(context.getString(R.string.ai_setup_needed_action))
                .fetchSemanticsNodes().isEmpty()
        )
    }
}
