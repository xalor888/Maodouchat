package com.maodouchat.ui.screen.chatlist

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.component.highlightedText
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 会话行的标题/预览 AnnotatedString 必须按输入复用。
 *
 * 改前 `text = if (searchQuery.isNotBlank()) accentHighlightedText(...) else
 * AnnotatedString(...)` 直接写在组合体里：没有搜索时每次重组也新建 AnnotatedString；
 * 有搜索时除了 snippet 缓存，`buildAnnotatedString` 与 span 列表仍然每次重建。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatListRowTextReuseTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun noSearchReusesSameAnnotatedStringAcrossRecomposition() {
        var tick by mutableIntStateOf(0)
        val seen = mutableListOf<AnnotatedString>()

        compose.setContent {
            tick
            seen += rememberChatListRowText("Alice Chen", "")
        }
        compose.waitForIdle()
        repeat(3) {
            tick++
            compose.waitForIdle()
        }

        assertTrue("至少应记录到两次重组", seen.size >= 2)
        assertSame(
            "无搜索时无关重组重建了 AnnotatedString——滚动时每行每帧都会分配一次",
            seen.first(),
            seen.last(),
        )
    }

    @Test
    fun changedTextProducesNewAnnotatedString() {
        var text by mutableIntStateOf(0)
        val seen = mutableListOf<AnnotatedString>()

        compose.setContent {
            seen += rememberChatListRowText("row-$text", "")
        }
        compose.waitForIdle()
        text = 1
        compose.waitForIdle()

        assertNotSame("文本变了必须换 AnnotatedString", seen.first(), seen.last())
    }

    @Test
    fun highlightedTextIsReusedForSameQuery() {
        var tick by mutableIntStateOf(0)
        val seen = mutableListOf<AnnotatedString>()

        compose.setContent {
            tick
            seen += highlightedText(
                text = "Alice Chen",
                query = "ali",
                highlightColor = androidx.compose.ui.graphics.Color.Red,
                highlightBackground = androidx.compose.ui.graphics.Color.Yellow,
            )
        }
        compose.waitForIdle()
        repeat(3) {
            tick++
            compose.waitForIdle()
        }

        assertSame(
            "同一查询下无关重组重建了高亮 AnnotatedString",
            seen.first(),
            seen.last(),
        )
    }
}
