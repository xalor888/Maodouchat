package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageMetaJson
import com.maodouchat.core.model.MessageType
import kotlinx.serialization.json.Json

// Message 内容派生：把 meta 编回正文、从正文解析位置载荷。
// 由 :core:model 的 Message 成员函数迁入；parsedContent / parsedMeta 留守 core。
fun Message.withEncodedMeta(updatedMeta: MessageMeta): Message {
    val encoded = MessageMetaJson.encodeMessageMeta(updatedMeta)
    return copy(
        content = parsedContent() + Message.META_TAG_PREFIX + encoded + "</meta>",
        meta = updatedMeta
    )
}

fun Message.parsedLocation(): LocationPayload? {
    if (type != MessageType.LOCATION) return null
    val content = parsedContent()
    val json = runCatching {
        LOCATION_JSON.decodeFromString(LocationPayload.serializer(), content)
    }.getOrNull()
    return (json ?: parseBotTextLocation(content))?.takeIf {
        it.latitude.isFinite() && it.longitude.isFinite() &&
            it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0
    }
}

private val LOCATION_JSON = Json { ignoreUnknownKeys = true }

/**
 * Bot API 的 sendLocation 把位置写成人类可读文本：
 *
 * ```
 * 📍 标题 31.230400,121.473700
 * [location:31.2304,121.4737]
 * ```
 *
 * 客户端其余位置消息是 JSON 载荷，这里为 bot 文本补一个解析分支，
 * 避免整条气泡退化成 `[Invalid location message]`。
 */
private fun parseBotTextLocation(content: String): LocationPayload? {
    val marker = BOT_LOCATION_MARKER.find(content) ?: return null
    val latitude = marker.groupValues[1].toDoubleOrNull() ?: return null
    val longitude = marker.groupValues[2].toDoubleOrNull() ?: return null
    val label = content.substring(0, marker.range.first)
        .lineSequence()
        .firstOrNull()
        .orEmpty()
        .removePrefix(LOCATION_PIN)
        .replace(TRAILING_COORDINATES, "")
        .trim()
    return LocationPayload(latitude = latitude, longitude = longitude, label = label)
}

private const val LOCATION_PIN = "\uD83D\uDCCD"
private val BOT_LOCATION_MARKER =
    Regex("""\[location:\s*(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*]""")
private val TRAILING_COORDINATES =
    Regex("""\s*-?\d+(?:\.\d+)?\s*,\s*-?\d+(?:\.\d+)?\s*$""")
