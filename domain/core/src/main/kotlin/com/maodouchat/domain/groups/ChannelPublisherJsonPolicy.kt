package com.maodouchat.domain.groups

import org.json.JSONObject

object ChannelPublisherJsonPolicy {

    private const val KEY_SIGN_MESSAGES = "signMessages"
    private const val KEY_INCLUDE_CUSTOM_TITLE = "includeCustomTitle"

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
}
