package com.maodouchat.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SemanticColorTokenTest {

    private val repoRoot: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "settings.gradle.kts").isFile }
        ?: error("Repository root with settings.gradle.kts not found")

    private val uiRoot = File(repoRoot, "app/src/main/java/com/maodouchat/ui")
    private val unreadTokenPattern = Regex("""\b[Uu]nreadRed\b""")

    private val allowedUnreadRedFiles = setOf(
        "app/src/main/java/com/maodouchat/ui/theme/Color.kt",
        "app/src/main/java/com/maodouchat/ui/theme/ChatPalette.kt",
        "app/src/main/java/com/maodouchat/ui/theme/ThemePresets.kt",
        "app/src/main/java/com/maodouchat/ui/theme/tokens/MaodouDesignTokens.kt",
        "app/src/main/java/com/maodouchat/ui/screen/settings/ThemeEditorColorLogic.kt",
        "app/src/main/java/com/maodouchat/ui/screen/settings/ThemeEditorPreview.kt",
        "app/src/main/java/com/maodouchat/ui/component/AnimatedNotificationBadge.kt",
        "app/src/main/java/com/maodouchat/ui/component/MediaVoiceBubble.kt",
        "app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTimelineSection.kt",
        "app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailReadReceiptsSheet.kt",
        "app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListScaffoldChrome.kt",
        // Deferred: Topics file excluded from round 12.
        "app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatTopicsSheet.kt",
        // Deferred: always-dark call gradient surface (light error token loses contrast).
        "app/src/main/java/com/maodouchat/ui/screen/call/CallContactHeader.kt",
        "app/src/main/java/com/maodouchat/ui/screen/call/CallScreenControls.kt",
        // Deferred: non-Composable icon resolver pinned by NotificationCenterIconTest.
        "app/src/main/java/com/maodouchat/ui/screen/chatlist/NotificationCenterIconUtils.kt",
    )

    private fun usesUnreadToken(source: String): Boolean =
        unreadTokenPattern.containsMatchIn(stripCommentsAndStringBodies(source))

    private fun stripCommentsAndStringBodies(text: String): String {
        val result = StringBuilder(text.length)
        var state = 0
        var index = 0
        while (index < text.length) {
            val current = text[index]
            val next = if (index + 1 < text.length) text[index + 1] else ' '
            when (state) {
                0 -> when {
                    current == '/' && next == '/' -> {
                        state = 1
                        index++
                    }
                    current == '/' && next == '*' -> {
                        state = 2
                        index++
                    }
                    current == '"' -> {
                        state = 3
                        result.append(current)
                    }
                    current == '\'' -> {
                        state = 4
                        result.append(current)
                    }
                    else -> result.append(current)
                }
                1 -> if (current == '\n') {
                    state = 0
                    result.append(current)
                }
                2 -> if (current == '*' && next == '/') {
                    state = 0
                    index++
                }
                3 -> if (current == '\\') {
                    index++
                } else if (current == '"') {
                    state = 0
                    result.append(current)
                }
                4 -> if (current == '\\') {
                    index++
                } else if (current == '\'') {
                    state = 0
                    result.append(current)
                }
            }
            index++
        }
        return result.toString()
    }

    @Test
    fun `unreadRed is restricted to theme definitions unread badges and explicit exceptions`() {
        val offenders = uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { usesUnreadToken(it.readText()) }
            .map { it.relativeTo(repoRoot).path.replace('\\', '/') }
            .filterNot { it in allowedUnreadRedFiles }
            .sorted()
            .toList()
        assertEquals(emptyList<String>(), offenders)
    }

    @Test
    fun `notification unread dot and timeline unread pill use unreadRed semantics`() {
        val scaffoldSource = File(repoRoot, "app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListScaffoldChrome.kt").readText()
        val notifBlock = scaffoldSource.substringAfter("if (notifUnread > 0)").substringBefore("IconButton(")
        assertTrue(notifBlock.contains("LocalChatPalette.current.unreadRed"))
        assertFalse(notifBlock.contains("MaterialTheme.colorScheme.error"))

        val timelineSource = File(repoRoot, "app/src/main/java/com/maodouchat/ui/screen/chatdetail/ChatDetailTimelineSection.kt").readText()
        val pendingBlock = timelineSource.substringAfter("if (scroll.pendingNewMessageCount > 0)").substringBefore("if (!state.isLoading")
        assertTrue(pendingBlock.contains("LocalChatPalette.current.unreadRed"))
        assertTrue(pendingBlock.contains("Color.White"))
        assertFalse(pendingBlock.contains("MaterialTheme.colorScheme.onError"))
    }

    @Test
    fun `channel stats screen stays split into focused files`() {
        val groupDir = File(repoRoot, "app/src/main/java/com/maodouchat/ui/screen/chatdetail/group")
        val screenLines = File(groupDir, "ChannelStatsScreen.kt").readLines().size
        assertTrue("ChannelStatsScreen.kt should remain under 400 lines, got $screenLines", screenLines < 400)
        assertTrue(File(groupDir, "ChannelStatsSummaryCards.kt").isFile)
        assertTrue(File(groupDir, "ChannelStatsInsightCards.kt").isFile)
    }

    @Test
    fun `detector ignores comments and string literals`() {
        assertTrue(usesUnreadToken("color = UnreadRed"))
        assertTrue(usesUnreadToken("color = palette.unreadRed"))
        assertFalse(usesUnreadToken("// UnreadRed\n/* palette.unreadRed */\nval label = \"UnreadRed\""))
    }
}
