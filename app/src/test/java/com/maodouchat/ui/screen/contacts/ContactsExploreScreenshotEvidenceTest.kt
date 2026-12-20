package com.maodouchat.ui.screen.contacts

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.PostDto
import com.maodouchat.core.model.User
import com.maodouchat.core.model.UserDto
import com.maodouchat.ui.screen.explore.ExplorePostBodyStyle
import com.maodouchat.ui.screen.explore.ImageGrid
import com.maodouchat.ui.screen.explore.PostCard
import java.io.File
import java.io.FileOutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 通讯录 / 发现改后 Robolectric NATIVE 证据截图（emulator-5558 受宿主机高负载影响
 * system_server 重启崩溃后的回退；设备已截到的 2 张在 contacts-redesign/device-after）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ContactsExploreScreenshotEvidenceTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        requireNotNull(directory)
    }

    private fun render(dir: String, name: String, content: @Composable () -> Unit) {
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Column(Modifier.width(411.dp).fillMaxSize().background(Color(0xFF0F172A))) {
                    content()
                }
            }
        }
        compose.waitForIdle()
        capture(File(repoRoot, dir), name)
    }

    private fun capture(outputDir: File, name: String) {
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

    private fun user(id: String, name: String, online: Boolean = false) =
        User(id = id, name = name, isOnline = online)

    @Test
    fun contactsList() = render("docs/evidence/contacts-redesign/after", "01-contacts-list.png") {
        Column {
            ContactsLetterHeader("A")
            listOf(
                user("u2", "Alice Chen", online = true),
                user("u6", "Arthur Morgan"),
            ).forEach { ContactItem(user = it, onClick = {}, onOpenChat = {}, onVoiceCall = {}) }
            ContactsLetterHeader("B")
            listOf(
                user("u3", "Bob Smith", online = true),
                user("u10", "David Kim"),
            ).forEach { ContactItem(user = it, onClick = {}, onOpenChat = {}, onVoiceCall = {}) }
        }
    }

    @Test
    fun contactsTopEntries() = render("docs/evidence/contacts-redesign/after", "02-contacts-top-entries.png") {
        Column(Modifier.padding(top = 12.dp)) {
            ContactsSearchSection(
                expanded = false,
                query = "",
                onQueryChange = {},
                onExpand = {},
                focusRequester = remember { FocusRequester() },
                showOnlineFilter = true,
                onlineOnly = false,
                onToggleOnlineOnly = {}
            )
            ContactsTopEntries(pendingRequestCount = 3, onOpenRequests = {}, onOpenMyQrCode = {})
            ContactsQuickActionRow(onAddContact = {}, onNewGroup = {}, onOpenScan = {})
        }
    }

    @Test
    fun contactsErrorState() = render("docs/evidence/contacts-redesign/after", "03-contacts-error-state.png") {
        ContactsErrorState(message = "Network unavailable. Check your connection and try again.", onRetry = {})
    }

    private fun post(id: String, images: List<String> = emptyList()) = PostDto(
        id = id,
        author = UserDto(id = "u2", name = "Alice Chen", isOnline = true),
        content = "早上把新的设计稿过了一遍，间距统一之后整屏干净了很多。",
        imageUrls = images,
        createdAt = System.currentTimeMillis() - 3 * 60_000L,
        likeCount = 12,
        commentCount = 7
    )

    @Test
    fun explorePostCard() = render("docs/evidence/explore-redesign/after", "01-post-card.png") {
        Column(Modifier.padding(16.dp)) {
            PostCard(post = post("p1"), onLike = {}, onComment = {}, onDelete = {})
        }
    }

    @Test
    fun exploreImageGrid() = render("docs/evidence/explore-redesign/after", "02-image-grid.png") {
        Column(Modifier.padding(16.dp)) {
            PostCard(
                post = post("p2", List(9) { "https://example.com/$it.jpg" }),
                onLike = {}, onComment = {}, onDelete = {}
            )
        }
    }

    @Test
    fun exploreSingleImage() = render("docs/evidence/explore-redesign/after", "03-single-image.png") {
        PostCard(
            post = post("p3", listOf("https://example.com/single.jpg")),
            onLike = {}, onComment = {}, onDelete = {}
        )
    }
}
