package com.maodouchat.server.db

import org.jetbrains.exposed.sql.Table

object Stories : Table("stories") {
    val id = varchar("id", 64)
    val authorId = varchar("author_id", 50)
    val text = text("text")
    val caption = varchar("caption", 120).default("")
    val backgroundPresetId = varchar("background_preset_id", 32).default("ocean")
    val privacy = varchar("privacy", 20).default("CONTACTS")
    val createdAt = long("created_at")
    val expiresAt = long("expires_at")
    override val primaryKey = PrimaryKey(id, name = "pk_stories")

    init {
        index("idx_stories_expires_created", false, expiresAt, createdAt, id)
        index("idx_stories_author_expires", false, authorId, expiresAt, createdAt)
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

object StoryCloseFriends : Table("story_close_friends") {
    val ownerId = varchar("owner_id", 50)
    val friendId = varchar("friend_id", 50)
    val updatedAt = long("updated_at")
    override val primaryKey = PrimaryKey(ownerId, friendId, name = "pk_story_close_friends")

    init {
        index("idx_story_close_friends_owner", false, ownerId)
    }
}
