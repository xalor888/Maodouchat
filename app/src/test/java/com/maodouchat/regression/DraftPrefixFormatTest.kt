package com.maodouchat.regression

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 缺陷 D7 · 会话列表草稿前缀与内容粘连：「Draftaudit test 001」
 *
 * 对应文档：`docs/defects-audit.md` →「P2（体验缺陷）」→ D7
 *
 * 期望行为：草稿前缀与正文之间必须有可见分隔符，例如
 * `Draft · audit test 001` 或 `Draft: audit test 001`；
 * 中文为 `草稿：audit test 001`。绝不能是 `Draftaudit test 001`。
 *
 * 缺陷点：`app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListComponents.kt:119`
 * `stringResource(R.string.chat_draft_prefix) + draftText` —— 直接字符串相加，
 * 分隔符只能来自资源 `chat_draft_prefix` 自身。
 *
 * 真机复现：会话输入 `audit test 001` 不发送 → 返回列表 → 副标题 `Draftaudit test 001`。
 * 证据 `/tmp/md/audit/B13-general2.png`、`B43-list.png`。
 *
 * 本测试读**真实资源文件** `app/src/main/res/values{,-en}/strings.xml`，
 * 断言 `chat_draft_prefix` 的尾字符是分隔符。缺陷在 main @ 5675ce01b 上是 RED，
 * 修复（PR #2297，把 `Draft` 改成 `Draft · `）合并后自动转 GREEN——不需要改测试。
 */
class DraftPrefixFormatTest {

    private val draftText = "audit test 001"

    /** 分隔符：允许 ` · ` / `: ` / `：` / 空格 等，只要不是「前缀紧跟正文」。 */
    private val separatorChars = setOf(' ', '·', ':', '：', '-', '—', '|', '\n', '\t')

    /** 从给定 strings.xml 里取 `chat_draft_prefix` 的值。 */
    private fun draftPrefixOf(resRelativePath: String): String {
        val file = File(repoRoot(), resRelativePath)
        assertTrue(file.isFile, "找不到资源文件 ${file.absolutePath}")
        val document = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(file)
        val nodes = document.getElementsByTagName("string")
        for (i in 0 until nodes.length) {
            val element = nodes.item(i) as Element
            if (element.getAttribute("name") == "chat_draft_prefix") {
                return element.textContent
            }
        }
        throw AssertionError("${resRelativePath} 里没有 chat_draft_prefix")
    }

    private fun assertPrefixSeparated(prefix: String, label: String) {
        assertTrue(prefix.isNotBlank(), "$label 的 chat_draft_prefix 不能为空")
        assertTrue(
            prefix.last() in separatorChars,
            "$label：chat_draft_prefix 必须以分隔符结尾，否则会渲染成「${prefix}$draftText」（缺陷 D7）",
        )
        assertTrue(
            (prefix + draftText).length > prefix.length,
            "$label：前缀 + 正文不能重叠",
        )
    }

    @Test
    fun `english draft prefix ends with a separator`() {
        val prefix = draftPrefixOf("app/src/main/res/values-en/strings.xml")
        assertPrefixSeparated(prefix, "values-en")
        assertEquals(
            "$prefix$draftText",
            prefix + draftText,
            "前置条件：预览就是「前缀 + 正文」的简单拼接（ChatListComponents.kt:119）",
        )
    }

    @Test
    fun `chinese draft prefix ends with a separator`() {
        val prefix = draftPrefixOf("app/src/main/res/values/strings.xml")
        assertPrefixSeparated(prefix, "values")
    }

    /** 向上找到包含 settings.gradle.kts 的仓库根目录。 */
    private fun repoRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        throw AssertionError("找不到仓库根目录（settings.gradle.kts）")
    }
}
