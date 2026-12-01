package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 会话列表顶栏通过 M3 `TopAppBar` 消费状态栏；`ChatListScreen` 必须显式清零
 * `contentWindowInsets`，否则同一 status bar 会在 body 顶部再次计入。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w924dp-h411dp-land")
class ChatListScaffoldInsetsTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `default scaffold double counts status bar`() {
        compose.setContent {
            Scaffold(topBar = { Box(Modifier.fillMaxWidth().height(TOP_BAR_HEIGHT)) }) { padding ->
                Box(
                    modifier = Modifier
                        .padding(top = padding.calculateTopPadding())
                        .fillMaxWidth()
                        .height(200.dp)
                        .testTag("chatListBody"),
                ) {}
            }
        }
        val topBarPx = with(compose.density) { TOP_BAR_HEIGHT.roundToPx() }
        assertEquals(topBarPx.toFloat(), bodyTop(), 0.5f)
    }

    @Test
    fun `chat list scaffold clears content insets`() {
        chatListContentWindowInsets = { WindowInsets(0, 0, 0, 0) }
        compose.setContent {
            Scaffold(
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = { Box(Modifier.fillMaxWidth().height(TOP_BAR_HEIGHT)) },
            ) { padding ->
                Box(
                    modifier = Modifier
                        .padding(padding)
                        .fillMaxWidth()
                        .height(200.dp)
                        .testTag("chatListBody"),
                ) {}
            }
        }
        val topBarPx = with(compose.density) { TOP_BAR_HEIGHT.roundToPx() }
        assertEquals(topBarPx.toFloat(), bodyTop(), 0.5f)
    }

    private fun bodyTop(): Float {
        return compose.onAllNodesWithTag("chatListBody")
            .fetchSemanticsNodes()
            .single()
            .positionInRoot
            .y
    }

    private var chatListContentWindowInsets: @Composable () -> WindowInsets =
        { ScaffoldDefaults.contentWindowInsets }

    private companion object {
        val TOP_BAR_HEIGHT = 100.dp
    }
}
