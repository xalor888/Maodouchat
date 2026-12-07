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
        save(compose.onRoot().captureToImage().asAndroidBitmap(), "agent_error_retryable.png")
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
        save(compose.onRoot().captureToImage().asAndroidBitmap(), "agent_error_not_retryable.png")
    }
}
