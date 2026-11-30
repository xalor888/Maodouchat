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
internal class CallErrorMessages(application: Application) {
    private val app = application

    fun text(id: Int, vararg args: Any): String = app.getString(id, *args)

    fun failureReason(error: Throwable): String =
        when {
            error is SignalingException -> signalingFailureReason(error)
            else -> when (val resolved = CallErrorReason.resolve(error)) {
                is CallErrorText.Literal -> resolved.text
                is CallErrorText.Res -> text(callErrorMessageResId(resolved.message), *resolved.args.toTypedArray())
            }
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
