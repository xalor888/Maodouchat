package com.maodouchat.server.repository

// bot webhook 配置簇：设置/按 token 设置回调地址（原 BotLifecycleManagement 扩展按域拆出，零行为改动）。

import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

suspend fun BotRepository.setWebhook(botId: String, ownerUserId: String, url: String?): BotDto? {
    val clean = url?.trim()?.take(500)
    if (!clean.isNullOrBlank() && !isAllowedWebhookUrl(clean)) {
        return null
    }
    val now = System.currentTimeMillis()
    return serverTransaction {
        val owner = Users.selectAll().where { Users.id eq ownerUserId }.forUpdate().firstOrNull()
            ?: return@serverTransaction null
        if (owner[Users.deletedAt] != null || owner[Users.suspendedUntil] > now) return@serverTransaction null
        val updated = BotApps.update({
            (BotApps.id eq botId) and (BotApps.ownerUserId eq ownerUserId)
        }) {
            it[webhookUrl] = clean
            it[updatedAt] = now
        }
        if (updated != 1) return@serverTransaction null
        BotApps.selectAll().where { BotApps.id eq botId }.first().toDto()
    }
}


suspend fun BotRepository.setWebhookByToken(botId: String, url: String?): BotDto? {
    val clean = url?.trim()?.take(500)
    if (!clean.isNullOrBlank() && !isAllowedWebhookUrl(clean)) {
        return null
    }
    val now = System.currentTimeMillis()
    return serverTransaction {
        val bot = BotApps.selectAll()
            .where { (BotApps.id eq botId) and (BotApps.enabled eq true) }
            .forUpdate().firstOrNull()
            ?: return@serverTransaction null
        if (!isOwnerDeliverable(bot[BotApps.ownerUserId], now)) return@serverTransaction null
        val updated = BotApps.update({ BotApps.id eq botId }) {
            it[webhookUrl] = clean
            it[updatedAt] = now
        }
        if (updated != 1) return@serverTransaction null
        BotApps.selectAll().where { BotApps.id eq botId }.first().toDto()
    }
}

/**
 * 设置 bot 的 **Mini App 入口 URL**（`null`/空 → 清除）。
 *
 * 与 webhook 的差别：webhook 是**服务端**去请求的地址，所以走 SSRF 白名单（`isAllowedWebhookUrl`）；
 * Mini App URL 是**客户端 WebView**去打开的，服务端不会去请求它，因此不套用出站白名单。
 * 但仍强制 **https**：明文 `http://` 在 WebView 里会被 Android 的明文流量策略拦掉，
 * 与其让用户点开一个白屏，不如在设置时直接拒。
 */
suspend fun BotRepository.setWebAppUrl(botId: String, ownerUserId: String, url: String?): BotDto? {
    val clean = url?.trim()?.take(500)
    if (!clean.isNullOrBlank() && !isAllowedWebAppUrl(clean)) {
        return null
    }
    val now = System.currentTimeMillis()
    return serverTransaction {
        val owner = Users.selectAll().where { Users.id eq ownerUserId }.forUpdate().firstOrNull()
            ?: return@serverTransaction null
        if (owner[Users.deletedAt] != null || owner[Users.suspendedUntil] > now) return@serverTransaction null
        val updated = BotApps.update({
            (BotApps.id eq botId) and (BotApps.ownerUserId eq ownerUserId)
        }) {
            it[webAppUrl] = clean
            it[updatedAt] = now
        }
        if (updated != 1) return@serverTransaction null
        BotApps.selectAll().where { BotApps.id eq botId }.first().toDto()
    }
}

/** Mini App 入口 URL 的形状校验：https 绝对地址、无 userInfo、无 fragment（fragment 由客户端拼 `#initData=`）。 */
internal fun BotRepository.isAllowedWebAppUrl(url: String): Boolean {
    return try {
        val u = java.net.URI(url)
        val scheme = (u.scheme ?: "").lowercase()
        val host = (u.host ?: "").lowercase()
        scheme == "https" && host.isNotBlank() && u.userInfo == null && u.fragment == null
    } catch (_: Exception) {
        false
    }
}

/** 从 `PUT /api/bots/{botId}/webapp-url` 的 body 里取 `url`；解析不了返回 null（视为清除）。 */
internal fun parseWebAppUrlBody(body: String): String? {
    return runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(body)
            .let { it as kotlinx.serialization.json.JsonObject }["url"]
            ?.let { it as? kotlinx.serialization.json.JsonPrimitive }
            ?.takeIf { it.isString }?.content
    }.getOrNull()?.trim()?.take(500)
}
