package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 会话列表顶栏消费状态栏；生产 shell 必须显式使用零 inset 常量，
 * 防止同一 status bar 再被 Scaffold body 顶部计入。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w924dp-h411dp-land")
class ChatListScaffoldInsetsTest {

    @get:Rule
    val compose = createComposeRule()

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun `chat list production insets keep body below top bar`() {
        compose.setContent {
            Scaffold(
                contentWindowInsets = ChatListContentWindowInsets,
                topBar = {
                    TopAppBar(
                        title = { Text(PRODUCTION_TOP_BAR_TEXT) },
                        modifier = Modifier.testTag(TOP_BAR_TAG),
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                    )
                },
            ) { padding ->
                Box(
                    modifier = Modifier
                        .padding(top = padding.calculateTopPadding())
                        .fillMaxWidth()
                        .height(200.dp)
                        .testTag(BODY_TAG),
                ) {}
            }
        }

        compose.onNodeWithText(PRODUCTION_TOP_BAR_TEXT).assertIsDisplayed()
        val topBarBounds = compose.onNodeWithTag(TOP_BAR_TAG).getUnclippedBoundsInRoot()
        assertEquals(topBarBounds.bottom.value, bodyTop(), 0.5f)
    }

    @Test
    fun `104dp injected oracle shifts body by exactly 104dp`() {
        compose.setContent {
            Scaffold(
                contentWindowInsets = WindowInsets(top = INJECTED_TOP_INSET),
            ) { padding ->
                Box(
                    modifier = Modifier
                        .padding(top = padding.calculateTopPadding())
                        .fillMaxWidth()
                        .height(200.dp)
                        .testTag(BODY_TAG),
                ) {}
            }
        }

        assertEquals(injectedPx().toFloat(), bodyTop(), 0.5f)
    }

    @Test
    fun `production shells use their zero inset constants`() {
        val chatListSource = source("app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListScreen.kt")
        check(chatListSource.contains("contentWindowInsets = ChatListContentWindowInsets")) {
            "ChatListScreen must pass ChatListContentWindowInsets to Scaffold"
        }
        val chatDetailSource = source(
            "app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailContentPane.kt",
        )
        check(chatDetailSource.contains("contentWindowInsets = ZeroContentWindowInsets")) {
            "ChatDetailContentPane must pass ZeroContentWindowInsets to ChatDetailScaffold"
        }
    }

    private fun bodyTop(): Float = compose
        .onAllNodesWithTag(BODY_TAG)
        .fetchSemanticsNodes()
        .single()
        .positionInRoot
        .y

    private fun injectedPx(): Int = with(compose.density) { INJECTED_TOP_INSET.roundToPx() }

    private fun source(relativePath: String): String {
        val file = File(repoRoot(), relativePath)
        check(file.isFile) { "Source file missing: $relativePath" }
        return file.readText()
    }

    private fun repoRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null && !(File(dir, "settings.gradle.kts").isFile && File(dir, "app").isDirectory)) {
            dir = dir.parentFile
        }
        return requireNotNull(dir) { "Repository root not found" }
    }

    private companion object {
        const val BODY_TAG = "chatListBody"
        const val TOP_BAR_TAG = "chatListInsetsTopBarContainer"
        const val PRODUCTION_TOP_BAR_TEXT = "chatListInsetsTopBar"
        val INJECTED_TOP_INSET = 104.dp
    }
}
