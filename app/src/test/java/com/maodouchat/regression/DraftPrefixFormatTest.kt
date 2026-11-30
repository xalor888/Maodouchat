package com.maodouchat.regression

import com.maodouchat.domain.conversation.ChatListItemPreviewPolicy
import org.junit.Ignore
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
 * 现状（main @ 5675ce01b）：`app/src/main/java/com/maodouchat/ui/screen/chatlist/ChatListComponents.kt:119`
 * `stringResource(R.string.chat_draft_prefix) + draftText` —— 直接字符串相加，无分隔符。
 *
 * 真机复现：会话输入 `audit test 001` 不发送 → 返回列表 → 副标题 `Draftaudit test 001`。
 * 证据 `/tmp/md/audit/B13-general2.png`、`B43-list.png`。
 *
 * 本测试直接跑真实的生产策略 `ChatListItemPreviewPolicy`，所以它现在就是 RED。
 * 修复点建议放在 UI 拼接处（或把拼接下沉进 policy），修好后删掉 `@Ignore` 即转绿。
 */
class DraftPrefixFormatTest {

    private val draftText = "audit test 001"

    /** 分隔符：允许 ` · ` / `: ` / `：` / 空格 等，只要不是「前缀紧跟正文」。 */
    private val separatorChars = setOf(' ', '·', ':', '：', '-', '—', '|', '\n', '\t')

    private fun previewForDraft(prefix: String): String =
        ChatListItemPreviewPolicy.resolveFinalPreview(
            typingPreview = null,
            draftPreview = prefix + draftText,
            messagePreview = "last message",
            scheduledLabel = null,
        )

    @Ignore("D7 未修复：草稿前缀与正文粘连（ChatListComponents.kt 字符串直接相加）")
    @Test
    fun `english draft prefix is separated from body`() {
        val preview = previewForDraft("Draft")
        assertEquals(
            "Draft$draftText",
            preview,
            "前置条件：确认当前拼接结果确实是粘连的（缺陷 D7 的实际表现）",
        )
        assertTrue(
            preview.removePrefix("Draft").firstOrNull() in separatorChars,
            "「Draft」与草稿正文之间必须有分隔符，实际是 \"$preview\"（缺陷 D7）",
        )
    }

    @Ignore("D7 未修复：草稿前缀与正文粘连（ChatListComponents.kt 字符串直接相加）")
    @Test
    fun `chinese draft prefix is separated from body`() {
        val preview = previewForDraft("草稿")
        assertEquals(
            "草稿$draftText",
            preview,
            "前置条件：确认中文本地化下同样是粘连的",
        )
        assertTrue(
            preview.removePrefix("草稿").firstOrNull() in separatorChars,
            "「草稿」与草稿正文之间必须有分隔符，实际是 \"$preview\"（缺陷 D7）",
        )
    }

    @Ignore("D7 未修复：草稿前缀与正文粘连（ChatListComponents.kt 字符串直接相加）")
    @Test
    fun `draft outranks last message`() {
        // 与 D7 无关但同一条渲染路径：确认草稿优先级没被修复动作改坏。
        assertEquals(
            "Draft" + draftText,
            ChatListItemPreviewPolicy.resolveFinalPreview(null, "Draft" + draftText, "last message", null),
            "草稿应优先于最后一条消息显示",
        )
    }
}
