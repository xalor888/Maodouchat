package com.maodouchat.ui.screen.call

import androidx.compose.ui.text.font.FontWeight
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 通话两屏字号守卫（第 18 轮 Typography 扩档）。
 *
 * TG 依据（v13.4.4，`reference/Telegram`）：
 * - 通话记录标题 15dp 粗体：`ui/Cells/ProfileSearchCell.java:553` 的
 *   `namePaint.setTextSize(dp(callCellStyle ? 15 : 16))`，同处 `:552` 的
 *   `namePaint.setTypeface(AndroidUtilities.bold())`；
 * - 通话记录副标题 13dp：`ui/Cells/ProfileSearchCell.java:726` 的
 *   `statusPaint.setTextSize(dp(callCellStyle ? 13f : 15))`；
 * - 通话页姓名 28dp：`ui/VoIPFragment.java:1023` 的
 *   `callingUserTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 28)`；
 * - 通话中状态 / 计时器 15dp：`ui/Components/voip/VoIPTimerView.java:41` 的
 *   `textPaint.setTextSize(AndroidUtilities.dp(15))`。
 */
class CallTypographyTest {

    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private val callDir = File(repoRoot, "app/src/main/java/com/maodouchat/ui/screen/call")
    private val contactsDir = File(repoRoot, "app/src/main/java/com/maodouchat/ui/screen/contacts")

    @Test
    fun `call typography matches TG ProfileSearchCell and VoIPFragment`() {
        assertEquals(15f, CallHistoryTitleStyle.fontSize.value, 0.01f)
        assertEquals(FontWeight.Bold, CallHistoryTitleStyle.fontWeight)
        assertEquals(20f, CallHistoryTitleStyle.lineHeight.value, 0.01f)

        assertEquals(13f, CallHistorySubtitleStyle.fontSize.value, 0.01f)
        assertEquals(FontWeight.Normal, CallHistorySubtitleStyle.fontWeight)
        assertEquals(18f, CallHistorySubtitleStyle.lineHeight.value, 0.01f)

        assertEquals(28f, CallPeerNameStyle.fontSize.value, 0.01f)
        assertEquals(FontWeight.Medium, CallPeerNameStyle.fontWeight)
        assertEquals(34f, CallPeerNameStyle.lineHeight.value, 0.01f)

        assertEquals(15f, CallStatusStyle.fontSize.value, 0.01f)
        assertEquals(FontWeight.Normal, CallStatusStyle.fontWeight)
        assertEquals(20f, CallStatusStyle.lineHeight.value, 0.01f)

        assertEquals(30f, CallDurationEmphasisSpanStyle.fontSize.value, 0.01f)
        assertEquals(FontWeight.Medium, CallDurationEmphasisSpanStyle.fontWeight)
    }

    @Test
    fun `call history row and header use styles instead of fontSize literals`() {
        val forbidden = Regex("""fontSize\s*=""")
        val offenders = listOf("CallHistoryRow.kt", "CallContactHeader.kt")
            .filter { forbidden.containsMatchIn(File(callDir, it).readText()) }
        assertTrue("通话两屏 still has fontSize literals: $offenders", offenders.isEmpty())
    }

    @Test
    fun `call and contacts sp literal count is frozen`() {
        val pattern = Regex("""\b\d+(?:\.\d+)?\.sp\b""")
        val files = callDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() +
            contactsDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        val actual = files.sumOf { file -> pattern.findAll(file.readText()).count() }

        // 口径：call/**/*.kt + contacts/**/*.kt 全文按 `\b\d+(\.\d+)?\.sp\b` 计数。
        // 2026-12-08 第 18 轮实测 18 = CallTypography 9 + ContactsTypography 7 +
        // ContactsAlphabetScroller 2（侧栏索引 12sp/10sp）。样式定义已集中到
        // CallTypography.kt / ContactsTypography.kt，通话页时长 30sp 的强调收进 span 样式；
        // 只许收紧：多了说明又把字面量塞回屏幕层，少了要求同步下调本值。
        assertEquals("sp literal count", 18, actual)
    }
}
