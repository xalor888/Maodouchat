package com.maodouchat.ui.screen.chatdetail

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * P1-UI-10 全屏视频：内容为空时不能在组合期直接回调 `onDismiss`。
 *
 * 改前 `if (videoContent.isNullOrBlank()) { onDismiss(); return }` 会在组合中触发
 * 状态写入（关闭对话框），Compose 会抛出 "state change during composition" 或丢帧。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class FullscreenVideoEmptyContentDismissTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun videoMessage(uri: String) = Message(
        id = "video-1",
        chatId = "chat-1",
        senderId = "u1",
        content = uri,
        type = MessageType.VIDEO,
        timestamp = 1L,
    )

    @Test
    fun emptyVideoDismissesAfterCompositionInsteadOfDuringIt() {
        var composing = false
        var dismissedDuringComposition = false
        val dismissals = AtomicInteger(0)

        compose.setContent {
            MaterialTheme {
                composing = true
                FullscreenVideoDialog(
                    msg = videoMessage(""),
                    isSecretChat = false,
                    onDismiss = {
                        dismissals.incrementAndGet()
                        if (composing) dismissedDuringComposition = true
                    },
                )
                composing = false
            }
        }
        compose.waitForIdle()

        assertFalse("空视频关闭不能发生在组合期内", dismissedDuringComposition)
        assertEquals("空视频应关闭一次", 1, dismissals.get())
    }
}
