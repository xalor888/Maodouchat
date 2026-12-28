package com.maodouchat.server.repository

import com.maodouchat.server.db.NotificationPreferences
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.NotificationSettingsRequest
import com.maodouchat.server.model.NotificationSettingsResponse
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.statements.UpdateBuilder
import org.jetbrains.exposed.sql.update

class NotificationPreferenceRepository {

    suspend fun getSettings(userId: String): NotificationSettingsResponse = serverTransaction {
        NotificationPreferences.selectAll()
            .where { NotificationPreferences.userId eq userId }
            .firstOrNull()
            ?.toResponse()
            ?: NotificationSettingsResponse()
    }

    /**
     * 批量获取通知设置（FCM 批量投递用），缺省用户回默认设置。
     */
    suspend fun getSettingsBatch(userIds: List<String>): Map<String, NotificationSettingsResponse> {
        val distinctIds = userIds.distinct()
        if (distinctIds.isEmpty()) return emptyMap()
        return serverTransaction {
            val found = NotificationPreferences.selectAll()
                .where { NotificationPreferences.userId inList distinctIds }
                .associate { it[NotificationPreferences.userId] to it.toResponse() }
            distinctIds.associateWith { found[it] ?: NotificationSettingsResponse() }
        }
    }

    suspend fun updateSettings(userId: String, request: NotificationSettingsRequest): NotificationSettingsResponse = serverTransaction {
        val owner = Users.selectAll().where { Users.id eq userId }.forUpdate().firstOrNull()
            ?: return@serverTransaction NotificationSettingsResponse()
        if (owner[Users.deletedAt] != null) return@serverTransaction NotificationSettingsResponse()
        val now = System.currentTimeMillis()
        val existing = NotificationPreferences.selectAll()
            .where { NotificationPreferences.userId eq userId }
            .firstOrNull()
        // hour 字段为遗留冗余（DND 判定只读 minute），此前两者可发散，只改小时
        // 不生效且 GET 回显矛盾的 hour。统一以分钟为唯一事实源：minute 优先，仅 hour 时换算，
        // 写库时 hour 恒由 minute 推导，杜绝发散。
        val startMinute = resolveDndMinute(
            requestedMinute = request.dndStartMinute,
            requestedHour = request.dndStartHour,
            fallbackMinute = existing?.get(NotificationPreferences.dndStartMinute) ?: DEFAULT_DND_START_MINUTE,
        )
        val endMinute = resolveDndMinute(
            requestedMinute = request.dndEndMinute,
            requestedHour = request.dndEndHour,
            fallbackMinute = existing?.get(NotificationPreferences.dndEndMinute) ?: DEFAULT_DND_END_MINUTE,
        )
        val resolved = NotificationSettingsResponse(
            enableNotifications = request.enableNotifications ?: existing?.get(NotificationPreferences.enableNotifications) ?: true,
            soundEnabled = request.soundEnabled ?: existing?.get(NotificationPreferences.soundEnabled) ?: true,
            previewEnabled = request.previewEnabled ?: existing?.get(NotificationPreferences.previewEnabled) ?: true,
            ringtoneEnabled = request.ringtoneEnabled ?: existing?.get(NotificationPreferences.ringtoneEnabled) ?: true,
            dndStartHour = startMinute / 60,
            dndEndHour = endMinute / 60,
            dndEnabled = request.dndEnabled ?: existing?.get(NotificationPreferences.dndEnabled) ?: false,
            dndStartMinute = startMinute,
            dndEndMinute = endMinute,
            updatedAt = now,
        )

        if (existing == null) {
            NotificationPreferences.insert {
                it[NotificationPreferences.userId] = userId
                it.fillNotificationPreferences(resolved)
            }
        } else {
            NotificationPreferences.update({ NotificationPreferences.userId eq userId }) {
                it.fillNotificationPreferences(resolved)
            }
        }

        resolved
    }

    private fun resolveDndMinute(
        requestedMinute: Int?,
        requestedHour: Int?,
        fallbackMinute: Int,
    ): Int = (requestedMinute
        ?: requestedHour?.let { it.coerceIn(0, 23) * 60 }
        ?: fallbackMinute).coerceIn(0, MAX_DND_MINUTE)

    private fun UpdateBuilder<*>.fillNotificationPreferences(settings: NotificationSettingsResponse) {
        this[NotificationPreferences.enableNotifications] = settings.enableNotifications
        this[NotificationPreferences.soundEnabled] = settings.soundEnabled
        this[NotificationPreferences.previewEnabled] = settings.previewEnabled
        this[NotificationPreferences.ringtoneEnabled] = settings.ringtoneEnabled
        this[NotificationPreferences.dndStartHour] = settings.dndStartHour
        this[NotificationPreferences.dndEndHour] = settings.dndEndHour
        this[NotificationPreferences.dndEnabled] = settings.dndEnabled
        this[NotificationPreferences.dndStartMinute] = settings.dndStartMinute
        this[NotificationPreferences.dndEndMinute] = settings.dndEndMinute
        this[NotificationPreferences.updatedAt] = settings.updatedAt
    }

    private fun ResultRow.toResponse(): NotificationSettingsResponse {
        val startMinute = this[NotificationPreferences.dndStartMinute].coerceIn(0, MAX_DND_MINUTE)
        val endMinute = this[NotificationPreferences.dndEndMinute].coerceIn(0, MAX_DND_MINUTE)
        return NotificationSettingsResponse(
            enableNotifications = this[NotificationPreferences.enableNotifications],
            soundEnabled = this[NotificationPreferences.soundEnabled],
            previewEnabled = this[NotificationPreferences.previewEnabled],
            ringtoneEnabled = this[NotificationPreferences.ringtoneEnabled],
            dndStartHour = this[NotificationPreferences.dndStartHour].coerceIn(0, 23),
            dndEndHour = this[NotificationPreferences.dndEndHour].coerceIn(0, 23),
            dndEnabled = this[NotificationPreferences.dndEnabled],
            dndStartMinute = startMinute,
            dndEndMinute = endMinute,
            updatedAt = this[NotificationPreferences.updatedAt]
        )
    }

    private companion object {
        const val DEFAULT_DND_START_MINUTE = 22 * 60
        const val DEFAULT_DND_END_MINUTE = 7 * 60
        const val MAX_DND_MINUTE = 1439
    }
}
