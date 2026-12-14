package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.core.model.MediaCenterCategory
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.MediaCenterItem
import com.maodouchat.domain.messaging.MediaCenterUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * P0-02 回归：密聊媒体中心的 `isSecretChat` 不能被 Room emission 重置。
 *
 * 修复前 `MediaCenterViewModel.observeMedia()` 每个分支都重新构造 `MediaCenterUiState(...)`，
 * 数据类的 `isSecretChat` 默认 false——首个 Room emission 就把打开时查到的密聊标记覆盖掉，
 * 防导出、盲水印、Coil 禁盘缓存同时失效。
 */
class MediaCenterSecretStateP0Test {

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        checkNotNull(dir) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    @Test
    fun `observeMedia must not rebuild MediaCenterUiState from scratch`() {
        val source = File(
            repoRoot,
            "app/src/main/java/com/maodouchat/ui/screen/chatdetail/MediaCenterScreen.kt",
        ).readText()
        val observeBody = source
            .substringAfter("private fun observeMedia(")
            .substringBefore("private suspend fun resolveChatName(")

        assertFalse(
            "observeMedia 内不得重新构造 MediaCenterUiState（isSecretChat 会被默认 false 重置）；" +
                "必须使用 it.copy(...) 保留打开时查到的密聊标记",
            Regex("""MediaCenterUiState\s*\(""").containsMatchIn(observeBody),
        )
    }

    @Test
    fun `observed room emission keeps the secret chat flag`() {
        val current = MediaCenterUiState(
            items = emptyList(),
            isLoading = false,
            isChatLocked = false,
            chatName = "Arthur Morgan",
            isSecretChat = true,
        )
        val item = MediaCenterItem(
            message = Message(
                id = "m1",
                chatId = "secret-chat",
                senderId = "u1",
                content = "file:///tmp/a.jpg",
                type = MessageType.IMAGE,
            ),
            category = MediaCenterCategory.MEDIA,
        )

        val next = current.withObservedMedia(items = listOf(item), displayName = "Arthur Morgan")

        assertEquals(true, next.isSecretChat)
        assertEquals(false, next.isChatLocked)
        assertEquals(false, next.isLoading)
        assertEquals(listOf(item), next.items)
    }

    @Test
    fun `locked room emission keeps the secret chat flag`() {
        val current = MediaCenterUiState(
            items = emptyList(),
            isLoading = true,
            isChatLocked = null,
            chatName = "Arthur Morgan",
            isSecretChat = true,
        )

        val next = current.withLockedMedia(displayName = "Arthur Morgan")

        assertEquals(true, next.isSecretChat)
        assertEquals(true, next.isChatLocked)
        assertEquals(false, next.isLoading)
    }

}
