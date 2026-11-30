package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * 发送失败 → 用户可理解的文案种类。
 *
 * D2：`ChatComposerSendController` / `ChatInlineSendController` 此前把 `error.message`
 * 直接塞进 `groupEncryptionWarning`，于是 `LocalCryptoNotReadyException` 的内部 reason
 * （`signal_local_crypto_not_ready`）被原样渲染给用户。这里只产出**种类**，
 * 文案由 app 侧资源提供（编排层注入 `(SendFailureKind) -> String`）；原始异常信息只允许进日志。
 */
enum class SendFailureKind {
    /** 本地 Signal 状态尚未恢复（新设备待批准等）：可重试，也可能需要另一台已确认设备批准。 */
    CRYPTO_NOT_READY,

    /** 超时 / 断网 / DNS 等传输层失败。 */
    NETWORK,

    /** 其余一切失败。 */
    UNKNOWN,
}

object SendFailurePresenter {

    /**
     * 只按类型分类，**从不**读取 `message`：内部 reason 不能成为展示文案。
     * 沿 cause 链判断，包装过的异常同样要认出来。
     */
    fun classify(error: Throwable): SendFailureKind = when {
        error.hasCryptoNotReadyInChain() -> SendFailureKind.CRYPTO_NOT_READY
        error.isNetworkFailure() -> SendFailureKind.NETWORK
        else -> SendFailureKind.UNKNOWN
    }
}

/** 沿 cause 链查找：包装过的加密未就绪异常同样要认出来。 */
private fun Throwable.hasCryptoNotReadyInChain(): Boolean =
    generateSequence(this) { it.cause }.any { it is LocalCryptoNotReadyException }

private fun Throwable.isNetworkFailure(): Boolean {
    if (this is ApiException && kind in NETWORK_KINDS) return true
    return generateSequence(this) { it.cause }.any { cause ->
        cause is SocketTimeoutException ||
            cause is UnknownHostException ||
            cause is ConnectException ||
            cause is NoRouteToHostException ||
            cause is IOException
    }
}

private val NETWORK_KINDS = setOf(ApiFailureKind.TIMEOUT, ApiFailureKind.NETWORK)
