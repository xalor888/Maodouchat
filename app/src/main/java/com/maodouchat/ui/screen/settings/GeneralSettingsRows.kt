package com.maodouchat.ui.screen.settings

import android.app.Activity
import android.content.ContextWrapper
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatListLayoutMode
import com.maodouchat.domain.messaging.ChatFontScale
import com.maodouchat.domain.messaging.ChatWallpaperPreset
import com.maodouchat.ui.component.mochi.MaodouListSwitchRow
import com.maodouchat.ui.component.mochi.MaodouSegmentedControl
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.AppLocaleManager

internal fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
internal fun LanguageRow(currentLanguage: String, onLanguageChange: (String) -> Unit) {
    val options = listOf(
        AppLocaleManager.MODE_SYSTEM to stringResource(R.string.general_language_system),
        AppLocaleManager.MODE_CHINESE to stringResource(R.string.general_language_chinese),
        AppLocaleManager.MODE_ENGLISH to stringResource(R.string.general_language_english),
    )
    val selectedIdx = options.indexOfFirst { it.first == currentLanguage }.coerceAtLeast(0)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
    ) {
        Text(
            stringResource(R.string.general_language_title),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        MaodouSegmentedControl(
            selectedIndex = selectedIdx,
            onSelect = { idx -> onLanguageChange(options[idx].first) },
            items = options.map { it.second },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun LinkPreviewSwitchRow(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit
) {
    MaodouListSwitchRow(
        title = stringResource(R.string.general_link_preview_title),
        subtitle = stringResource(R.string.general_link_preview_subtitle),
        checked = enabled,
        onCheckedChange = onEnabledChange,
    )
}

@Composable
internal fun TextWatermarkSwitchRow(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit
) {
    MaodouListSwitchRow(
        title = stringResource(R.string.general_text_watermark_title),
        subtitle = stringResource(R.string.general_text_watermark_subtitle),
        checked = enabled,
        onCheckedChange = onEnabledChange,
    )
}

@Composable
internal fun UnreadPrioritySwitchRow(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit
) {
    MaodouListSwitchRow(
        title = stringResource(R.string.general_unread_priority_title),
        subtitle = stringResource(R.string.general_unread_priority_subtitle),
        checked = enabled,
        onCheckedChange = onEnabledChange,
    )
}

@Composable
internal fun EnterToSendSwitchRow(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit
) {
    MaodouListSwitchRow(
        title = stringResource(R.string.general_enter_to_send_title),
        subtitle = stringResource(R.string.general_enter_to_send_subtitle),
        checked = enabled,
        onCheckedChange = onEnabledChange,
    )
}

@Composable
internal fun MediaAutoDownloadRow(
    currentMode: String,
    onModeChange: (String) -> Unit
) {
    val options = listOf(
        com.maodouchat.util.MediaAutoDownloadPreferences.MODE_WIFI_ONLY to stringResource(R.string.general_media_auto_download_wifi),
        com.maodouchat.util.MediaAutoDownloadPreferences.MODE_ALWAYS to stringResource(R.string.general_media_auto_download_always),
        com.maodouchat.util.MediaAutoDownloadPreferences.MODE_OFF to stringResource(R.string.general_media_auto_download_off),
    )
    val selectedIdx = options.indexOfFirst { it.first == currentMode }.coerceAtLeast(0)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
    ) {
        Text(
            stringResource(R.string.general_media_auto_download_title),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
        Text(
            stringResource(R.string.general_media_auto_download_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = LocalChatPalette.current.textSecondary,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        MaodouSegmentedControl(
            selectedIndex = selectedIdx,
            onSelect = { idx -> onModeChange(options[idx].first) },
            items = options.map { it.second },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun ChatWallpaperRow(
    current: String,
    onChange: (String) -> Unit,
    customWallpaperUri: String? = null,
    onPickCustomWallpaper: () -> Unit = {},
    onClearCustomWallpaper: () -> Unit = {}
) {
    val options = listOf(
        ChatWallpaperPreset.DEFAULT.id to stringResource(R.string.general_chat_wallpaper_default),
        ChatWallpaperPreset.MINT.id to stringResource(R.string.general_chat_wallpaper_mint),
        ChatWallpaperPreset.LAVENDER.id to stringResource(R.string.general_chat_wallpaper_lavender),
        ChatWallpaperPreset.SAND.id to stringResource(R.string.general_chat_wallpaper_sand),
        ChatWallpaperPreset.NIGHT.id to stringResource(R.string.general_chat_wallpaper_night),
        ChatWallpaperPreset.ROSE.id to stringResource(R.string.general_chat_wallpaper_rose),
        ChatWallpaperPreset.SKY.id to stringResource(R.string.general_chat_wallpaper_sky),
        ChatWallpaperPreset.SLATE.id to stringResource(R.string.general_chat_wallpaper_slate),
        ChatWallpaperPreset.PEACH.id to stringResource(R.string.general_chat_wallpaper_peach),
        ChatWallpaperPreset.OLIVE.id to stringResource(R.string.general_chat_wallpaper_olive),
        ChatWallpaperPreset.CORAL.id to stringResource(R.string.general_chat_wallpaper_coral),
        ChatWallpaperPreset.PLUM.id to stringResource(R.string.general_chat_wallpaper_plum),
        ChatWallpaperPreset.INDIGO.id to stringResource(R.string.general_chat_wallpaper_indigo),
        ChatWallpaperPreset.AMBER.id to stringResource(R.string.general_chat_wallpaper_amber),
        ChatWallpaperPreset.TEAL.id to stringResource(R.string.general_chat_wallpaper_teal),
        ChatWallpaperPreset.GRAPHITE.id to stringResource(R.string.general_chat_wallpaper_graphite),
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
    ) {
        Text(
            stringResource(R.string.general_chat_wallpaper_title),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
        Text(
            stringResource(R.string.general_chat_wallpaper_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = LocalChatPalette.current.textSecondary,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        Row(
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            options.forEach { (id, label) ->
                ThemeChoiceChip(label, selected = current == id, onClick = { onChange(id) })
            }
        }
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            ThemeChoiceChip(
                stringResource(if (customWallpaperUri != null) R.string.general_custom_wallpaper_active else R.string.general_custom_wallpaper),
                selected = customWallpaperUri != null,
                onClick = onPickCustomWallpaper,
            )
            if (customWallpaperUri != null) {
                TextButton(onClick = onClearCustomWallpaper) {
                    Text(stringResource(R.string.general_custom_wallpaper_clear), color = LocalChatPalette.current.unreadRed)
                }
            }
        }
        Text(
            stringResource(R.string.general_custom_wallpaper_hint),
            style = MaterialTheme.typography.labelSmall,
            color = LocalChatPalette.current.textHint,
        )
    }
}

@Composable
internal fun ChatFontScaleRow(
    current: String,
    onChange: (String) -> Unit
) {
    val options = listOf(
        ChatFontScale.SMALL.id to stringResource(R.string.general_chat_font_small),
        ChatFontScale.NORMAL.id to stringResource(R.string.general_chat_font_normal),
        ChatFontScale.LARGE.id to stringResource(R.string.general_chat_font_large),
        ChatFontScale.XLARGE.id to stringResource(R.string.general_chat_font_xlarge),
        ChatFontScale.XXLARGE.id to stringResource(R.string.general_chat_font_xxlarge),
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
    ) {
        Text(
            stringResource(R.string.general_chat_font_title),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
        Text(
            stringResource(R.string.general_chat_font_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = LocalChatPalette.current.textSecondary,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            options.forEach { (id, label) ->
                ThemeChoiceChip(label, selected = current == id, onClick = { onChange(id) })
            }
        }
    }
}

/**
 * 会话左滑动作（TG `ui/Components/SwipeGestureSettingsView.java:28`–`:33` 的 6 选 1）。
 *
 * 第一项是 MD 自己的「默认三项」（静音 / 归档 / 删除），保留它是为了避免升级后
 * 既有的三动作滑动直接消失；其余 6 项与 TG 一一对应。
 */
@Composable
internal fun ChatListSwipeActionRow(
    current: com.maodouchat.util.ChatListLeftSwipeAction,
    onChange: (com.maodouchat.util.ChatListLeftSwipeAction) -> Unit
) {
    val options = listOf(
        com.maodouchat.util.ChatListLeftSwipeAction.DEFAULT to stringResource(R.string.general_swipe_action_default),
        com.maodouchat.util.ChatListLeftSwipeAction.PIN to stringResource(R.string.swipe_pin),
        com.maodouchat.util.ChatListLeftSwipeAction.READ to stringResource(R.string.chat_mark_read),
        com.maodouchat.util.ChatListLeftSwipeAction.ARCHIVE to stringResource(R.string.swipe_archive),
        com.maodouchat.util.ChatListLeftSwipeAction.MUTE to stringResource(R.string.swipe_mute),
        com.maodouchat.util.ChatListLeftSwipeAction.DELETE to stringResource(R.string.swipe_delete),
        com.maodouchat.util.ChatListLeftSwipeAction.FOLDER to stringResource(R.string.swipe_folders),
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
    ) {
        Text(
            stringResource(R.string.general_swipe_action_title),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
        Text(
            stringResource(R.string.general_swipe_action_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = LocalChatPalette.current.textSecondary,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            options.forEach { (action, label) ->
                ThemeChoiceChip(label, selected = current == action, onClick = { onChange(action) })
            }
        }
    }
}

@Composable
internal fun ChatListLayoutModeRow(
    current: ChatListLayoutMode,
    onChange: (ChatListLayoutMode) -> Unit,
) {
    val options = listOf(
        ChatListLayoutMode.TWO_LINE to stringResource(R.string.general_chat_list_layout_two_line),
        ChatListLayoutMode.THREE_LINE to stringResource(R.string.general_chat_list_layout_three_line),
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
    ) {
        Text(
            stringResource(R.string.general_chat_list_layout_title),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
        Text(
            stringResource(R.string.general_chat_list_layout_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = LocalChatPalette.current.textSecondary,
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            options.forEach { (mode, label) ->
                ThemeChoiceChip(label, selected = current == mode, onClick = { onChange(mode) })
            }
        }
    }
}
