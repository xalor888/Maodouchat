package com.maodouchat.regression

import java.io.File
import org.junit.Ignore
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
 * 现状（main @ 5675ce01b）：`ChatListFab.kt` 三个 DropdownMenuItem 的 onClick
 * 全是 `onNavigateToTab(MainTab.CONTACTS)`；`ChatListScaffoldChrome.kt` 重复同一份逻辑。
 *
 * 真机复现：Chats → 右上 `+` → `Start group chat` → 落到 Contacts 列表而非建群页。
 * 证据 `/tmp/md/audit/B47-newgroup.png`、`B48-contacts.png`。
 *
 * 为什么用源码文本断言而不是运行时断言：这两个 Composable 的导航目标是内联 lambda，
 * 单测环境（无 Robolectric UI 树）拿不到点击后的落点；而「所有菜单项指向同一个 Tab」
 * 本来就是源码属性，与 `ClientArchitectureTest` 用文本断言同一条思路，不引入新依赖。
 *
 * 修复后删掉本文件里的 `@Ignore` 即可让它们转绿。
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

    /** 统计某个文件里 `onNavigateToTab(MainTab.CONTACTS)` 出现次数。 */
    private fun contactsTabNavigations(text: String): Int =
        Regex(Regex.escape("onNavigateToTab(MainTab.CONTACTS)")).findAll(text).count()

    @Ignore("D4 未修复：+ 菜单三项全部 onNavigateToTab(MainTab.CONTACTS)")
    @Test
    fun `ChatListFab create menu does not route every item to contacts tab`() {
        val count = contactsTabNavigations(source(fab))
        assertTrue(
            count < 3,
            "$fab 里有 $count 处 onNavigateToTab(MainTab.CONTACTS)。" +
                "缺陷 D4：Add contact / Start group chat / New channel 三项全部只切 Tab，" +
                "Start group chat 应直接进建群页、New channel 应直接进建频道页",
        )
    }

    @Ignore("D4 未修复：+ 菜单三项全部 onNavigateToTab(MainTab.CONTACTS)")
    @Test
    fun `ChatListScaffoldChrome create menu does not route every item to contacts tab`() {
        val count = contactsTabNavigations(source(chrome))
        assertTrue(
            count < 3,
            "$chrome 里有 $count 处 onNavigateToTab(MainTab.CONTACTS)，与 $fab 是同一份重复逻辑（缺陷 D4）",
        )
    }

    @Ignore("D4 未修复：+ 菜单三项全部 onNavigateToTab(MainTab.CONTACTS)")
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

    @Ignore("D4 未修复：+ 菜单三项全部 onNavigateToTab(MainTab.CONTACTS)")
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
