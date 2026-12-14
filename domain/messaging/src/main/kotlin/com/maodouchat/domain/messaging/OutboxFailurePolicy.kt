package com.maodouchat.domain.messaging

import com.maodouchat.core.crypto.SignalExchangeException
import com.maodouchat.core.model.ApiException

/**
 * 发件箱发送/准备失败后的处置判定。纯逻辑：调用方按返回结果落库或改重试状态，
 * 这里不碰 DAO、不碰时钟。
 */
object OutboxFailurePolicy {
    /** 准备阶段排队了一个 Sender Key 信箱项时，发送失败的错误消息。 */
    const val SENDER_KEY_COVERAGE_PENDING = "sender_key_coverage_pending"

    /** 服务端明确说「这条永远发不出去」的 4xx：重试没有意义，直接进放弃终态。 */
    private val PERMANENT_EXCLUDED_STATUSES = setOf(401, 408, 429)

    /** 密文按旧覆盖集/旧群版本加密，重新准备后还能成功。 */
    private val RECOVERABLE_ENCRYPTION_CODES = setOf(
        "DEVICE_COVERAGE_MISMATCH",
        "GROUP_REVISION_MISMATCH",
    )

    /** 设备/附件尚未就绪的冲突：等设备绑定、槽位自愈或上传完成后还能成功。 */
    private val RECOVERABLE_CONFLICT_CODES = setOf(
        "DEVICE_NOT_READY",
        "DEVICE_IDENTITY_MISMATCH",
        "ATTACHMENT_NOT_READY",
    )

    private val RECOVERABLE_SERVER_CODES = RECOVERABLE_ENCRYPTION_CODES + RECOVERABLE_CONFLICT_CODES

    private const val MAX_CAUSE_DEPTH = 16

    /**
     * 群控消息（Sender Key 分发/密钥请求）撞上服务端群成员版本过期：这条已无法重发，
     * 直接丢弃，等新一轮准备重新取快照。
     */
    fun shouldDiscardStaleGroupControl(error: Exception, kind: String): Boolean =
        serverCode(error) == "GROUP_REVISION_MISMATCH" &&
            MessagingV2GroupControlPolicy.isGroupControl(kind)

    /**
     * 服务端说设备覆盖或群成员版本对不上：密文是按旧覆盖集/旧版本加密的，
     * 重试必须回到准备态重新加密，而不是原样重发。
     */
    fun needsFreshEncryption(error: Exception): Boolean =
        serverCode(error) in RECOVERABLE_ENCRYPTION_CODES

    /**
     * 准备阶段刚排队了 Sender Key 信箱项：数据消息不用等指数退避，
     * 当前 flush 就能把那条先发出去，立刻重试即可。
     */
    fun isSenderKeyCoveragePending(errorMessage: String?): Boolean =
        errorMessage == SENDER_KEY_COVERAGE_PENDING

    /**
     * 4xx 里明确表示「这条消息永远不会成功」的：不是暂时性故障，重试没有意义。
     *
     * 排除：
     * - 401 鉴权失效——刷新 token 或重新登录后还能成功；
     * - 408 超时 / 429 限流——暂时性的，退避后还能成功；
     * - 设备覆盖/群版本不一致——可恢复，走重新加密；
     * - 设备/附件尚未就绪的三类 409——等前置状态完成后还能成功；
     * - 非 HTTP/API 失败（网络中断、本地加密失败等）——不在这里下结论。
     */
    fun isPermanentFailure(error: Exception): Boolean {
        val status = statusCode(error) ?: return false
        return status in 400..499 &&
            status !in PERMANENT_EXCLUDED_STATUSES &&
            serverCode(error) !in RECOVERABLE_SERVER_CODES
    }

    /** 401 只能暂停发送，等 ApiService 刷新 token 或用户重新登录。 */
    fun isAuthenticationFailure(error: Throwable?): Boolean =
        statusCode(error) == 401

    /** 设备/附件前置状态未就绪的 409：保留 outbox 行，退避后重试。 */
    fun isRecoverableConflict(error: Throwable?): Boolean =
        serverCode(error) in RECOVERABLE_CONFLICT_CODES

    /**
     * 沿 cause 链取第一个稳定服务端码。发送链路会把 [ApiException] 包进
     * [SignalExchangeException] 或普通异常，顶层强转会让可恢复判定失效。
     */
    fun serverCode(error: Throwable?): String? {
        for (cause in causeChain(error)) {
            val code = when (cause) {
                is ApiException -> cause.serverCode
                is SignalExchangeException -> cause.serverCode
                else -> null
            }
            if (!code.isNullOrBlank()) return code
        }
        return null
    }

    /** 沿 cause 链取第一个 HTTP 状态码，供分类与 401 暂停判定使用。 */
    fun statusCode(error: Throwable?): Int? {
        for (cause in causeChain(error)) {
            val status = when (cause) {
                is ApiException -> cause.statusCode
                is SignalExchangeException -> cause.statusCode
                else -> null
            }
            if (status != null) return status
        }
        return null
    }

    private fun causeChain(error: Throwable?): Sequence<Throwable> =
        if (error == null) {
            emptySequence()
        } else {
            generateSequence(error) { it.cause }.take(MAX_CAUSE_DEPTH)
        }
}
