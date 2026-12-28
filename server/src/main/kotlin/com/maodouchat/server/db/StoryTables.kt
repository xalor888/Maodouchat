package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Table

object Stories : Table("stories") {
    val id = varchar("id", 64)
    val authorId = varchar("author_id", 50)
    val text = text("text")
    val caption = varchar("caption", 120).default("")
    val backgroundPresetId = varchar("background_preset_id", 32).default("ocean")
    val privacy = varchar("privacy", 20).default("CONTACTS")
    val mediaType = varchar("media_type", 16).nullable().default(null)
    val mediaUrl = varchar("media_url", 512).nullable().default(null)
    val mediaFilename = varchar("media_filename", 160).nullable().default(null)
    val mediaWidth = integer("media_width").nullable().default(null)
    val mediaHeight = integer("media_height").nullable().default(null)
    val mediaDurationMs = long("media_duration_ms").nullable().default(null)
    val createdAt = long("created_at")
    val expiresAt = long("expires_at")
    override val primaryKey = PrimaryKey(id, name = "pk_stories")

    init {
        index("idx_stories_expires_created", false, expiresAt, createdAt, id)
        index("idx_stories_author_expires", false, authorId, expiresAt, createdAt)
        uniqueIndex("uidx_stories_media_filename", mediaFilename)
    }
}

object StoryViews : Table("story_views") {
    val storyId = varchar("story_id", 64)
    val viewerId = varchar("viewer_id", 50)
    val viewedAt = long("viewed_at")
    override val primaryKey = PrimaryKey(storyId, viewerId, name = "pk_story_views")

    init {
        index("idx_story_views_viewer_viewed", false, viewerId, viewedAt)
    }
}

object StoryReactions : Table("story_reactions") {
    val storyId = varchar("story_id", 64)
    val viewerId = varchar("viewer_id", 50)
    val emoji = varchar("emoji", 16)
    val reactedAt = long("reacted_at")
    override val primaryKey = PrimaryKey(storyId, viewerId, name = "pk_story_reactions")

    init {
        index("idx_story_reactions_story_reacted", false, storyId, reactedAt, viewerId)
        index("idx_story_reactions_viewer_reacted", false, viewerId, reactedAt)
    }
}

object StoryCloseFriends : Table("story_close_friends") {
    val ownerId = varchar("owner_id", 50)
    val friendId = varchar("friend_id", 50)
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(ownerId, friendId, name = "pk_story_close_friends")

    init {
        index("idx_story_close_friends_owner", false, ownerId)
    }
}
