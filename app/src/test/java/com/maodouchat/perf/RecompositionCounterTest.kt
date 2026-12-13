package com.maodouchat.perf

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 计数器自身的回归：它是本轮所有「重组少了多少」结论的度量工具，坏了必须当场变红。
 *
 * 用最简单的两行文本做对照：
 * - 空闲（无状态变化）重组次数必须是 0——否则读数里混进了动画/时钟噪声；
 * - 写一次状态，必须真的进入若干 scope；
 * - 写 N 次，读数必须随 N 增长（单调），否则它对「改前/改后」没有分辨力。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RecompositionCounterTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun idleCompositionDoesNotCountAnyScopeEnter() {
        var tick by mutableIntStateOf(0)
        compose.setContent {
            Column {
                Text("tick=$tick")
                Text("static")
            }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            compose.waitForIdle()
            compose.waitForIdle()
            assertEquals("空闲重组不该计入任何 scope 进入", 0, counter.scopeEnters)
            assertEquals("空闲重组不该计入任何标脏", 0, counter.invalidations)
        }
    }

    @Test
    fun stateWriteIsCountedAndGrowsWithWrites() {
        var tick by mutableIntStateOf(0)
        compose.setContent {
            Column {
                Text("tick=$tick")
                Text("static")
            }
        }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)

            counter.reset()
            tick++
            compose.waitForIdle()
            val oneWrite = counter.scopeEnters
            assertTrue("一次状态写必须真的进入至少一个 scope，实际 $oneWrite", oneWrite >= 1)

            counter.reset()
            repeat(5) {
                tick++
                compose.waitForIdle()
            }
            val fiveWrites = counter.scopeEnters
            assertTrue(
                "5 次状态写的 scope 进入数（$fiveWrites）必须大于 1 次的（$oneWrite）——否则计数器没有分辨力",
                fiveWrites > oneWrite,
            )
        }
    }

    @Test
    fun resetClearsPreviousWindow() {
        var tick by mutableIntStateOf(0)
        compose.setContent { Text("tick=$tick") }
        compose.waitForIdle()
        RecompositionCounter().use { counter ->
            counter.attach(compose)
            tick++
            compose.waitForIdle()
            counter.reset()
            assertEquals(0, counter.scopeEnters)
            assertEquals(0, counter.invalidations)
            assertEquals(0, counter.compositions)
        }
    }
}
