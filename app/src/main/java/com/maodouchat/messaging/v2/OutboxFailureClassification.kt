package com.maodouchat.messaging.v2

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.domain.messaging.LocalCryptoNotReadyException
import com.maodouchat.domain.messaging.NoRecipientDevicesException
import com.maodouchat.domain.messaging.OutboxFailurePolicy
import java.io.IOException

/**
 * 发件箱失败的「可恢复性」分类：决定这次失败该不该进入放弃终态。
 *
 * - [Kind.PERMANENT]：沿用 [OutboxFailurePolicy.isPermanentFailure] 的既有语义（4xx 中排除
 *   408/429 与覆盖缺口/群版本缺口）。这类错误重试多少次都不会成功，第一次即可放弃。
 * - [Kind.RECOVERABLE_GAP]：设备覆盖缺口 / 群版本不一致。不是终态，保留 outbox 行；
 *   重新加密与 15 分钟长退避由 [com.maodouchat.domain.messaging.OutboxRetryPolicy] 决定。
 * - [Kind.TRANSIENT]：可证明的暂时性故障——IOException（含 DNS / 连接拒绝 / SocketTimeout
 *   与本地 Signal 存储暂时不可用）、NETWORK/TIMEOUT/INVALID_RESPONSE、5xx、408/429、
 *   本机加密未就绪、收件人暂无设备（等对方注册设备即可自愈）。断网不是「这条消息
 *   永远发不出去」，消息必须留在 outbox，网络恢复后由既有 flush/wake 自动补发，
 *   只有 24h 绝对年龄会放弃。
 * - [Kind.UNKNOWN]：其余未知异常。保守起见仍走旧的 8 次上限：无法证明它可自愈，
 *   就不该让一条坏消息打 24 小时请求。
 */
internal object OutboxFailureClassification {

    enum class Kind { TRANSIENT, PERMANENT, RECOVERABLE_GAP, UNKNOWN }

    fun classify(error: Exception): Kind = when {
        OutboxFailurePolicy.needsFreshEncryption(error) -> Kind.RECOVERABLE_GAP
        OutboxFailurePolicy.isPermanentFailure(error) -> Kind.PERMANENT
        error.isTransientFailure() -> Kind.TRANSIENT
        else -> Kind.UNKNOWN
    }

    private fun Exception.isTransientFailure(): Boolean =
        generateSequence<Throwable>(this) { it.cause }.any { cause ->
            when (cause) {
                is LocalCryptoNotReadyException,
                is NoRecipientDevicesException,
                is IOException -> true
                is IllegalStateException -> cause.message == "signal_not_initialized"
                is ApiException -> cause.kind in TRANSIENT_API_KINDS ||
                    cause.statusCode == 408 ||
                    cause.statusCode == 429 ||
                    (cause.statusCode != null && cause.statusCode in 500..599)
                else -> false
            }
        }

    private val TRANSIENT_API_KINDS = setOf(
        ApiFailureKind.NETWORK,
        ApiFailureKind.TIMEOUT,
        ApiFailureKind.INVALID_RESPONSE,
    )
}
