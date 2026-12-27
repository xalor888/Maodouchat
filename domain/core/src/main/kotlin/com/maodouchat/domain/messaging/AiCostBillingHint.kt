package com.maodouchat.domain.messaging

// 计费提示簇：按错误码决定 UI 应展示哪种计费提示、手动重试按钮旁是否标注「可能再次计费」。
internal object AiCostBillingHint {

    private val OUTCOME_UNKNOWN_CODES = setOf(
        "OUTCOME_UNKNOWN",
        "TIMEOUT",
        "UNKNOWN",
        "INTERRUPTED",
    )

    private val EXTRA_RETRY_BILLING_WARNING_CODES = setOf(
        "SERVER",
        "EMPTY_RESULT",
        "INVALID_RESPONSE",
        AiCostVisibilityPolicy.ERROR_CANCELLED,
    )

    private fun isRateLimitCode(code: String): Boolean =
        code == AiCostVisibilityPolicy.ERROR_RATE_LIMIT || code.startsWith("RATE_LIMIT")

    private fun isQuotaCode(code: String): Boolean =
        code == AiCostVisibilityPolicy.ERROR_QUOTA ||
            code.contains("QUOTA") ||
            code.contains("BUDGET") ||
            code.contains("PAYMENT") ||
            code.contains("BILLING") ||
            code.contains("INSUFFICIENT")

    fun billingHintFor(
        errorCode: String?,
        isStreaming: Boolean = false,
        isFailed: Boolean = false,
        hasScheduledAutoRetry: Boolean = false
    ): BillingHint {
        val code = AiCostErrorCodeCodec.baseErrorCode(errorCode)
        return when {
            isStreaming -> BillingHint.IN_FLIGHT_MAY_BILL
            code == AiCostVisibilityPolicy.ERROR_CANCELLED -> BillingHint.CANCELLED_PARTIAL_MAY_BILL
            isRateLimitCode(code) || code.contains("TOO_MANY") ->
                BillingHint.RATE_LIMITED_WAIT
            isQuotaCode(code) ->
                BillingHint.QUOTA_EXCEEDED
            code in OUTCOME_UNKNOWN_CODES -> BillingHint.OUTCOME_UNKNOWN_MAY_BILL
            hasScheduledAutoRetry -> BillingHint.SAFE_AUTO_RETRY
            isFailed && code.isNotBlank() -> BillingHint.RETRY_MAY_BILL_AGAIN
            else -> BillingHint.NONE
        }
    }

    /** 手动重试按钮旁是否应展示「可能再次计费」 */
    fun shouldWarnRetryBills(errorCode: String?): Boolean {
        val code = AiCostErrorCodeCodec.baseErrorCode(errorCode)
        if (code.isBlank() || code == "CONNECTION_NOT_ESTABLISHED") return false
        if (isRateLimitCode(code) || isQuotaCode(code)) return true
        return code in OUTCOME_UNKNOWN_CODES || code in EXTRA_RETRY_BILLING_WARNING_CODES
    }
}
