package com.maodouchat.domain.messaging

import org.json.JSONObject
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// ---------- oracle ----------

// 86 个 flag key 的独立转录（逐字抄自 ServerFeatureFlagBindings.kt）。
private val BINDING_KEYS_ORACLE219 = listOf(
    "app_lock_enabled", "auto_download_enabled", "blind_watermark_enabled", "block_report_enabled", "calls_enabled", "capture_alert_enabled",
    "chat_animations_enabled", "chat_archive_enabled", "chat_drafts_enabled", "chat_export_enabled", "chat_folders_enabled", "chat_font_scale_enabled",
    "chat_lock_enabled", "chat_mute_enabled", "chat_pin_enabled", "chat_wallpaper_enabled", "contact_card_enabled", "disappearing_messages_enabled",
    "dnd_enabled", "file_share_enabled", "friend_requests_enabled", "gif_send_enabled", "global_search_enabled", "group_invites_enabled",
    "group_play_enabled", "haptics_enabled", "image_send_enabled", "in_app_sounds_enabled", "link_preview_enabled", "live_location_enabled",
    "markdown_enabled", "marked_unread_enabled", "media_upload_enabled", "mentions_enabled", "message_edit_enabled", "message_forwarding_enabled",
    "message_pin_enabled", "message_revoke_enabled", "message_starring_enabled", "nav_transitions_enabled", "nearby_enabled", "notification_preview_enabled",
    "notification_sound_enabled", "nudge_enabled", "polls_enabled", "posts_enabled", "presence_enabled", "push_notifications_enabled",
    "qr_code_enabled", "reactions_enabled", "read_receipts_enabled", "recents_exclusion_enabled", "ringtone_enabled", "safety_code_enabled",
    "scheduled_messages_enabled", "screen_secure_runtime_enabled", "screenshot_detect_enabled", "sealed_sender_enabled", "secret_auto_disappear_enabled", "secret_chat_export_block_enabled",
    "secret_chat_enabled", "secret_copy_block_enabled", "secret_external_link_block_enabled", "secret_forward_block_enabled", "secret_link_preview_block_enabled", "secret_list_preview_block_enabled",
    "secret_media_export_block_enabled", "secret_notif_preview_block_enabled", "secret_reaction_block_enabled", "secret_star_block_enabled", "secret_typing_block_enabled", "secret_read_receipt_block_enabled",
    "secret_presence_block_enabled", "secret_last_seen_block_enabled", "silent_send_enabled", "spoiler_media_enabled", "static_location_enabled", "stickers_enabled",
    "task_reminders_enabled", "typing_indicators_enabled", "unread_priority_enabled", "video_call_enabled", "video_send_enabled", "view_once_enabled",
    "voice_call_enabled", "voice_messages_enabled",
)

// 本地默认 false 的只有这两项，其余全 true。
private val FALSE_DEFAULT_KEYS_ORACLE219 = setOf("chat_export_enabled", "nearby_enabled")

// 蛇形 key → camelCase 服务端 key：首段原样，后续每段首字母大写。手写，不调任何现成转换。
private fun camelCaseOracle219(key: String): String {
    val parts = key.split('_')
    val sb = StringBuilder(parts[0])
    for (i in 1 until parts.size) {
        val p = parts[i]
        if (p.isEmpty()) continue
        sb.append(p[0].uppercaseChar())
        sb.append(p.substring(1))
    }
    return sb.toString()
}

private fun defaultOracle219(key: String): Boolean = key !in FALSE_DEFAULT_KEYS_ORACLE219

// ---------- generators ----------

private const val SEGMENT_LETTERS219 = "abcdefghijklmnopqrstuvwxyz"

private fun randomSegment219(r: Random): String = buildString {
    repeat(r.nextInt(1, 13)) { append(SEGMENT_LETTERS219[r.nextInt(SEGMENT_LETTERS219.length)]) }
}

private fun randomKey219(r: Random): String = when (r.nextInt(10)) {
    0 -> BINDING_KEYS_ORACLE219[r.nextInt(BINDING_KEYS_ORACLE219.size)]
    1 -> {
        // 真实 key 变异：丢一段、换一段、改一字母、大小写、加减后缀。
        val key = BINDING_KEYS_ORACLE219[r.nextInt(BINDING_KEYS_ORACLE219.size)]
        when (r.nextInt(6)) {
            0 -> key.split('_').dropLast(1).joinToString("_")
            1 -> key.split('_').drop(1).joinToString("_")
            2 -> {
                val i = r.nextInt(key.length)
                key.substring(0, i) + SEGMENT_LETTERS219[r.nextInt(26)] + key.substring(i + 1)
            }
            3 -> key.uppercase()
            4 -> key + "_x"
            else -> "x_" + key
        }
    }
    2 -> "ai_master_enabled"
    else -> {
        val segments = r.nextInt(1, 5)
        buildString {
            repeat(segments) { i ->
                if (i > 0) append('_')
                append(randomSegment219(r))
            }
            if (r.nextBoolean()) append("_enabled")
        }
    }
}

