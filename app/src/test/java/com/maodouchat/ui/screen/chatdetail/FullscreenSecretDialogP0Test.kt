package com.maodouchat.ui.screen.chatdetail

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.ui.component.FullscreenMediaGalleryDialog
import com.maodouchat.ui.component.OwnerScopedImageKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * P0-02 回归：两套全屏查看器必须在 DialogWindowProvider.window 上挂 FLAG_SECURE。
 *
 * - 修复前 `FullscreenMediaGalleryDialog` 把 `(context as? Activity)?.window`（宿主 Activity）
 *   当成 Dialog 窗口：Dialog 本身没防护，关闭时还会 clearFlags 误清宿主已有的 FLAG_SECURE。
 * - `FullscreenImageDialog` 完全没挂 FLAG_SECURE。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class FullscreenSecretDialogP0Test {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun hostSecure(): Boolean =
        compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    private fun dialogSecure(): Boolean {
        val dialog = ShadowDialog.getLatestDialog()
        return dialog.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
    }

    @Test
    fun `gallery dialog secures its own window and never touches the host activity`() {
        var show by mutableStateOf(true)
        val message = Message(
            id = "m1",
            chatId = "secret-chat",
            senderId = "u1",
            content = "file:///nonexistent/p0-02.jpg",
            type = MessageType.IMAGE,
            timestamp = 1L,
        )

        compose.setContent {
            MaterialTheme {
                if (show) {
                    FullscreenMediaGalleryDialog(
                        initialMessage = message,
                        mediaMessages = listOf(message),
                        senderNameFor = { "" },
                        isSecretChat = true,
                        onDismiss = { show = false },
                    )
                }
            }
        }
        compose.waitForIdle()

        assertEquals("宿主 Activity 的 FLAG_SECURE 不得被 Dialog 改写", false, hostSecure())
        assertTrue("DialogWindowProvider.window 必须设置 FLAG_SECURE", dialogSecure())

        show = false
        compose.waitForIdle()
        assertEquals("Dialog 关闭后宿主 Activity 的 FLAG_SECURE 必须保持进入前状态", false, hostSecure())
    }

    @Test
    fun `image viewer dialog secures its own window`() {
        val message = Message(
            id = "m2",
            chatId = "secret-chat",
            senderId = "u1",
            content = "file:///nonexistent/p0-02.png",
            type = MessageType.IMAGE,
            timestamp = 1L,
        )

        compose.setContent {
            MaterialTheme {
                FullscreenImageDialog(msg = message, isSecretChat = true, onDismiss = {})
            }
        }
        compose.waitForIdle()

        assertTrue("全屏图片查看器 Dialog 必须设置 FLAG_SECURE", dialogSecure())
        assertEquals("全屏图片查看器不得改写宿主 Activity 的 FLAG_SECURE", false, hostSecure())
    }

    @Test
    fun `non secret gallery dialog leaves both windows without secure flag`() {
        val message = Message(
            id = "m3",
            chatId = "normal-chat",
            senderId = "u1",
            content = "file:///nonexistent/p0-02.jpg",
            type = MessageType.IMAGE,
            timestamp = 1L,
        )

        compose.setContent {
            MaterialTheme {
                FullscreenMediaGalleryDialog(
                    initialMessage = message,
                    mediaMessages = listOf(message),
                    senderNameFor = { "" },
                    isSecretChat = false,
                    onDismiss = {},
                )
            }
        }
        compose.waitForIdle()

        assertEquals(false, dialogSecure())
        assertEquals(false, hostSecure())
    }

    @Test
    fun `zoomable image forwards a secret payload to owner scoped request`() {
        val method = Class.forName("com.maodouchat.ui.component.ZoomableAsyncImageKt")
            .declaredMethods
            .first { it.name == "ZoomableAsyncImage" }
        assertTrue(
            "ZoomableAsyncImage 必须透传 secretPayload 给 OwnerScopedImageKeys.request",
            method.parameterTypes.any { it == ByteArray::class.java },
        )
    }

    @Test
    fun `secret payload request disables coil disk cache`() {
        val request = OwnerScopedImageKeys.request(
            context = compose.activity,
            data = "file:///nonexistent/p0-02.jpg",
            secretPayload = ByteArray(6) { 1 },
        )
        assertEquals(coil.request.CachePolicy.DISABLED, request.diskCachePolicy)
    }
}
