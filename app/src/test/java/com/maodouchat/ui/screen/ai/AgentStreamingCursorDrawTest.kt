package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.RecomposeScope
import androidx.compose.runtime.currentRecomposeScope
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.perf.RecompositionCounter
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 流式光标闪烁不能重建文本。
 *
 * 改前光标是拼在 `AnnotatedString` 里的一个 `▍`，alpha 由无限动画驱动：每帧都重建
 * 整段 AnnotatedString、重新排版。改后文本是纯 String，光标在 `drawWithContent` 里
 * 按 `TextLayoutResult.getCursorRect` 画，动画值只在 draw lambda 里读。
 *
 * 测试环境的无限动画会被 ComposeTestRule 取消，所以这里用「手动写 alpha 30 次」复刻
 * 每帧写入：旧写法 30 次重组，新写法 0 次。再加一条生产结构守卫：气泡的文本节点必须
 * 恰好等于传入文本（不含光标字符）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentStreamingCursorDrawTest {

    @get:Rule
    val compose = createComposeRule()

    private val oldScopes = mutableSetOf<RecomposeScope>()
    private val newScopes = mutableSetOf<RecomposeScope>()

    /** 旧写法副本：alpha 读在组合体里，每次都重建 AnnotatedString。 */
    @Composable
    private fun LegacyAnimatedCursor(text: String) {
        oldScopes += currentRecomposeScope
        Text(
            text = buildAnnotatedString {
                append(text)
                withStyle(SpanStyle(color = Color.Black.copy(alpha = cursorAlpha.floatValue))) {
                    append("\u258D")
                }
            }
        )
    }

    /** 新写法副本：alpha 只在 draw 阶段读。 */
    @Composable
    private fun DrawPhaseCursor(text: String) {
        newScopes += currentRecomposeScope
        var layout: TextLayoutResult? = null
        Text(
            text = text,
            modifier = Modifier.drawWithContent {
                drawContent()
                val caret = layout?.getCursorRect(text.length) ?: return@drawWithContent
                drawRect(
                    color = Color.Black.copy(alpha = cursorAlpha.floatValue),
                    topLeft = caret.topLeft,
                    size = Size(2.dp.toPx(), caret.height)
                )
            },
            onTextLayout = { layout = it }
        )
    }

    private val cursorAlpha = mutableFloatStateOf(0.15f)

    @Test
    fun animatedAlphaNoLongerRecomposesTheBubble() {
        compose.setContent {
            MaterialTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    LegacyAnimatedCursor(text = "streaming answer with a tail")
                    DrawPhaseCursor(text = "streaming answer with a tail")
                }
            }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            // 复刻 600ms 往复动画在一秒内的帧写入。
            repeat(30) { frame ->
                cursorAlpha.floatValue = if (frame % 2 == 0) 0.15f else 1f
                compose.waitForIdle()
            }
            counter.scopeFilter = { it in oldScopes }
            assertEquals(
                "旧写法每帧重建 AnnotatedString，30 次写入至少 30 次重组",
                true,
                counter.scopeEnters >= 30,
            )
        }
    }

    @Test
    fun drawPhaseCursorDoesNotRecompose() {
        compose.setContent {
            MaterialTheme {
                DrawPhaseCursor(text = "streaming answer with a tail")
            }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.scopeFilter = { it in newScopes }
            counter.reset()
            repeat(30) { frame ->
                cursorAlpha.floatValue = if (frame % 2 == 0) 0.15f else 1f
                compose.waitForIdle()
            }
            assertEquals(
                "新写法 alpha 只在 draw 阶段读，30 次动画帧不该重组",
                0,
                counter.scopeEnters,
            )
        }
    }

    @Test
    fun productionBubbleKeepsTextExactWithoutCursorGlyph() {
        compose.setContent {
            MaterialTheme {
                AgentStreamingBubble(text = "streaming answer")
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("streaming answer").assertExists()
    }
}
