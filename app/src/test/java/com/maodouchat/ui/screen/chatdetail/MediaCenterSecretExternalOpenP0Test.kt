package com.maodouchat.ui.screen.chatdetail

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.MediaCenterCategory
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.MediaCenterItem
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * P0-02 回归：密聊媒体中心的视频不得经 FileProvider 交给第三方应用。
 *
 * 修复前 `MediaGrid` 对本地视频无条件 `openLocalContent(...)` → `Intent.ACTION_VIEW`；
 * 修复后密聊 + `SECRET_EXTERNAL_LINK_BLOCK` 只提示，不启动任何外部 Activity。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class MediaCenterSecretExternalOpenP0Test {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `secret chat video never leaves to an external viewer`() {
        val context = compose.activity
        val mediaDir = File(context.cacheDir, "maodouchat_media").apply { mkdirs() }
        val video = File(mediaDir, "p0-02-secret.mp4").apply { writeBytes(ByteArray(32) { 1 }) }
        val item = MediaCenterItem(
            message = Message(
                id = "m-video",
                chatId = "secret-chat",
                senderId = "u1",
                content = "file://${video.absolutePath}",
                type = MessageType.VIDEO,
                timestamp = 1L,
            ),
            category = MediaCenterCategory.MEDIA,
        )

        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    MediaGrid(
                        items = listOf(item),
                        onOpenMessage = {},
                        onPreview = {},
                        onExportActions = {},
                        secretChatId = "secret-chat",
                        currentUserId = "u1",
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onAllNodesWithTag(MEDIA_GRID_ITEM_TAG)[0].performClick()
        compose.waitForIdle()

        assertNull(
            "密聊视频点击不得启动外部播放器（openLocalContent/FileProvider 外跳）",
            shadowOf(context).nextStartedActivity,
        )
    }

    @Test
    fun `external content policy blocks only secret chats with the runtime flag on`() {
        assertFalse(SecretChatUiPrivacyPolicy.canOpenExternalContent(isSecretChat = true, blockEnabled = true))
        assertTrue(SecretChatUiPrivacyPolicy.canOpenExternalContent(isSecretChat = true, blockEnabled = false))
        assertTrue(SecretChatUiPrivacyPolicy.canOpenExternalContent(isSecretChat = false, blockEnabled = true))
        assertTrue(SecretChatUiPrivacyPolicy.canOpenExternalContent(isSecretChat = false, blockEnabled = false))
    }
}
