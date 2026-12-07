package com.maodouchat.server.repository

// bot 命令管理簇：myCommands/描述/名称读写与规范化（原 BotCommands 扩展按域拆出，零行为改动）。

import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.Users
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import kotlinx.coroutines.Dispatchers
import org.jetbrains.exposed.sql.transactions.experimental.newSuspendedTransaction
import org.jetbrains.exposed.sql.update

suspend fun BotRepository.getMyCommands(botId: String): List<BotCommandDef> {
    return serverTransaction {
        val now = System.currentTimeMillis()
        val bot = BotApps.selectAll()
            .where { (BotApps.id eq botId) and (BotApps.enabled eq true) }
            .firstOrNull() ?: return@serverTransaction emptyList()
        if (!isOwnerDeliverable(bot[BotApps.ownerUserId], now)) return@serverTransaction emptyList()
        parseCommands(bot[BotApps.commandsJson])
    }
}


suspend fun BotRepository.setMyCommands(botId: String, commands: List<BotCommandDef>): List<BotCommandDef>? {
    val normalized = normalizeCommands(commands) ?: return null
    val json = encodeCommands(normalized)
    val now = System.currentTimeMillis()
    return serverTransaction {
        val bot = BotApps.selectAll()
            .where { (BotApps.id eq botId) and (BotApps.enabled eq true) }
            .forUpdate().firstOrNull()
            ?: return@serverTransaction null
        if (!isOwnerDeliverable(bot[BotApps.ownerUserId], now)) return@serverTransaction null
        val updated = BotApps.update({ BotApps.id eq botId }) {
            it[commandsJson] = json
            it[updatedAt] = now
        }
        if (updated == 1) normalized else null
    }
}


suspend fun BotRepository.setMyDescription(botId: String, description: String?): BotDto? {
    val clean = description?.trim()?.take(500)
    val now = System.currentTimeMillis()
    return serverTransaction {
        val bot = BotApps.selectAll()
            .where { (BotApps.id eq botId) and (BotApps.enabled eq true) }
            .forUpdate().firstOrNull()
            ?: return@serverTransaction null
        if (!isOwnerDeliverable(bot[BotApps.ownerUserId], now)) return@serverTransaction null
        val updated = BotApps.update({ BotApps.id eq botId }) {
            it[BotApps.description] = clean
            it[updatedAt] = now
        }
        if (updated != 1) return@serverTransaction null
        BotApps.selectAll().where { BotApps.id eq botId }.first().toDto()
    }
}


suspend fun BotRepository.setMyName(botId: String, name: String): BotDto? {
    val clean = name.trim().take(120)
    if (clean.isBlank()) return null
    val now = System.currentTimeMillis()
    return serverTransaction {
        val bot = BotApps.selectAll()
            .where { (BotApps.id eq botId) and (BotApps.enabled eq true) }
            .forUpdate().firstOrNull()
            ?: return@serverTransaction null
        if (!isOwnerDeliverable(bot[BotApps.ownerUserId], now)) return@serverTransaction null
        val updated = BotApps.update({ BotApps.id eq botId }) {
            it[BotApps.name] = clean
            it[updatedAt] = now
        }
        if (updated != 1) return@serverTransaction null
        Users.update({ Users.id eq botId }) {
            it[Users.name] = clean
        }
        BotApps.selectAll().where { BotApps.id eq botId }.first().toDto()
    }
}


suspend fun BotRepository.clearMyCommands(botId: String): Boolean {
    val now = System.currentTimeMillis()
    return serverTransaction {
        val bot = BotApps.selectAll()
            .where { (BotApps.id eq botId) and (BotApps.enabled eq true) }
            .forUpdate().firstOrNull()
            ?: return@serverTransaction false
        if (!isOwnerDeliverable(bot[BotApps.ownerUserId], now)) return@serverTransaction false
        BotApps.update({ BotApps.id eq botId }) {
            it[commandsJson] = null
            it[updatedAt] = now
        } == 1
    }
}


internal fun BotRepository.normalizeCommands(commands: List<BotCommandDef>): List<BotCommandDef>? {
    if (commands.size > 100) return null
    val out = ArrayList<BotCommandDef>(commands.size)
    val seen = HashSet<String>()
    for (c in commands) {
        val command = c.command.trim().lowercase().removePrefix("/")
        val description = c.description.trim().take(256)
        if (!botCommandPattern.matches(command)) return null
        if (description.isBlank()) return null
        if (!seen.add(command)) return null
        out.add(BotCommandDef(command = command, description = description))
    }
    return out
}