private val BOUNDARY_KEYS219 = listOf(
    "", "_", "__", "enabled", "_enabled", "enabled_", "ai_master_enabled",
    "chat_export_enabled", "nearby_enabled", "CHAT_EXPORT_ENABLED",
    "Chat_Export_Enabled", "chat__export_enabled", "chat_export_enabled_",
    "_chat_export_enabled", "chat_export_enable", "chat_export_enabledx",
    "xchat_export_enabled", "chat_export", "secret_external_link_block_enabled",
    "app_lock_enabled", "voice_messages_enabled", "dnd_enabled",
)

// ---------- tests ----------

class ServerFeatureFlagBindingsFuzzTest {

    @Test
    fun randomCases() {
        val prodByKey = serverFeatureFlagBindings.associate { it.first.key to it }
        val r = Random(219201)
        repeat(300) {
            val key = randomKey219(r)
            assertEquals(key in BINDING_KEYS_ORACLE219, key in prodByKey)
            if (key in BINDING_KEYS_ORACLE219) {
                val (flag, serverKey) = prodByKey.getValue(key)
                assertEquals(camelCaseOracle219(key), serverKey)
                assertEquals(defaultOracle219(key), flag.default)
            }
        }
    }

    @Test
    fun boundaryCases() {
        val prodByKey = serverFeatureFlagBindings.associate { it.first.key to it }
        val r = Random(219202)
        repeat(200) {
            val key = BOUNDARY_KEYS219[r.nextInt(BOUNDARY_KEYS219.size)]
            assertEquals(key in BINDING_KEYS_ORACLE219, key in prodByKey)
            if (key in BINDING_KEYS_ORACLE219) {
                val (flag, serverKey) = prodByKey.getValue(key)
                assertEquals(camelCaseOracle219(key), serverKey)
                assertEquals(defaultOracle219(key), flag.default)
            }
        }
        // 空段与大小写都不命中：camelCase 只认全小写蛇形。
        assertFalse("chat__export_enabled" in prodByKey)
        assertFalse("CHAT_EXPORT_ENABLED" in prodByKey)
        assertFalse("ai_master_enabled" in prodByKey)
        assertFalse("" in prodByKey)
    }

    @Test
    fun pinnedCases() {
        assertEquals(86, serverFeatureFlagBindings.size)
        assertEquals(86, serverFeatureFlagBindings.map { it.first }.toSet().size)
        assertEquals(86, serverFeatureFlagBindings.map { it.second }.toSet().size)
        // 每个服务端 key 都是 flag key 的 camelCase，且两边默认值分布钉住。
        for ((flag, serverKey) in serverFeatureFlagBindings) {
            assertEquals(camelCaseOracle219(flag.key), serverKey)
            assertEquals(defaultOracle219(flag.key), flag.default)
            assertTrue(flag.key.endsWith("_enabled"))
            assertTrue(serverKey.endsWith("Enabled"))
        }
        assertEquals(
            setOf("chat_export_enabled", "nearby_enabled"),
            serverFeatureFlagBindings.map { it.first }.filter { !it.default }.map { it.key }.toSet(),
        )
        // 唯一两边默认值不一致的项：本地默认 true，服务端缺省 false。
        val flag = serverFeatureFlagBindings.toMap()
            .entries.single { it.value == "secretExternalLinkBlockEnabled" }.key
        assertEquals("secret_external_link_block_enabled", flag.key)
        assertTrue(flag.default)
        // 绑定表与解析器输出的 key 集同步。
        assertEquals(
            parseServerFeatureFlags(JSONObject()).keys,
            serverFeatureFlagBindings.map { it.second }.toSet(),
        )
        assertFalse(parseServerFeatureFlags(JSONObject()).getValue("secretExternalLinkBlockEnabled"))
        // AI 总闸不在绑定表里。
        assertTrue(serverFeatureFlagBindings.none { it.first.key == "ai_master_enabled" })
    }
}
