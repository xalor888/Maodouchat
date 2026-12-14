package com.maodouchat.ui.screen.ai

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.perf.RecompositionCounter
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 流式 token 只允许影响「流式气泡自己」，不允许每来一个 token 就重组整个 Agent 屏。
 *
 * 第 4 轮把「是否在流式」写成 `derivedStateOf { streamingText.value.isNotBlank() }` 并在
 * 组合体里读，本想只订阅布尔；但本仓 compose-runtime 1.11.1 的 `derivedStateOf` 在依赖
 * 每次写入时都会让读者失效（不管值是否变化），于是每个 token 仍然重组整个屏幕。
 * 修法同 GlassTopBar：`snapshotFlow` + `distinctUntilChanged` 写普通 state。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AgentStreamingRecompositionTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @After
    fun resetStreaming() {
        MaodouAgentService.streamingText.value = ""
    }

    @Test
    fun tokenStreamDoesNotRecomposeWholeAgentScreen() {
        compose.setContent {
            MaterialTheme {
                MaodouAgentScreen(onBack = {})
            }
        }
        compose.waitForIdle()

        RecompositionCounter().use { counter ->
            counter.attach(compose)
            counter.reset()
            repeat(10) { index ->
                MaodouAgentService.streamingText.value += "t$index "
                compose.waitForIdle()
            }
            val perToken = counter.scopeEnters / 10f
            println(
                "BASELINE agent streaming: enters=${counter.scopeEnters} " +
                    "compositions=${counter.compositions} perToken=$perToken"
            )
            assertTrue(
                "每个流式 token 的平均 scope 进入数（$perToken，含流式气泡自身的文本重排）" +
                    "超出上限 $PER_TOKEN_ENTER_CAP",
                perToken <= PER_TOKEN_ENTER_CAP,
            )
            assertTrue(
                "10 个 token 触发了 ${counter.compositions} 次组合；改前是 20 次（整屏 + 气泡各一次），" +
                    "现在只允许气泡自己那一次",
                counter.compositions <= TOKEN_COMPOSITION_CAP,
            )
        }
    }

    private companion object {
        /** 每个 token 的 scope 进入上限：只允许流式气泡与输入区的小范围重跑。 */
        const val PER_TOKEN_ENTER_CAP = 12f

        /** 10 个 token 的组合次数上限（改前 20，改后 11）。 */
        const val TOKEN_COMPOSITION_CAP = 12
    }
}
