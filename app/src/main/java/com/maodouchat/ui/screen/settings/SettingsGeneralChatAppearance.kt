package com.maodouchat.ui.screen.settings

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.maodouchat.ui.component.mochi.MaodouListSection
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.ChatAppearancePreferences
import com.maodouchat.util.ChatListLayoutPreferences
import com.maodouchat.util.ChatListSwipePreferences

/**
 * 通用设置页的「聊天外观」组：壁纸 / 气泡色 / 气泡形状 / 字号 / 左滑动作。
 *
 * 从 `SettingsGeneral.kt` 搬出（第 15 轮，纯搬移），避免热点文件继续长大；
 * 气泡色与形状的读取也一并内聚到这里，设置页只在入口渲染一次。
 */
@Composable
internal fun ChatAppearanceSection(
    state: GeneralSettingsUiState,
    viewModel: GeneralSettingsViewModel,
    context: Context,
    customWallpaperUri: String?,
    onPickCustomWallpaper: () -> Unit,
    onClearCustomWallpaper: () -> Unit,
) {
    val appearanceVersion by ChatAppearancePreferences.appearanceVersion.collectAsStateWithLifecycle()
    val bubbleColor = remember(appearanceVersion) { ChatAppearancePreferences.getBubbleColor(context) }
    val bubbleShape = remember(appearanceVersion) { ChatAppearancePreferences.getBubbleShape(context) }
    var leftSwipeAction by remember { mutableStateOf(ChatListSwipePreferences.getLeftSwipeAction(context)) }
    var chatListLayoutMode by remember { mutableStateOf(ChatListLayoutPreferences.getLayoutMode(context)) }

    MaodouListSection(
        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.screenHorizontal),
    ) {
        ChatWallpaperRow(
            current = state.chatWallpaper,
            onChange = viewModel::setChatWallpaper,
            customWallpaperUri = customWallpaperUri,
            onPickCustomWallpaper = onPickCustomWallpaper,
            onClearCustomWallpaper = onClearCustomWallpaper,
        )
        ChatBubbleColorRow(
            current = bubbleColor,
            onChange = { id -> ChatAppearancePreferences.setBubbleColor(context, id) },
        )
        ChatBubbleShapeRow(
            current = bubbleShape,
            onChange = { id -> ChatAppearancePreferences.setBubbleShape(context, id) },
        )
        ChatFontScaleRow(
            current = state.chatFontScale,
            onChange = viewModel::setChatFontScale,
        )
        ChatListSwipeActionRow(
            current = leftSwipeAction,
            onChange = { action ->
                ChatListSwipePreferences.setLeftSwipeAction(context, action)
                leftSwipeAction = action
            },
        )
        ChatListLayoutModeRow(
            current = chatListLayoutMode,
            onChange = { mode ->
                ChatListLayoutPreferences.setLayoutMode(context, mode)
                chatListLayoutMode = mode
            },
        )
    }
}
