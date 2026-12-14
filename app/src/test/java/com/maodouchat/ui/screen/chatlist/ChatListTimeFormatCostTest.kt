package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 会话行时间戳不能随无关重组重算。
 *
 * `rememberFormattedChatTime` 名字里有 remember，但改前每次重组都新建 2~4 个 `Calendar`
 * 与 `SimpleDateFormat`。滚动时每个可见行都在重组，这就是每帧的固定分配开销。
 *
 * 判据用重组计数器的**增量**：同样写 5 次无关状态，改前每次都会重新格式化，
 * 所以行内 scope 的进入次数与「每次写都重算」正相关；改后只应统计到行外层的重组。
 * 更直接、也更稳的断言是时间格式化本身的调用次数——这里用可观测的等价代理：
 * 同一个时间戳在多次无关重组里必须返回**同一个字符串实例**（remember 命中）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ChatListTimeFormatCostTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun unrelatedRecompositionReusesFormattedTimeString() {
        var tick by mutableIntStateOf(0)
        val seen = mutableListOf<String>()

        compose.setContent {
            Column {
                tick
                val formatted = rememberFormattedChatTime(1_700_000_000_000L)
                seen += formatted
                Text(formatted)
            }
        }
        compose.waitForIdle()
        repeat(3) {
            tick++
            compose.waitForIdle()
        }

        assertTrue("至少应记录到两次重组，实际 ${seen.size}", seen.size >= 2)
        // 每次重组都新算会得到内容相同但**实例不同**的 String（SimpleDateFormat.format
        // 每次 new 一个 String）。remember 命中时拿到的就是同一个实例。
        val first = seen.first()
        assertTrue(
            "无关重组重新格式化了时间戳（每次重组都新建 Calendar/SimpleDateFormat）",
            seen.all { it === first },
        )
    }

    @Test
    fun zeroTimestampStillRendersEmpty() {
        compose.setContent {
            val formatted = rememberFormattedChatTime(0L)
            Text("[$formatted]")
        }
        compose.waitForIdle()
        compose.onNodeWithText("[]").assertExists()
    }

}
