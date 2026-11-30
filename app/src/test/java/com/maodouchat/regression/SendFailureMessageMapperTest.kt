package com.maodouchat.regression

import com.maodouchat.domain.messaging.LocalCryptoNotReadyException
import org.junit.Ignore
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 缺陷 D2 · 发送失败时把内部错误码 `signal_local_crypto_not_ready` 直接展示给用户
 *
 * 对应文档：`docs/defects-audit.md` →「P0（崩溃 / 数据丢失 / 功能完全不可用）」→ D2
 *
 * 期望行为：任何用户可见文案都不得包含内部错误码（snake_case 形式的 reason 字符串）。
 * 用户应看到可理解的说明 + 「重试 / 查看设备 / 批准设备」入口。
 *
 * 现状（main @ 5675ce01b）：`ChatComposerSendController.kt:157`
 * `groupEncryptionWarning = result.error.message?.take(120) ?: text(sendFailedRes)`
 * 把异常 message（即 `signal_local_crypto_not_ready`）原样当横幅标题。
 *
 * 真机复现：甲账号进单聊 → 发送文本 → 同屏出现 ①`signal_local_crypto_not_ready`
 * ②`No secure session yet...` ③红色感叹号 + `Send failed`。
 * 证据 `/tmp/md/audit/B18-sent.png`、`B54-groupsent.png`。
 *
 * 本测试守住「内部错误码不得泄漏」这条底线：修复后应有一个 mapper 把异常映射成
 * 用户文案，届时把 `userFacingSendFailureText()` 换成真实的 mapper 调用并删掉 `@Ignore`。
 */
class SendFailureMessageMapperTest {

    /** 内部错误码的形状：全小写 + 下划线，例如 signal_local_crypto_not_ready。 */
    private val internalCodeShape = Regex("^[a-z][a-z0-9]*(_[a-z0-9]+)+$")

    /**
     * 模拟当前生产代码的取值方式：直接把 `error.message` 当用户文案。
     * 修复后这里应替换为真实的 mapper（例如 `SendFailureTextMapper.map(error, res)`）。
     */
    private fun userFacingSendFailureText(error: Throwable): String =
        error.message?.take(120) ?: "Send failed"

    @Ignore("D2 未修复：ChatComposerSendController 直接把 error.message 当横幅文案")
    @Test
    fun `internal reason code must not leak into user facing text`() {
        val error = LocalCryptoNotReadyException()
        val shown = userFacingSendFailureText(error)

        assertFalse(
            internalCodeShape.matches(shown.trim()),
            "用户可见文案不能是内部错误码本身（拿到的是 \"$shown\"）。" +
                "D2：应映射成可读说明，并提供重试/批准设备入口",
        )
    }

    @Ignore("D2 未修复：ChatComposerSendController 直接把 error.message 当横幅文案")
    @Test
    fun `internal reason code must not appear inside user facing text`() {
        val error = LocalCryptoNotReadyException()
        val shown = userFacingSendFailureText(error)

        assertFalse(
            shown.contains("signal_local_crypto_not_ready"),
            "用户可见文案不得内嵌内部错误码 signal_local_crypto_not_ready（拿到的是 \"$shown\"）",
        )
    }

    @Ignore("D2 未修复：ChatComposerSendController 直接把 error.message 当横幅文案")
    @Test
    fun `custom reason is also treated as internal`() {
        // 修复时要保证不是只对默认 reason 特判——任何 snake_case reason 都不该外泄。
        val error = LocalCryptoNotReadyException(reason = "signal_device_pending_approval")
        val shown = userFacingSendFailureText(error)

        assertFalse(
            internalCodeShape.matches(shown.trim()),
            "任意内部 reason 都不得直接当用户文案（拿到的是 \"$shown\"）",
        )
    }

    @Ignore("D2 未修复：ChatComposerSendController 直接把 error.message 当横幅文案")
    @Test
    fun `sanity - readable text passes the shape check`() {
        // 反向断言：确认上面的正则确实能区分「可读文案」与「内部错误码」，
        // 否则 D2 的断言会变成永远通过的假绿。
        assertFalse(
            internalCodeShape.matches("This device has not finished setting up encryption yet"),
            "可读文案不应被误判成内部错误码",
        )
        assertTrue(
            internalCodeShape.matches("signal_local_crypto_not_ready"),
            "signal_local_crypto_not_ready 必须被识别为内部错误码",
        )
    }
}
