package com.maodouchat.domain.contacts

import com.maodouchat.core.model.ApiException

/**
 * 通讯录举报网络端口 + 失败归类。
 *
 * 举报失败时**不得**把 `block_report_disabled` 这类内部码或服务端中文原文直显到英文界面。
 * 归类规则放在纯函数里单测，app 侧只负责把分类映射到本地化资源。
 */
interface ContactsReportPort {
    suspend fun submit(
        token: String,
        targetType: String,
        targetId: String,
        chatId: String?,
        messageId: String?,
        reason: String,
        description: String?,
    ): Result<Unit>
}

enum class ContactsReportFailure {
    FEATURE_DISABLED_BY_ADMIN,
    RATE_LIMITED,
    UNKNOWN,
}

object ContactsReportFailurePolicy {

    private val rateLimitedMessages = setOf(
        "举报过于频繁，请稍后再试",
        "操作过于频繁，请稍后再试",
        "请求过于频繁，请稍后再试",
        "请求过于频繁",
    )

    fun classify(statusCode: Int?, serverCode: String?, serverMessage: String?): ContactsReportFailure {
        when (serverCode?.trim()?.uppercase()) {
            "BLOCK_REPORT_DISABLED" -> return ContactsReportFailure.FEATURE_DISABLED_BY_ADMIN
            "RATE_LIMITED", "TOO_MANY_REQUESTS" -> return ContactsReportFailure.RATE_LIMITED
        }
        // 服务端 403 响应只回 `{"error":"block_report_disabled"}`，没有独立 code 字段。
        if (serverMessage?.trim() == "block_report_disabled") {
            return ContactsReportFailure.FEATURE_DISABLED_BY_ADMIN
        }
        if (serverMessage?.trim() in rateLimitedMessages) return ContactsReportFailure.RATE_LIMITED
        if (statusCode == 429) return ContactsReportFailure.RATE_LIMITED
        return ContactsReportFailure.UNKNOWN
    }

    fun classify(error: Throwable?): ContactsReportFailure {
        val api = error as? ApiException ?: return ContactsReportFailure.UNKNOWN
        return classify(api.statusCode, api.serverCode, api.serverMessage)
    }
}
