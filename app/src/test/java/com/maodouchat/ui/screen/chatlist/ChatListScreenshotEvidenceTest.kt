package com.maodouchat.ui.screen.chatlist

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import com.maodouchat.data.local.entity.ChatDraftEntity
import java.io.File
import java.io.FileOutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatListScreenshotEvidenceTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val outputDir: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        File(requireNotNull(directory), "docs/evidence/chatlist-redesign/after")
    }

    private fun chat(
        id: String,
        name: String,
        lastMessage: String,
        unread: Int = 0,
        pinned: Boolean = false,
        muted: Boolean = false,
    ) = Chat(
        id = id,
        participants = listOf(User(id = "peer-$id", name = name)),
        lastMessage = lastMessage,
        lastMessageTime = 1_797_200_000_000L,
        unreadCount = unread,
        pinnedAt = if (pinned) 1_797_200_000_000L else 0L,
        notificationsMuted = muted,
    )

    private fun render(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme()) {
                Column(Modifier.width(411.dp).fillMaxSize().background(Color(0xFF0F172A))) {
                    content()
                }
            }
        }
        compose.waitForIdle()
        capture(name)
    }

    @Test
    fun captureNormal() {
        render("01-normal.png") {
            ChatListSectionHeader(ChatListSection(ChatListSectionBucket.TODAY, com.maodouchat.R.string.chat_today, emptyList()))
            ChatListItem(chat = chat("normal", "Alice", "See you tomorrow"), onClick = {})
        }
    }

    @Test
    fun captureUnread() {
        render("02-unread.png") {
            ChatListSectionHeader(ChatListSection(ChatListSectionBucket.TODAY, com.maodouchat.R.string.chat_today, emptyList()))
            ChatListItem(chat = chat("unread", "Bob Smith", "Three unread messages", unread = 3), onClick = {})
        }
    }

    @Test
    fun capturePinned() {
        render("03-pinned.png") {
            ChatListSectionHeader(ChatListSection(ChatListSectionBucket.PINNED, com.maodouchat.R.string.chat_pin, emptyList()))
            ChatListItem(chat = chat("pinned", "Pinned chat", "Pinned message", pinned = true), onClick = {})
        }
    }

    @Test
    fun captureMutedDraft() {
        render("04-muted-draft.png") {
            ChatListSectionHeader(ChatListSection(ChatListSectionBucket.EARLIER, com.maodouchat.R.string.chat_section_earlier, emptyList()))
            ChatListItem(
                chat = chat("muted", "Muted chat", "Muted preview", unread = 5, muted = true),
                draft = ChatDraftEntity(ownerUserId = "u1", chatId = "muted", text = "Unsent draft text", updatedAt = 1_797_200_000_000L),
                onClick = {},
            )
        }
    }

    private fun capture(name: String) {
        outputDir.mkdirs()
        var bitmap: Bitmap? = null
        compose.activityRule.scenario.onActivity { activity ->
            val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
            val view = root.getChildAt(0) as ComposeView
            val target = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            view.draw(Canvas(target))
            bitmap = target
        }
        FileOutputStream(File(outputDir, name)).use {
            requireNotNull(bitmap) { "ComposeView 没有画出来" }.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
