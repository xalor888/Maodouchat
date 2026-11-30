package com.maodouchat.server.service

/**
 * B03：身份密钥安全事件纯策略（动作码与 detail 格式）。
 * 不写库；由 [IdentitySecurityEventRecorder] 持久化。
 */
object IdentitySecurityEventPolicy {
    const val ACTION_MISMATCH = "IDENTITY_KEY_MISMATCH"
    const val ACTION_PUBLISHED = "IDENTITY_KEY_PUBLISHED"
    const val ACTION_IDENTITY_RESET = "IDENTITY_KEY_RESET"

    /**
     * 连续身份不一致达到多少次才吊销 auth session（W26）。
     *
     * 单次不一致**不**吊销：吊销会让客户端永远无法自愈（换槽重传用的还是那枚已被吊销的
     * session，服务端会一直回冲突），一次身份不一致会被放大成"整台设备登出 + 后续全部
     * 401"的 401 风暴。连续多次不一致才是劫持信号——那才吊销。
     */
    const val MAX_CONSECUTIVE_IDENTITY_MISMATCHES = 3

    fun mismatchDetail(deviceId: Int, authSessionId: String): String =
        "deviceId=$deviceId session=$authSessionId"

    fun publishedDetail(deviceId: Int): String =
        "deviceId=$deviceId"

    fun resetDetail(deviceCount: Int, detachedSessionCount: Int): String =
        "devices=$deviceCount sessions=$detachedSessionCount"

    /** 同槽位身份不一致时，当前 auth session 必须吊销，避免继续绑定错误本地密钥。 */
    fun shouldRevokeAuthSessionOnMismatch(): Boolean = true
}
