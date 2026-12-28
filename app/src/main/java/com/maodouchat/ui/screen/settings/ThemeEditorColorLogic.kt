package com.maodouchat.ui.screen.settings

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import com.maodouchat.R
import com.maodouchat.domain.messaging.ThemeFileColorPolicy
import com.maodouchat.domain.messaging.ThemeSlotKind
import com.maodouchat.domain.messaging.themeSlotKind

/**
 * 槽位 → 主题绘制参数的映射（G160 从 `defaultSlotColor` 抽出）。
 *
 * 原先这段映射和「读全局 ThemePreferences 解析 paint」耦在一个函数里，
 * 导致它无法被单测覆盖。拆开后映射本身是纯函数，用任意 ThemePaint 都能验。
 *
 * 注意 `chat_outBubble` / `chat_outText` 有回退：发送气泡规格缺失时
 * 分别回落到 `colorScheme.primary` 与 `Color.White`，不回退会 NPE。
 */

internal fun slotDefaultColor(paint: com.maodouchat.theme.ThemePaint, slot: String): Color {
    return when (slot) {
        "accent" -> paint.colorScheme.primary
        "chat_background" -> paint.chatPalette.chatBackground
        "chat_inBubble" -> paint.chatPalette.chatBubbleReceived
        "chat_inText" -> paint.chatPalette.textPrimary
        "chat_outBubble" -> paint.sentBubbleSpec?.color ?: paint.colorScheme.primary
        "chat_outText" -> paint.sentBubbleSpec?.content ?: Color.White
        "text_primary" -> paint.chatPalette.textPrimary
        "input_background" -> paint.chatPalette.chatInputBackground
        "unread_badge" -> paint.chatPalette.unreadRed
        "system_message" -> paint.chatPalette.systemMessageBackground
        else -> paint.colorScheme.background
    }
}

/**
 * 屏幕层解析：先吃 [ThemeFileColorPolicy.parseAtTheme] 的 TG 键，再补原生槽位名
 * （`parseAtTheme` 只认 TG_KEY_MAP，导出/手写 native slot 会被丢掉）。
 */

internal fun parseThemeFile(text: String): Map<String, Color> =
    ThemeFileColorPolicy.parseThemeFile(text).mapValues { Color(it.value) }

internal fun parseHexColor(raw: String): Color? =
    ThemeFileColorPolicy.parseHexArgb(raw)?.let { Color(it) }

@StringRes
internal fun themeSlotLabelRes(slot: String): Int = when (themeSlotKind(slot)) {
    ThemeSlotKind.ACCENT -> R.string.theme_slot_accent
    ThemeSlotKind.CHAT_BACKGROUND -> R.string.theme_slot_chat_background
    ThemeSlotKind.CHAT_IN_BUBBLE -> R.string.theme_slot_in_bubble
    ThemeSlotKind.CHAT_IN_TEXT -> R.string.theme_slot_in_text
    ThemeSlotKind.CHAT_OUT_BUBBLE -> R.string.theme_slot_out_bubble
    ThemeSlotKind.CHAT_OUT_TEXT -> R.string.theme_slot_out_text
    ThemeSlotKind.TEXT_PRIMARY -> R.string.theme_slot_text_primary
    ThemeSlotKind.INPUT_BACKGROUND -> R.string.theme_slot_input_background
    ThemeSlotKind.UNREAD_BADGE -> R.string.theme_slot_unread_badge
    ThemeSlotKind.SYSTEM_MESSAGE -> R.string.theme_slot_system_message
    ThemeSlotKind.WINDOW_BACKGROUND -> R.string.theme_slot_window_background
}
