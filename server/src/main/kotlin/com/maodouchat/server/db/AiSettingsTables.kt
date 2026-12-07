package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Table

/**
 * 账号级 AI 设置（跨设备云同步）。
 *
 * 只存非敏感项：模型名、采样参数、系统提示词。API key、baseUrl、额外请求头
 * 与会话正文永不写这里——它们属于设备本地密钥材料或 E2EE 边界。
 */
object AiUserSettings : Table("ai_user_settings") {
    val userId = varchar("user_id", 50) references Users.id
    val model = varchar("model", 200).default("")
    val temperature = double("temperature").nullable()
    val topP = double("top_p").nullable()
    val maxTokens = integer("max_tokens").default(4_096)
    val systemPrompt = text("system_prompt").default("")
    val updatedAt = long("updated_at").default(0)
    override val primaryKey = PrimaryKey(userId)
}
