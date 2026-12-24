package com.maodouchat.server

import com.maodouchat.server.plugins.restrictionMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 限制提示的**单位切换**。
 *
 * 背景：管理员最长可封 3650 天（`DispositionService.MAX_BAN_DAYS`）。
 * 早先一律按分钟渲染，十年封禁会显示「约 5,256,000 分钟后恢复」——
 * 数字没错，但用户读不出这是"一周"还是"永远"，看起来像程序坏了。
 */
class RestrictionMessageFormatTest {

    private fun msgAfter(ms: Long, action: String = "你已被限制发消息"): String =
        restrictionMessage(System.currentTimeMillis() + ms, action)

    @Test
    fun `under an hour keeps the minute wording`() {
        // 既有 WS 用例断言 30 分钟上下，这条钉住"短时限仍用分钟"不被改掉
        val text = msgAfter(30 * 60_000L)
        assertTrue(Regex("^你已被限制发消息，约 (29|30|31) 分钟后恢复$").matches(text), text)
    }

    @Test
    fun `exactly one hour still uses minutes, just past it switches to hours`() {
        assertTrue(msgAfter(60 * 60_000L - 5_000L).contains("分钟后恢复"))
        assertTrue(msgAfter(61 * 60_000L).contains("小时后恢复"))
    }

    @Test
    fun `hours are used below two days`() {
        val text = msgAfter(6 * 3_600_000L)
        assertTrue(Regex("^你已被限制发消息，约 6 小时后恢复$").matches(text), text)
    }

    @Test
    fun `two days and beyond switches to days`() {
        assertTrue(Regex("^你已被限制发消息，约 7 天后恢复$").matches(msgAfter(7 * 86_400_000L)), msgAfter(7 * 86_400_000L))
    }

    @Test
    fun `the maximum ban is legible instead of millions of minutes`() {
        // 3650 天 = MAX_BAN_DAYS。这正是"看起来像坏了"的那个场景。
        val text = msgAfter(3650L * 86_400_000L)
        assertEquals("你已被限制发消息，约 3650 天后恢复", text)
        assertTrue(!text.contains("分钟"), "十年封禁不该再以分钟呈现：$text")
    }

    @Test
    fun `past deadlines never produce zero or negative wording`() {
        val text = restrictionMessage(System.currentTimeMillis() - 600_000L, "你已被临时封禁")
        assertEquals("你已被临时封禁，约 1 分钟后恢复", text)
    }
}
