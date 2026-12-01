package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ApiException

/**
 * 发件箱失败后的重试决策。纯逻辑：调用方按返回结果落库改状态，
 * 这里不碰 DAO、不碰时钟。状态字符串仍由 app 侧的实体常量承载，
 * 这里只说“回准备态重加密”还是“原样重发”。
 */
object OutboxRetryPolicy {
    enum class RetryTarget { RE_ENCRYPT, RESEND }

    data class Decision(
        val target: RetryTarget,
        val nextAttemptAt: Long,
        val errorCode: String,
    )

    fun decide(
        error: Exception,
        failedWhilePreparing: Boolean,
        attempts: Int,
        now: Long,
    ): Decision {
        val target =
            if (failedWhilePreparing || OutboxFailurePolicy.needsFreshEncryption(error)) {
                RetryTarget.RE_ENCRYPT
            } else {
                RetryTarget.RESEND
            }
        val nextAttemptAt =
            if (OutboxFailurePolicy.isSenderKeyCoveragePending(error.message)) {
                // 准备阶段刚排队了 Sender Key 信箱项：当前 flush 就能把它先发出去，
                // 数据消息立刻重试即可，指数退避只会无谓拖住一次本可成功的群发。
                now
            } else if (
                error is ApiException &&
                OutboxGiveUpPolicy.isRecoverableCoverageGap(error.serverCode) &&
                attempts >= OutboxGiveUpPolicy.MAX_SEND_ATTEMPTS
            ) {
                // 8 次快速重加密仍未覆盖到对方设备：转入等待设备态，每 15 分钟复查。
                // 之前的 1s/2s/4s… 短退避保留——普通的设备列表变化通常一次重加密就能恢复。
                // 调用方仍把状态写成 RETRY_PREPARE（命中后要重新加密），下一个 flush 自动拾取。
                now + OutboxGiveUpPolicy.DEVICE_WAIT_RETRY_MS
            } else {
                MessagingV2RetryPolicy.nextAttemptAt(now, attempts)
            }
        return Decision(
            target = target,
            nextAttemptAt = nextAttemptAt,
            errorCode = coverageAwareErrorCode(error),
        )
    }

    private fun coverageAwareErrorCode(error: Throwable): String =
        if (
            error is ApiException &&
            OutboxGiveUpPolicy.isRecoverableCoverageGap(error.serverCode)
        ) {
            // 用服务端稳定码落库，而不是截断后的异常文本（后者还会带上服务端中文说明），
            // 这样 UI 与 DAO 都能精确识别「等待设备」。
            OutboxGiveUpPolicy.DEVICE_COVERAGE_MISMATCH
        } else {
            messagingErrorCode(error)
        }
}
