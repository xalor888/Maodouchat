package com.maodouchat.core.model

data class ServerInfo(
    val name: String,
    val description: String,
    val announcement: String,
    val contactUrl: String,
    val version: String,
    val registrationOpen: Boolean,
    val baseUrl: String,
    /**
     * 服务端能力位（`/api/server/info` 的 `features`）。**必须放在末尾且都有默认值**：
     * 既有调用方（含测试）是按位置传 7 个参数的，新字段插在中间会直接编译失败。
     * 缺省 true —— 旧服务端不返回 features 时不能因字段缺失而隐藏功能。
     */
    val botFeaturesAvailable: Boolean = true,
    val developerFeaturesAvailable: Boolean = true,
    val adminFeaturesAvailable: Boolean = true,
)
