package com.maodouchat.ui.screen.chatlist

import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 会话长按菜单的顺序守卫。
 *
 * TG（`ui/DialogsActivity.java:8660/8689/8809/8830/8844` 的 addView 顺序）是
 * 「加入文件夹 → 标记已读 → 置顶 → 免打扰 → 删除」，每项 `setMinimumWidth(160)`
 * （`:8656/:8680/:8758/:8819/:8839`）。MD 是 17 项超集，TG 这几项必须排在最前且保持相对顺序；
 * 删除是危险操作，TG 也放在最后，所以 MD 仍留末位。
 */
class ChatListMenuOrderTest {

    private val repoRoot: File = run {
        var directory: File? = File("").absoluteFile
        while (directory != null && !File(directory, "settings.gradle.kts").exists()) {
            directory = directory.parentFile
        }
        checkNotNull(directory) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private val source: String = repoRoot
        .resolve("app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListScreenDialogs.kt")
        .readText()

    /** 只截取 `DropdownMenu(` 到批量删除确认之间，避免把后面的对话框文案算进来。 */
    private val menuSource: String =
        source.substringAfter("DropdownMenu(").substringBefore("// 多选批量删除确认")

    private val labels: List<String> =
        Regex("""R\.string\.(chat_[a-z_]+)""")
            .findAll(menuSource)
            .map { it.groupValues[1] }
            .toList()

    private fun firstIndex(vararg keys: String): Int =
        keys.map { key ->
            labels.indexOf(key).also { index ->
                assertTrue("菜单里找不到 $key，实际顺序=$labels", index >= 0)
            }
        }.min()

    @Test
    fun `telegram actions lead the menu in telegram order`() {
        val folder = firstIndex("chat_folder_manage")
        val markRead = firstIndex("chat_mark_read", "chat_mark_unread")
        val pin = firstIndex("chat_pin", "chat_unpin")
        val mute = firstIndex("chat_mute_notifications", "chat_unmute_notifications")

        assertTrue("文件夹($folder) 应在标记已读($markRead) 之前", folder < markRead)
        assertTrue("标记已读($markRead) 应在置顶($pin) 之前", markRead < pin)
        assertTrue("置顶($pin) 应在免打扰($mute) 之前", pin < mute)

        val mdOnly = firstIndex(
            "chat_multi_select",
            "chat_archive",
            "chat_unarchive",
            "chat_clear_local_history",
            "chat_view_shared_media",
            "chat_copy_chat_name",
            "chat_view_starred",
        )
        assertTrue("TG 四动作($mute) 应排在 MD 独有项($mdOnly) 之前", mute < mdOnly)
    }

    @Test
    fun `delete stays last and menu keeps telegram minimum width`() {
        // 删除项按会话类型显示三种文案，取最后出现的位置
        val delete = listOf("chat_channel_leave", "chat_leave_group", "chat_delete")
            .maxOf { labels.lastIndexOf(it) }
        assertTrue("删除必须是最后一项，实际=$labels", delete == labels.lastIndex)

        assertTrue(
            "会话长按菜单必须显式 160dp 最小宽（TG setMinimumWidth(160)）",
            source.contains("widthIn(min = MaodouDesign.Size.chatListMenuMinWidth)"),
        )
        assertEquals(160, MaodouDesign.Size.chatListMenuMinWidth.value.toInt())
    }
}
