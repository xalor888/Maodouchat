package com.maodouchat.ui.component

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.messaging.ReplyPreview
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReplyQuoteBlockTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun rendersAuthorAndPreviewAndForwardsClick() {
        var clicks = 0
        compose.setContent {
            ReplyQuoteBlock(
                preview = ReplyPreview(senderName = "ReplyB", preview = "原始消息摘要"),
                isOwnMessage = false,
                onClick = { clicks++ },
            )
        }
        compose.onNodeWithText("ReplyB").assertIsDisplayed()
        compose.onNodeWithText("原始消息摘要").assertIsDisplayed()
        compose.onNodeWithText("原始消息摘要").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun blankAuthorRendersPreviewOnly() {
        compose.setContent {
            ReplyQuoteBlock(
                preview = ReplyPreview(senderName = "", preview = "无作者摘要"),
                isOwnMessage = true,
                onClick = null,
            )
        }
        compose.onNodeWithText("无作者摘要").assertIsDisplayed()
    }
}
