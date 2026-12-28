package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Table

/** Per-user, per-channel publisher signature settings with monotonic versioning. */
object ChannelPublisherSettingsTable : Table("channel_publisher_settings") {
    val channelId = varchar("channel_id", 50)
    val userId = varchar("user_id", 50)
    val signMessages = bool("sign_messages").default(false)
    val includeCustomTitle = bool("include_custom_title").default(true)
    val version = long("version").default(0L)
    val updatedAt = long("updated_at").default(0L)
    override val primaryKey = PrimaryKey(channelId, userId, name = "pk_channel_publisher_settings")

    init {
        index("idx_channel_publisher_settings_user_updated", false, userId, updatedAt)
    }
}
