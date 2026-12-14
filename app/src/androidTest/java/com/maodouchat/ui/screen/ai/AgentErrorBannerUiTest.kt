package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 失败横幅的 UI 层：可重试要出「重试」按钮并真的回调，不可重试不出按钮。
 */
@RunWith(AndroidJUnit4::class)
class AgentErrorBannerUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int, vararg args: Any): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    @Test
    fun retryableFailureShowsRetryButtonAndFiresCallback() {
        var retries = 0
        compose.setContent {
            AgentErrorBanner(
                message = "模型接口 429: rate limit",
                reason = "模型限流",
                retryable = true,
                onRetry = { retries++ },
                onDismiss = {}
            )
        }
        compose.onNodeWithText(str(R.string.agent_error_retry)).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, retries)
    }

    @Test
    fun nonRetryableFailureHidesRetryButton() {
        compose.setContent {
            Column {
                AgentErrorBanner(
                    message = "模型接口 401: invalid api key",
                    reason = "鉴权失败",
                    retryable = false,
                    onRetry = {},
                    onDismiss = {}
                )
            }
        }
        compose.onNodeWithText(str(R.string.agent_error_no_retry_hint, "鉴权失败")).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.agent_error_retry)).assertDoesNotExist()
    }
}
