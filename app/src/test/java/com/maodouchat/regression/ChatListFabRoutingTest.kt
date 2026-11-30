package com.maodouchat.regression

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 缺陷 D4 · 会话列表「+」菜单里的「Start group chat / New channel」只切到通讯录 Tab
 *
 * 对应文档：`docs/defects-audit.md` →「P1（主路径不可用）」→ D4
 *
 * 期望行为：`Start group chat` 应直接打开建群页（选成员 + 填群名）；
 * `New channel` 应直接打开建频道页。两者都不该只是 `onNavigateToTab(MainTab.CONTACTS)`。
 *
 * 缺陷点（main @ 5675ce01b）：`ChatListFab.kt` 三个 DropdownMenuItem 的 onClick
 * 全是 `onNavigateToTab(MainTab.CONTACTS)`；`ChatListScaffoldChrome.kt` 重复同一份逻辑。
 *
 * 真机复现：Chats → 右上 `+` → `Start group chat` → 落到 Contacts 列表而非建群页。
 * 证据 `/tmp/md/audit/B47-newgroup.png`、`B48-contacts.png`。
 *
 * 为什么用源码文本断言而不是运行时断言：这两个 Composable 的导航目标是内联 lambda，
 * 单测环境（无 Robolectric UI 树）拿不到点击后的落点。
 *
 * **断言的是行为，不是实现**：修法可以多样（独立建群页 / 弹对话框 / 先发事件再跳 Tab），
 * 只要「Start group chat / New channel 在跳 Tab 之前先发出了对应的创建意图」即可。
 * 最初版本断言「onNavigateToTab(CONTACTS) 出现次数 < 3」，那是实现细节——
 * PR #2300 用 `ContactsCreateIntent.request(...)` + 跳 Tab 的正确方式修好了，
 * 却仍被那个断言判红（假红）。已改为意图断言。
 */
class ChatListFabRoutingTest {

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        checkNotNull(dir) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private fun source(relative: String): String {
        val file = File(repoRoot, relative)
        assertTrue(file.exists(), "找不到源文件：$relative")
        return file.readText()
    }

    private val fab = "app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListFab.kt"
    private val chrome = "app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListScaffoldChrome.kt"

    /**
     * 取某个 `DropdownMenuItem(...)` 块的源码：
     * 从 `R.string.<labelRes>` 锚点向前找 `DropdownMenuItem(`，再按括号配对取到收尾。
     */
    private fun menuItemBlock(text: String, labelRes: String): String {
        val anchor = text.indexOf("R.string.$labelRes")
        assertTrue(anchor >= 0, "找不到菜单项 $labelRes（入口被删了？）")
        val start = text.lastIndexOf("DropdownMenuItem(", anchor)
        assertTrue(start >= 0, "$labelRes 不在 DropdownMenuItem 里")
        var depth = 0
        var i = start + "DropdownMenuItem".length
        while (i < text.length) {
            when (text[i]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
            i++
        }
        throw AssertionError("$labelRes 的 DropdownMenuItem 块没有闭合")
    }

    private val menuSources = listOf(fab, chrome)

    @Test
    fun `start group chat requests a new group intent`() {
        menuSources.forEach { path ->
            val block = menuItemBlock(source(path), "contacts_start_group")
            assertTrue(
                block.contains("ContactsCreateIntent.Kind.NEW_GROUP"),
                "$path 的 Start group chat 必须发出 ContactsCreateIntent.Kind.NEW_GROUP，" +
                    "否则点了只会落到通讯录列表（缺陷 D4）。实际块：\n$block",
            )
        }
    }

    @Test
    fun `new channel requests a new channel intent`() {
        menuSources.forEach { path ->
            val block = menuItemBlock(source(path), "chat_create_channel")
            assertTrue(
                block.contains("ContactsCreateIntent.Kind.NEW_CHANNEL"),
                "$path 的 New channel 必须发出 ContactsCreateIntent.Kind.NEW_CHANNEL（缺陷 D4）。实际块：\n$block",
            )
        }
    }

    @Test
    fun `start group chat entry exists in both menu implementations`() {
        // 防止「修 D4 时直接把菜单项删掉」这种假修复：入口必须还在，只是目标要改。
        listOf(fab, chrome).forEach { path ->
            assertTrue(
                source(path).contains("R.string.contacts_start_group"),
                "$path 必须仍然提供 Start group chat 入口（不允许用删除入口来「修好」D4）",
            )
        }
    }

    @Test
    fun `both menu implementations stay in sync on item count`() {
        // 两份重复实现最容易出现「只改了一份」。这里冻结菜单项数量一致。
        val fabItems = Regex("DropdownMenuItem\\(").findAll(source(fab)).count()
        val chromeItems = Regex("DropdownMenuItem\\(").findAll(source(chrome)).count()
        assertEquals(
            chromeItems,
            fabItems,
            "ChatListFab 与 ChatListScaffoldChrome 的菜单项数量应一致（$fabItems vs $chromeItems）",
        )
    }
}
