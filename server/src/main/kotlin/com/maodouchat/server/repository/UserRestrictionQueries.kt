package com.maodouchat.server.repository

import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

internal fun UserRepository.isModeratorInTx(userId: String): Boolean =
    Users.selectAll().where { Users.id eq userId }
        .firstOrNull()
        ?.takeIf { it[Users.deletedAt] == null }
        ?.get(Users.isModerator) == true

suspend fun UserRepository.isModerator(userId: String): Boolean =
    serverTransaction { isModeratorInTx(userId) }

suspend fun UserRepository.getMessageRestrictionUntil(userId: String): Long = getRestrictionUntil(userId, Restriction.MESSAGE)

suspend fun UserRepository.getPostRestrictionUntil(userId: String): Long = getRestrictionUntil(userId, Restriction.POST)

suspend fun UserRepository.getSuspendedUntil(userId: String): Long = getRestrictionUntil(userId, Restriction.SUSPEND)

private fun moderationRestrictionDurationMs(normalizedAction: String): Long? = when (normalizedAction) {
    "RESTRICT_MESSAGES_24H" -> 24L * 60L * 60L * 1000L
    "RESTRICT_POSTS_7D" -> 7L * 24L * 60L * 60L * 1000L
    "SUSPEND_24H" -> 24L * 60L * 60L * 1000L
    else -> null
}

internal fun UserRepository.applyModerationRestrictionInTx(userId: String, action: String): Long? {
    val normalizedAction = action.trim().uppercase()
    val duration = moderationRestrictionDurationMs(normalizedAction) ?: return null
    val until = System.currentTimeMillis() + duration
    val row = Users.selectAll().where { Users.id eq userId }.firstOrNull()
        ?.takeIf { it[Users.deletedAt] == null } ?: return null
    Users.update({ Users.id eq userId }) {
        when (normalizedAction) {
            "RESTRICT_MESSAGES_24H" -> it[Users.messageRestrictedUntil] = maxOf(row[Users.messageRestrictedUntil], until)
            "RESTRICT_POSTS_7D" -> it[Users.postRestrictedUntil] = maxOf(row[Users.postRestrictedUntil], until)
            "SUSPEND_24H" -> it[Users.suspendedUntil] = maxOf(row[Users.suspendedUntil], until)
        }
    }
    return until
}

suspend fun UserRepository.applyModerationRestriction(userId: String, action: String): Long? {
    val normalizedAction = action.trim().uppercase()
    if (moderationRestrictionDurationMs(normalizedAction) == null) return null
    return serverTransaction { applyModerationRestrictionInTx(userId, normalizedAction) }
}

internal suspend fun UserRepository.getRestrictionUntil(userId: String, restriction: Restriction): Long {
    return serverTransaction {
        val row = Users.selectAll().where { Users.id eq userId }.firstOrNull()
            ?.takeIf { it[Users.deletedAt] == null } ?: return@serverTransaction 0L
        when (restriction) {
            Restriction.MESSAGE -> row[Users.messageRestrictedUntil]
            Restriction.POST -> row[Users.postRestrictedUntil]
            Restriction.SUSPEND -> row[Users.suspendedUntil]
        }.takeIf { it > System.currentTimeMillis() } ?: 0L
    }
}
