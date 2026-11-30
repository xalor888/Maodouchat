package com.maodouchat.ui.screen.settings

import com.maodouchat.R
import org.junit.Test
import kotlin.test.assertEquals

/**
 * 设置二级页的服务端错误文案：英文界面不得外泄服务端中文原文。
 */
class SettingsServerErrorTextTest {

    /** 假取串函数：把资源 id 映射成可预期的标记串。 */
    private val englishStrings = mapOf(
        R.string.settings_server_error_attachment_missing to "EN:attachment-missing",
        R.string.settings_server_error_attachment_expired to "EN:attachment-expired",
        R.string.settings_server_error_attachment_save_failed to "EN:attachment-save-failed",
        R.string.settings_server_error_rate_limited to "EN:rate-limited",
        R.string.settings_server_error_account_state to "EN:account-state",
        R.string.settings_server_error_account_locked to "EN:account-locked",
        999999 to "EN:generic-fallback",
    )

    private val chineseStrings = mapOf(
        R.string.settings_server_error_attachment_missing to "附件不存在",
        R.string.settings_server_error_attachment_expired to "附件已过期",
        R.string.settings_server_error_attachment_save_failed to "附件保存失败",
        R.string.settings_server_error_rate_limited to "请求过于频繁，请稍后再试",
        R.string.settings_server_error_account_state to "账号状态异常",
        R.string.settings_server_error_account_locked to "该账号已被临时锁定，请稍后再试",
        999999 to "操作失败",
    )

    private fun localize(raw: String?, fallbackId: Int, zh: Boolean = false): String =
        SettingsServerErrorText.localize(raw, fallbackId) { id ->
            (if (zh) chineseStrings else englishStrings)[id] ?: "EN:$id"
        }

    /** Compose 侧重载：已知文案由 stringResource 预先解析后传入。 */
    private fun localizeWithMap(raw: String?, fallback: String, zh: Boolean = false): String =
        SettingsServerErrorText.localize(raw, fallback, if (zh) chineseStrings else englishStrings)

    @Test
    fun `blank message falls back to the localized string`() {
        assertEquals("EN:generic-fallback", localize(null, 999999))
        assertEquals("EN:generic-fallback", localize("   ", 999999))
    }

    @Test
    fun `known server message is mapped to the localized string`() {
        assertEquals(
            "EN:attachment-missing",
            localize("附件不存在", 999999)
        )
        assertEquals(
            "EN:rate-limited",
            localize("请求过于频繁，请稍后再试", 999999)
        )
        assertEquals(
            "EN:account-locked",
            localize("该账号已被临时锁定，请稍后再试", 999999)
        )
    }

    @Test
    fun `unknown chinese server message never leaks into an english screen`() {
        assertEquals("EN:generic-fallback", localize("附件分块与已上传内容冲突", 999999))
        assertEquals("EN:generic-fallback", localize("该用户不是群成员", 999999))
    }

    @Test
    fun `unknown non chinese message is kept as is`() {
        assertEquals("Network unreachable", localize("Network unreachable", 999999))
    }

    @Test
    fun `chinese screen keeps the original chinese server message`() {
        assertEquals("附件分块与已上传内容冲突", localize("附件分块与已上传内容冲突", 999999, zh = true))
        assertEquals("操作失败", localize(null, 999999, zh = true))
    }

    @Test
    fun `known server message is mapped in the chinese screen too`() {
        assertEquals("附件不存在", localize("附件不存在", 999999, zh = true))
    }

    @Test
    fun `composable overload maps known messages without a context lookup`() {
        assertEquals(
            "EN:attachment-missing",
            localizeWithMap("附件不存在", "EN:generic-fallback")
        )
        assertEquals(
            "EN:rate-limited",
            localizeWithMap("请求过于频繁，请稍后再试", "EN:generic-fallback")
        )
    }

    @Test
    fun `composable overload never leaks chinese into an english screen`() {
        assertEquals(
            "EN:generic-fallback",
            localizeWithMap("附件分块与已上传内容冲突", "EN:generic-fallback")
        )
        assertEquals("EN:generic-fallback", localizeWithMap(null, "EN:generic-fallback"))
    }

    @Test
    fun `composable overload keeps the original chinese message on a chinese screen`() {
        assertEquals(
            "附件分块与已上传内容冲突",
            localizeWithMap("附件分块与已上传内容冲突", "操作失败", zh = true)
        )
    }
}
