package com.maodouchat.ui.component

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.theme.LightChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 统一引用块（UnifiedBubbleChrome.BubbleReplyQuoteBlock）渲染回归：
 * 作者名 + 摘要 + 点击回跳，作者为空时只渲染摘要。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BubbleReplyQuoteBlockTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun rendersAuthorAndPreviewAndForwardsClick() {
        var clicks = 0
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                val tokens = rememberBubblePaletteColors(isOwnMessage = false)
                BubbleReplyQuoteBlock(
                    quotedSender = "ReplyB",
                    quotedPreview = "原始消息摘要",
                    isOwnMessage = false,
                    tokens = tokens,
                    onClick = { clicks++ },
                )
            }
        }
        compose.onNodeWithText("ReplyB").assertIsDisplayed()
        compose.onNodeWithText("原始消息摘要").assertIsDisplayed()
        compose.onNodeWithText("原始消息摘要").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun blankAuthorRendersPreviewOnly() {
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                val tokens = rememberBubblePaletteColors(isOwnMessage = true)
                BubbleReplyQuoteBlock(
                    quotedSender = "",
                    quotedPreview = "无作者摘要",
                    isOwnMessage = true,
                    tokens = tokens,
                    onClick = null,
                )
            }
        }
        compose.onNodeWithText("无作者摘要").assertIsDisplayed()
    }
}
