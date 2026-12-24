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
     * 服务端能力位里的 `features.bots`。**放在末尾且带默认值**：既有调用方（含测试）按位置传
     * 前 7 个参数，新字段插在中间会直接编译失败；缺省 true —— 旧服务端不返回 `features`
     * 时不能因字段缺失而隐藏功能。
     *
     * **只解析客户端真正会用的那一位**：服务端同时下发 `developer` / `admin`，但客户端目前
     * 没有对应入口，解析了也是死字段（`features` 是开放对象，未知键忽略即可；
     * 将来真要用再加，不会破坏兼容）。
     */
    val botFeaturesAvailable: Boolean = true,
)
