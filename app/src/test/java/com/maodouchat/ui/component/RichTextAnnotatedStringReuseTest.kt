package com.maodouchat.ui.component

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 气泡正文的 AnnotatedString 不能每次重组重建。
 *
 * 改前 `RichTextContent` 每次重组都把整段正文重新扫一遍（找 @ / URL），再重建
 * AnnotatedString 与它的 span 列表；带行尾时间戳的普通文本消息也一样。
 * 滚动时每个可见气泡每帧都在重组，这就是每帧的固定分配 + 扫描开销。
 *
 * 判据用实例同一性：正文、mention 集合、时间戳都没变时，必须复用同一个
 * AnnotatedString。`Text` 的语义不依赖实例，但下游的文本布局可以据此跳过重排。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RichTextAnnotatedStringReuseTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun unrelatedRecompositionReusesAnnotatedString() {
        var tick by mutableIntStateOf(0)
        val seen = mutableListOf<AnnotatedString>()

        compose.setContent {
            tick
            seen += rememberInlineTimestampedText(
                cleanText = "hello team",
                inlineTimeSuffix = "18:10",
                inlineTimeColor = Color.Gray,
            )
        }
        compose.waitForIdle()
        repeat(3) {
            tick++
            compose.waitForIdle()
        }

        assertTrue("至少应记录到两次重组", seen.size >= 2)
        assertTrue(
            "无关重组重建了正文 AnnotatedString——滚动时每帧都会重新扫描整段文本",
            seen.all { it === seen.first() },
        )
    }

    @Test
    fun changedTimestampProducesNewAnnotatedString() {
        var suffix by mutableIntStateOf(10)
        val seen = mutableListOf<AnnotatedString>()

        compose.setContent {
            seen += rememberInlineTimestampedText(
                cleanText = "hello",
                inlineTimeSuffix = "18:$suffix",
                inlineTimeColor = Color.Gray,
            )
        }
        compose.waitForIdle()
        suffix = 11
        compose.waitForIdle()

        assertTrue(
            "时间戳变了必须重建正文，否则会显示旧时间",
            seen.first() !== seen.last(),
        )
    }
}
