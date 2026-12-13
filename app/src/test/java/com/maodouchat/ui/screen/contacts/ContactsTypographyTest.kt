package com.maodouchat.ui.screen.contacts

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.User
import com.maodouchat.ui.theme.MaodouDesign
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 联系人两屏字号守卫（第 18 轮 Typography 扩档）。
 *
 * TG 依据（v13.4.4，`reference/Telegram`）：
 * - 联系人姓名 15dp：`ui/Cells/UserCell.java:485` 的 `nameTextView.setTextSize(15)`，
 *   粗体见同文件 `:191` 的 `nameTextView.setTypeface(AndroidUtilities.bold())`；
 * - 联系人副标题 13dp：`ui/Cells/UserCell.java:487` 的 `statusTextView.setTextSize(13)`；
 * - 字母分组条 22dp 粗体：`ui/Cells/LetterSectionCell.java:36` 的
 *   `textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22)`、`:37` 的 `setTypeface(bold)`，
 *   段高 64dp 见 `:34` 的 `setLayoutParams(new ViewGroup.LayoutParams(dp(12 + 64), dp(64)))`。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ContactsTypographyTest {

    @get:Rule
    val compose = createComposeRule()

    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private val contactsDir = File(repoRoot, "app/src/main/java/com/maodouchat/ui/screen/contacts")

    private fun users(letter: Char, count: Int) = List(count) { index ->
        User(
            id = "user-$letter-$index",
            name = "$letter$index",
            isOnline = index % 3 == 0,
        )
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun `contact typography matches TG UserCell and LetterSectionCell`() {
        assertEquals(15f, ContactsNameStyle.fontSize.value, 0.01f)
        assertEquals(FontWeight.Bold, ContactsNameStyle.fontWeight)
        assertEquals(20f, ContactsNameStyle.lineHeight.value, 0.01f)

        assertEquals(13f, ContactsSubtitleStyle.fontSize.value, 0.01f)
        assertEquals(FontWeight.Normal, ContactsSubtitleStyle.fontWeight)
        assertEquals(18f, ContactsSubtitleStyle.lineHeight.value, 0.01f)

        assertEquals(22f, ContactsLetterStyle.fontSize.value, 0.01f)
        assertEquals(FontWeight.Bold, ContactsLetterStyle.fontWeight)
        assertEquals(28f, ContactsLetterStyle.lineHeight.value, 0.01f)

        assertEquals(56f, MaodouDesign.Size.contactsLetterSectionHeight.value, 0.01f)
    }

    @Test
    fun `contact screens use styles instead of fontSize literals`() {
        val forbidden = Regex("""fontSize\s*=""")
        val offenders = listOf("ContactsCreateAndScroll.kt", "ContactsMainContent.kt")
            .filter { forbidden.containsMatchIn(File(contactsDir, it).readText()) }
        assertTrue("联系人两屏 still has fontSize literals: $offenders", offenders.isEmpty())
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun `letter header is 56dp and keeps the measured first screen density`() {
        val letters = listOf('A', 'B', 'C')
        val listState = LazyListState()
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp).height(640.dp)) {
                    LazyColumn(state = listState) {
                        letters.forEach { letter ->
                            stickyHeader(key = "header_$letter") {
                                ContactsLetterHeader(letter.toString())
                            }
                            items(users(letter, 8), key = { it.id }) { user ->
                                ContactItem(user = user, onClick = {})
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        val header = compose.onAllNodesWithTag(ContactsLetterHeaderTestTag)
            .onFirst()
            .getUnclippedBoundsInRoot()
        assertEquals("字母条段高", 56f, (header.bottom - header.top).value, 0.5f)

        val visibleRows = listState.layoutInfo.visibleItemsInfo.count { it.key.toString().startsWith("user-") }
        // 改前（13sp / 无固定段高，实测 27.67dp）与改后（22sp / 56dp）都是 10 行：
        // 640dp 里最后一行仍露出 24dp，段高增加只把可视窗口整体下移，没有明显变差。
        assertEquals("640dp 首屏可见联系人行数", 10, visibleRows)
    }
}
