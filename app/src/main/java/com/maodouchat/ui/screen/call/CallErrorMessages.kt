package com.maodouchat.ui.screen.call

import android.app.Application
import com.maodouchat.R
import com.maodouchat.domain.calls.CallErrorMessage
import com.maodouchat.domain.calls.CallErrorReason
import com.maodouchat.domain.calls.CallErrorText
import com.maodouchat.domain.calls.SignalingException

// 文案簇：从 CallViewModel 纯搬移——text()/failureReason() 原样搬入，
// 各 controller 的接线 lambda 不变，VM 只留同签名委托。
// failureReason 的按码分流决策在 :domain:calls（CallErrorReason），这里只做资源映射。
// 普通异常（网络/WebRTC 运行错误）的 message 是系统英文串或内部 token，**不能**直出；
// 只有已本地化的已知 token 才映射到 resources，其余一律落到「网络异常」。
internal class CallErrorMessages(application: Application) {
    private val app = application

    /**
     * 受控文案出口：带 `%1$s` 的通话模板（初始化/接听/群发起/信令处理/组件下载）会把
     * 控制器的 `e.message` 当参数传入。这里统一把「不是本应用资源文案」的参数
     * 换成 `call_setup_failed`，避免原始 Throwable 文本经模板直出。
     */
    fun text(id: Int, vararg args: Any): String {
        val safeArgs = if (id in DETAIL_TEMPLATE_IDS) {
            args.map { arg -> sanitizeFormatArgument(arg) }.toTypedArray()
        } else {
            args
        }
        return app.getString(id, *safeArgs)
    }

    private fun sanitizeFormatArgument(arg: Any): Any {
        val raw = arg as? String ?: return arg
        if (isLocalizedCopy(raw)) return raw
        return literalFailureReason(raw)
    }

    /**
     * 只放行「来自本应用 strings.xml 的文案」：含中文，或与当前 locale 下
     * 本类会产出的几条固定文案完全相等。系统异常串（英文 socket/类名/内部 token）一律不放行。
     */
    private fun isLocalizedCopy(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.any { it in '\u4E00'..'\u9FFF' }) return true
        return LOCALIZED_COPY_IDS.any { id -> app.getString(id) == trimmed }
    }

    private companion object {
        /** 带 `%1$s` 且参数来自 `Throwable.message` 的模板。 */
        val DETAIL_TEMPLATE_IDS = listOf(
            R.string.call_initialization_failed,
            R.string.call_answer_failed,
            R.string.call_group_start_failed,
            R.string.call_handle_signaling_failed,
            R.string.call_webrtc_download_failed,
        )

        /** 控制器作为模板参数传入的合法本应用文案。 */
        val LOCALIZED_COPY_IDS = listOf(
            R.string.call_network_error,
            R.string.call_setup_failed,
            R.string.call_microphone_permission_required,
            R.string.call_camera_permission_required,
            R.string.call_unknown_error,
        )
    }

    fun failureReason(error: Throwable): String =
        when {
            error is SignalingException -> signalingFailureReason(error)
            else -> when (val resolved = CallErrorReason.resolve(error)) {
                is CallErrorText.Literal -> literalFailureReason(resolved.text)
                is CallErrorText.Res -> text(callErrorMessageResId(resolved.message), *resolved.args.toTypedArray())
            }
        }

    /**
     * `CallErrorReason` 把普通异常的 `message` 原样交出来（它是纯域层，不持有资源）。
     * 这一层必须把「用户能读的已知原因」与「系统/内部串」分开：
     * - WebRTC 权限/建联 token → 明确的权限/初始化文案，并给出可操作指引；
     * - 其余（socket、host、Exception 类名、JSON）→ 网络异常，绝不透传。
     */
    private fun literalFailureReason(raw: String): String = when (raw.trim()) {
        "microphone_permission_required" -> text(R.string.call_microphone_permission_required)
        "camera_permission_required" -> text(R.string.call_camera_permission_required)
        "peer connection unavailable",
        "peer connection released before local offer",
        "peer connection released before answer",
        "peer connection released before local answer",
        "offer creation returned no SDP",
        "answer creation returned no SDP",
        "group peer session unavailable" -> text(R.string.call_setup_failed)
        else -> text(R.string.call_network_error)
    }

    private fun signalingFailureReason(error: SignalingException): String = when {
        error.code == "CALL_INVITE_RATE_LIMITED" ->
            text(R.string.call_rate_limited, error.retryAfterSeconds ?: 60)
        error.code == "CALL_SIGNAL_STALE" -> text(R.string.call_error_stale)
        error.statusCode == 400 -> text(R.string.call_error_invalid_request)
        error.statusCode == 403 -> text(R.string.call_error_forbidden)
        error.statusCode == 404 -> text(R.string.call_error_user_not_found)
        error.statusCode == 409 -> text(R.string.call_error_stale)
        else -> text(R.string.call_network_error)
    }
}

internal fun callErrorMessageResId(message: CallErrorMessage): Int = when (message) {
    CallErrorMessage.RATE_LIMITED -> R.string.call_rate_limited
    CallErrorMessage.NETWORK_ERROR -> R.string.call_network_error
}
