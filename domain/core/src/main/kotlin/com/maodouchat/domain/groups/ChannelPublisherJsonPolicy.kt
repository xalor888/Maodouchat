package com.maodouchat.domain.groups

import org.json.JSONObject

object ChannelPublisherJsonPolicy {

    private const val KEY_SIGN_MESSAGES = "signMessages"
    private const val KEY_INCLUDE_CUSTOM_TITLE = "includeCustomTitle"
    private const val KEY_VERSION = "version"
    private const val KEY_UPDATED_AT = "updatedAt"
    private const val KEY_DIRTY = "dirty"

    fun encodeSettings(settings: ChannelPublisherSettings): String =
        JSONObject()
            .put(KEY_SIGN_MESSAGES, settings.signMessages)
            .put(KEY_INCLUDE_CUSTOM_TITLE, settings.includeCustomTitle)
            .toString()

    fun decodeSettings(raw: String?): ChannelPublisherSettings {
        if (raw.isNullOrBlank()) return ChannelPublisherSettings()
        return runCatching {
            val root = JSONObject(raw)
            ChannelPublisherSettings(
                signMessages = root.optBoolean(KEY_SIGN_MESSAGES, false),
                includeCustomTitle = root.optBoolean(KEY_INCLUDE_CUSTOM_TITLE, true),
            )
        }.getOrDefault(ChannelPublisherSettings())
    }

    fun encodeSyncEntry(entry: ChannelPublisherSyncEntry): String =
        JSONObject()
            .put(KEY_SIGN_MESSAGES, entry.settings.signMessages)
            .put(KEY_INCLUDE_CUSTOM_TITLE, entry.settings.includeCustomTitle)
            .put(KEY_VERSION, entry.syncedVersion.coerceAtLeast(0L))
            .put(KEY_UPDATED_AT, entry.updatedAt.coerceAtLeast(0L))
            .put(KEY_DIRTY, entry.dirty)
            .toString()

    fun decodeSyncEntry(raw: String?): ChannelPublisherSyncEntry {
        if (raw.isNullOrBlank()) return ChannelPublisherSyncEntry()
        return runCatching {
            val root = JSONObject(raw)
            val settings = ChannelPublisherSettings(
                signMessages = root.optBoolean(KEY_SIGN_MESSAGES, false),
                includeCustomTitle = root.optBoolean(KEY_INCLUDE_CUSTOM_TITLE, true),
            )
            val hasSyncMetadata = root.has(KEY_VERSION) || root.has(KEY_UPDATED_AT) || root.has(KEY_DIRTY)
            if (!hasSyncMetadata) {
                ChannelPublisherSyncEntry(
                    settings = settings,
                    syncedVersion = 0L,
                    updatedAt = 0L,
                    dirty = !settings.isDefault,
                )
            } else {
                ChannelPublisherSyncEntry(
                    settings = settings,
                    syncedVersion = root.optLong(KEY_VERSION, 0L).coerceAtLeast(0L),
                    updatedAt = root.optLong(KEY_UPDATED_AT, 0L).coerceAtLeast(0L),
                    dirty = root.optBoolean(KEY_DIRTY, false),
                )
            }
        }.getOrDefault(ChannelPublisherSyncEntry())
    }
}
