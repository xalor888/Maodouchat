package com.maodouchat.ui.screen.chatdetail.group

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.util.QrCodeGenerator
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * P1-UI-10 群邀请二维码：720px 位图不得在组合期同步生成。
 *
 * 改前 `remember(payload) { QrCodeGenerator.generateBitmap(it, 720) }` 会在主线程
 * 组合时跑 ZXing + 72 万个像素写入。判据：注入计数生成器，`setContent` 返回时生成次数为 0；
 * `waitForIdle` 后生成了且不在主线程。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupInviteQrOffMainThreadTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun qrBitmapIsGeneratedOffTheMainThreadAfterFirstComposition() {
        val payload = QrCodeGenerator.encodeUserQrPayload("u_group_invite_probe")
        val generated = AtomicInteger(0)
        val onMainThread = AtomicBoolean(false)
        val threadName = AtomicReference<String>()
        var tick by mutableIntStateOf(0)

        compose.setContent {
            MaterialTheme {
                tick
                GroupInviteContent(
                    modifier = androidx.compose.ui.Modifier,
                    payload = payload,
                    isLoading = false,
                    expiresAt = 0L,
                    maxUses = 1,
                    usedCount = 0,
                    remainingUses = 1,
                    expiresInSeconds = 86_400L,
                    selectedMaxUses = 1,
                    onExpiryChange = {},
                    onMaxUsesChange = {},
                    generateQr = { content, size ->
                        generated.incrementAndGet()
                        threadName.set(Thread.currentThread().name)
                        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                            onMainThread.set(true)
                        }
                        QrCodeGenerator.generateBitmap(content, size)
                    },
                )
            }
        }

        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 15_000) { generated.get() >= 1 }
        assertEquals("加载完成后应只生成一次", 1, generated.get())
        assertTrue("二维码必须在工作线程生成，实际线程=${threadName.get()}", !onMainThread.get())

        compose.runOnIdle { tick++ }
        compose.waitForIdle()
        assertEquals("重组不应重新生成二维码", 1, generated.get())
    }
}
