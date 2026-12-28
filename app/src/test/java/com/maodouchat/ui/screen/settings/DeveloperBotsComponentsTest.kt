package com.maodouchat.ui.screen.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.domain.messaging.BotUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class DeveloperBotsComponentsTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test
    fun `screen exposes headings refresh action and 48dp touch targets`() {
        var density = 1f
        compose.setContent {
            density = LocalDensity.current.density
            MaterialTheme {
                DeveloperBotsScreen(onBack = {})
            }
        }
        compose.waitForIdle()

        val headings = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .fetchSemanticsNodes()
        assertTrue("expected top bar and commands headings", headings.size >= 2)

        val backBounds = compose.onNodeWithContentDescription(str(R.string.common_back))
            .fetchSemanticsNode().touchBoundsInRoot
        val refreshBounds = compose.onNodeWithContentDescription(str(R.string.common_refresh))
            .fetchSemanticsNode().touchBoundsInRoot
        assertTrue("back width=${backBounds.width / density}", backBounds.width / density >= 47.9f)
        assertTrue("back height=${backBounds.height / density}", backBounds.height / density >= 47.9f)
        assertTrue("refresh width=${refreshBounds.width / density}", refreshBounds.width / density >= 47.9f)
        assertTrue("refresh height=${refreshBounds.height / density}", refreshBounds.height / density >= 47.9f)

        compose.onNodeWithText(str(R.string.developer_bots_load_failed)).assertIsDisplayed()
    }

    @Test
    fun `token once card dispatches copy and hide actions`() {
        var copied: String? = null
        var hidden = false
        compose.setContent {
            MaterialTheme {
                DeveloperBotTokenOnceCard(
                    token = "bot_secret_123",
                    onHide = { hidden = true },
                    onCopy = { copied = it },
                )
            }
        }

        compose.onNodeWithText("bot_secret_123").assertIsDisplayed()
        compose.onNodeWithText(str(R.string.common_copy)).performClick()
        assertEquals("bot_secret_123", copied)

        compose.onNodeWithText(str(R.string.developer_bots_token_hide)).performClick()
        assertTrue(hidden)
    }

    @Test
    fun `bot item card respects webAppUrl and enabled state`() {
        var bot by mutableStateOf(
            BotUi(
                id = "b1",
                name = "Helper",
                username = "helper_bot",
                tokenPrefix = "pfx_",
                webhookUrl = "https://example.invalid/hook",
                enabled = false,
                webAppUrl = "",
            ),
        )
        var openedMiniApp = false
        var openedChat = false

        compose.setContent {
            MaterialTheme {
                DeveloperBotItemCard(
                    bot = bot,
                    webhookDraft = bot.webhookUrl,
                    actionsEnabled = true,
                    webhookFieldEnabled = true,
                    onWebhookDraftChange = {},
                    onSaveWebhook = {},
                    onRotateToken = {},
                    onToggleEnabled = {},
                    onDelete = {},
                    onOpenMiniApp = { openedMiniApp = true },
                    onOpenChat = { openedChat = true },
                )
            }
        }

        compose.onNodeWithText(str(R.string.developer_bots_open_miniapp)).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.developer_bots_open_chat)).assertIsNotEnabled()
        compose.onNodeWithText(str(R.string.developer_bots_enable)).assertIsDisplayed()

        compose.runOnIdle {
            bot = bot.copy(enabled = true, webAppUrl = "https://miniapp.invalid")
        }
        compose.waitForIdle()

        compose.onNodeWithText(str(R.string.developer_bots_disable)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.developer_bots_open_miniapp)).assertIsDisplayed().performClick()
        compose.onNodeWithText(str(R.string.developer_bots_open_chat)).assertIsEnabled().performClick()
        assertTrue(openedMiniApp)
        assertTrue(openedChat)
    }

    @Test
    fun `delete dialog uses common_cancel and respects busy state`() {
        var busy by mutableStateOf(true)
        var dismissed = 0
        var confirmed = 0
        val bot = BotUi("b1", "Helper", "helper_bot", "pfx_", "", true)

        compose.setContent {
            MaterialTheme {
                DeveloperBotDeleteDialog(
                    bot = bot,
                    busy = busy,
                    onDismiss = { dismissed += 1 },
                    onConfirm = { confirmed += 1 },
                )
            }
        }

        compose.onNodeWithText(str(R.string.developer_bots_delete)).assertIsNotEnabled()
        compose.onNodeWithText(str(R.string.common_cancel)).assertIsNotEnabled()

        compose.runOnIdle { busy = false }
        compose.waitForIdle()

        compose.onNodeWithText(str(R.string.common_cancel)).assertIsEnabled().performClick()
        compose.onNodeWithText(str(R.string.developer_bots_delete)).assertIsEnabled().performClick()
        assertEquals(1, dismissed)
        assertEquals(1, confirmed)
    }
}
