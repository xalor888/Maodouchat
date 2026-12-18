package com.maodouchat.ui.screen.chatdetail

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * P1-UI-10 全屏媒体：分享/视频存相册不得在主线程做 IO。
 *
 * 改前 `MediaExport.share` 与视频 `saveToGallery` 直接跑在点击回调（主线程）里；
 * 大视频复制到 MediaStore 会让对话框掉帧。这里注入实现记录执行线程，要求不在 main。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class FullscreenMediaOffMainThreadTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun imageMessage(uri: String) = Message(
        id = "img-1",
        chatId = "chat-1",
        senderId = "u1",
        content = uri,
        type = MessageType.IMAGE,
        timestamp = 1L,
    )

    private fun videoMessage(uri: String) = Message(
        id = "video-1",
        chatId = "chat-1",
        senderId = "u1",
        content = uri,
        type = MessageType.VIDEO,
        timestamp = 1L,
    )

    @Test
    fun shareRunsOffTheMainThread() {
        val file = File(compose.activity.cacheDir, "share-probe.jpg").apply { writeBytes(ByteArray(16) { 1 }) }
        val onMain = AtomicBoolean(false)
        val thread = AtomicReference<String>()

        compose.setContent {
            MaterialTheme {
                FullscreenImageDialog(
                    msg = imageMessage("file://${file.absolutePath}"),
                    isSecretChat = false,
                    onDismiss = {},
                    shareMedia = { _, _, _, _ ->
                        thread.set(Thread.currentThread().name)
                        onMain.set(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
                        true
                    },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(FULLSCREEN_SHARE_BUTTON_TAG).performClick()
        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 15_000) { thread.get() != null }

        assertNotNull("分享未被调用", thread.get())
        assertFalse("分享不能在主线程执行，实际=${thread.get()}", onMain.get())
    }

    @Test
    fun videoSaveRunsOffTheMainThread() {
        val file = File(compose.activity.cacheDir, "video-probe.mp4").apply { writeBytes(ByteArray(16) { 1 }) }
        val onMain = AtomicBoolean(false)
        val thread = AtomicReference<String>()

        compose.setContent {
            MaterialTheme {
                FullscreenVideoDialog(
                    msg = videoMessage("file://${file.absolutePath}"),
                    isSecretChat = false,
                    onDismiss = {},
                    saveMedia = { _, _, _, _ ->
                        thread.set(Thread.currentThread().name)
                        onMain.set(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
                        true
                    },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(FULLSCREEN_VIDEO_SAVE_BUTTON_TAG).performClick()
        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = 15_000) { thread.get() != null }

        assertNotNull("视频存盘未被调用", thread.get())
        assertFalse("视频存盘不能在主线程执行，实际=${thread.get()}", onMain.get())
    }

}
