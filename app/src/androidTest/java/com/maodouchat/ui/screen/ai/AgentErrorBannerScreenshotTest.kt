package com.maodouchat.ui.screen.ai

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.ui.theme.MaodouchatTheme
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 真机/模拟器截图：可重试与不可重试两种失败横幅各存一张 PNG，
 * 由 `adb pull` 取回作为交付证据（不是渲染推断）。
 */
@RunWith(AndroidJUnit4::class)
class AgentErrorBannerScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private val outDir: File
        get() = File(
            InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null),
            "screenshots"
        ).apply { mkdirs() }

    private fun save(bitmap: Bitmap, name: String) {
        File(outDir, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /**
     * 截图是证据产出，不是行为断言：CI 的无头模拟器上 PixelCopy 经常
     * 「Failed waiting for PixelCopy!」超时。此时跳过本用例（截图已在本地真机
     * 产出并提交在 docs/evidence/ai-loop-r5/），但任何布局/渲染异常仍然抛出。
     */
    private fun captureOrSkip(name: String, block: () -> Unit) {
        repeat(3) { attempt ->
            try {
                block()
                return
            } catch (error: Throwable) {
                val unavailable = error is ComposeTimeoutException ||
                    error.message?.contains("PixelCopy", ignoreCase = true) == true
                if (!unavailable) throw error
                if (attempt == 2) {
                    org.junit.Assume.assumeTrue(
                        "PixelCopy unavailable on this emulator after retries: ${error.message}",
                        false
                    )
                }
                // 无头模拟器偶发拿不到重绘帧：等一帧再试，最多 3 次。
                compose.waitForIdle()
            }
        }
    }

    @Test
    fun captureRetryableBanner() {
        compose.setContent {
            MaodouchatTheme {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White)
                        .padding(12.dp)
                ) {
                    AgentErrorBanner(
                        message = "模型接口 429: rate limit",
                        reason = str(com.maodouchat.R.string.agent_error_rate_limited),
                        retryable = true,
                        onRetry = {},
                        onDismiss = {}
                    )
                }
            }
        }
        compose.waitForIdle()
        captureOrSkip("agent_error_retryable.png") {
            save(compose.onRoot().captureToImage().asAndroidBitmap(), "agent_error_retryable.png")
        }
    }

    @Test
    fun captureNonRetryableBanner() {
        compose.setContent {
            MaodouchatTheme {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White)
                        .padding(12.dp)
                ) {
                    AgentErrorBanner(
                        message = "模型接口 401: invalid api key",
                        reason = str(com.maodouchat.R.string.agent_error_auth),
                        retryable = false,
                        onRetry = {},
                        onDismiss = {}
                    )
                }
            }
        }
        compose.waitForIdle()
        captureOrSkip("agent_error_not_retryable.png") {
            save(compose.onRoot().captureToImage().asAndroidBitmap(), "agent_error_not_retryable.png")
        }
    }
}
