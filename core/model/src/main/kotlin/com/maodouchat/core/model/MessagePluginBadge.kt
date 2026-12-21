package com.maodouchat.core.model

/**
 * 声明式插件匹配命中的消息徽标快照（纯数据，无 Android/Compose 依赖）。
 */
data class MessagePluginBadge(
    val id: String,
    val text: String,
    val color: Int? = null,
)
