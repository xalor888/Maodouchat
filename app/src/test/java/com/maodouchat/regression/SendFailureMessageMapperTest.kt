package com.maodouchat.regression

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.domain.messaging.LocalCryptoNotReadyException
import com.maodouchat.domain.messaging.SendFailureKind
import com.maodouchat.domain.messaging.SendFailurePresenter
import com.maodouchat.ui.screen.chatdetail.sendFailureMessageResId
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * 缺陷 D2 · 发送失败时把内部错误码 `signal_local_crypto_not_ready` 直接展示给用户
 *
 * 对应文档：`docs/defects-audit.md` →「P0」→ D2
 *
 * 生产修复（main @ d9ec01306，PR #2303）：
 * - `SendFailurePresenter.classify(error)` 只按异常类型归到
 *   `SendFailureKind.CRYPTO_NOT_READY / NETWORK / UNKNOWN`，**从不读 `message`**；
 * - `ChatDetailGateways.sendFailureMessageResId(kind)` 把 kind 映射到
 *   `chat_send_crypto_not_ready / chat_send_network_failed / chat_send_failed`；
 * - `ChatDetailDeps` 注入 `sendFailureText = { host.text(sendFailureMessageResId(it)) }`。
 *
 * 本测试直接打真实生产映射（不模拟 `error.message`、不复制映射表），断言：
 * 1. 三个 kind → 三个确定的资源 id；
 * 2. 资源文案本身不含任何 snake_case 内部 reason；
 * 3. 任何异常（含自定义 reason）经真实 `classify → resId` 链路都不会把内部码带到用户面前；
 * 4. 未知 kind / 未知异常走安全 fallback（`chat_send_failed`），且与其它两种不同。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SendFailureMessageMapperTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** 内部错误码的形状：全小写 + 下划线，例如 signal_local_crypto_not_ready。 */
    private val internalCodeShape = Regex("^[a-z][a-z0-9]*(_[a-z0-9]+)+$")

    private fun textFor(kind: SendFailureKind): String =
        context.getString(sendFailureMessageResId(kind))

    private fun assertNoInternalReason(text: String, label: String) {
        assertFalse(
            internalCodeShape.matches(text.trim()),
            "$label：用户可见文案不能是内部错误码本身（拿到的是 \"$text\"）",
        )
        assertFalse(
            text.contains("signal_local_crypto_not_ready"),
            "$label：用户可见文案不得内嵌 signal_local_crypto_not_ready（拿到的是 \"$text\"）",
        )
        assertFalse(
            Regex("signal_[a-z0-9_]+").containsMatchIn(text),
            "$label：任何 signal_* 内部 reason 都不该出现在文案里（拿到的是 \"$text\"）",
        )
    }

    @Test
    fun `crypto not ready maps to its dedicated resource`() {
        assertEquals(
            R.string.chat_send_crypto_not_ready,
            sendFailureMessageResId(SendFailureKind.CRYPTO_NOT_READY),
            "CRYPTO_NOT_READY 必须映射到 chat_send_crypto_not_ready",
        )
        val text = textFor(SendFailureKind.CRYPTO_NOT_READY)
        assertTrue(text.isNotBlank(), "CRYPTO_NOT_READY 的文案不能为空")
        assertNoInternalReason(text, "CRYPTO_NOT_READY")
    }

    @Test
    fun `network maps to its dedicated resource`() {
        assertEquals(
            R.string.chat_send_network_failed,
            sendFailureMessageResId(SendFailureKind.NETWORK),
            "NETWORK 必须映射到 chat_send_network_failed",
        )
        val text = textFor(SendFailureKind.NETWORK)
        assertTrue(text.isNotBlank(), "NETWORK 的文案不能为空")
        assertNoInternalReason(text, "NETWORK")
    }

    @Test
    fun `unknown kind has a safe fallback that differs from the other two`() {
        assertEquals(
            R.string.chat_send_failed,
            sendFailureMessageResId(SendFailureKind.UNKNOWN),
            "UNKNOWN 必须落到安全兜底 chat_send_failed",
        )
        val text = textFor(SendFailureKind.UNKNOWN)
        assertTrue(text.isNotBlank(), "UNKNOWN 的兜底文案不能为空")
        assertNoInternalReason(text, "UNKNOWN")
        // 负向断言：兜底不能误吞成「加密未就绪」或「网络失败」，否则用户会被误导。
        assertNotEquals(
            R.string.chat_send_crypto_not_ready,
            sendFailureMessageResId(SendFailureKind.UNKNOWN),
            "UNKNOWN 不得冒充 CRYPTO_NOT_READY",
        )
        assertNotEquals(
            R.string.chat_send_network_failed,
            sendFailureMessageResId(SendFailureKind.UNKNOWN),
            "UNKNOWN 不得冒充 NETWORK",
        )
        val ids = SendFailureKind.entries.map(::sendFailureMessageResId)
        assertEquals(
            SendFailureKind.entries.size,
            ids.distinct().size,
            "三个 kind 必须映射到三个不同资源，否则会有 kind 显示错误文案",
        )
    }

    @Test
    fun `every kind text is free of internal reasons`() {
        SendFailureKind.entries.forEach { kind ->
            assertNoInternalReason(textFor(kind), kind.name)
        }
    }

    @Test
    fun `local crypto reason never reaches user facing text`() {
        // 真实链路：异常 → SendFailurePresenter.classify → sendFailureMessageResId → 文案。
        // 默认 reason 与自定义 reason 都必须被类型分类吃掉，而不是被当文案透出。
        listOf(
            LocalCryptoNotReadyException(),
            LocalCryptoNotReadyException(reason = "signal_device_pending_approval"),
        ).forEach { error ->
            val kind = SendFailurePresenter.classify(error)
            assertEquals(SendFailureKind.CRYPTO_NOT_READY, kind, "加密未就绪异常必须归为 CRYPTO_NOT_READY")
            assertNoInternalReason(textFor(kind), "classify(${error.message})")
        }
    }

    @Test
    fun `unknown exception falls back without leaking its message`() {
        // 负向：一个 message 恰好是内部码形状的普通异常，也必须归到 UNKNOWN 并显示兜底文案。
        val kind = SendFailurePresenter.classify(RuntimeException("signal_device_pending_approval"))
        assertEquals(SendFailureKind.UNKNOWN, kind, "普通异常必须是 UNKNOWN，不能因 message 内容改分类")
        assertEquals(
            R.string.chat_send_failed,
            sendFailureMessageResId(kind),
            "未知异常必须走 chat_send_failed 兜底",
        )
        assertNoInternalReason(context.getString(sendFailureMessageResId(kind)), "UNKNOWN fallback")
    }

    @Test
    fun `sanity - shape check separates readable text from internal codes`() {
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
