package com.maodouchat.ui.screen.chatlist

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.LocalLiquidGlassBlur
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.glassSurface

/**
 * 多选批量条几何：与底部胶囊导航条（`LiquidBottomTabs`）共用同一组外边距与高度，
 * 避免进入多选时底部 chrome 突然变宽/变矮 4dp（W38 P2-2）。
 *
 * - [SideMargin] 20dp = `LiquidBottomTabs` 的 `start/end = 20.dp`
 * - [TopMargin] 8dp = `LiquidBottomTabs` 的 `top = 8.dp`
 * - [BottomMargin] 10dp = `LiquidBottomTabs` 的 `bottom = 10.dp`
 * - [Height] 64dp = `LiquidBottomTabs` 的 `height(64.dp)` = `MaodouDesign.Size.bottomBarHeight`
 */
internal object ChatListBatchBarMetrics {
    val SideMargin: Dp = MaodouDesign.Spacing.sectionGap
    val TopMargin: Dp = MaodouDesign.Spacing.sm
    val BottomMargin: Dp = MaodouDesign.Spacing.compact
    val Height: Dp = MaodouDesign.Size.bottomBarHeight
}

/**
 * Floating M3 Liquid Glass batch action dock during chat multi-selection.
 */
@Composable
internal fun ChatListMultiSelectBar(
    visible: Boolean,
    hasSelection: Boolean,
    onBatchPin: () -> Unit,
    onBatchMarkRead: () -> Unit,
    onBatchMute: () -> Unit,
    onBatchArchive: () -> Unit,
    onBatchDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val glassEnabled = LocalLiquidGlassEnabled.current
    val glassBlur = LocalLiquidGlassBlur.current
    val backdrop = if (glassEnabled) LocalLiquidGlassBackdrop.current else null
        val shape = RoundedCornerShape(MaodouDesign.Size.menuContainer)
    val surfaceBg = MaterialTheme.colorScheme.surfaceContainerHigh

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
        exit = fadeOut() + slideOutVertically(targetOffsetY = { it / 2 }),
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                start = ChatListBatchBarMetrics.SideMargin,
                top = ChatListBatchBarMetrics.TopMargin,
                end = ChatListBatchBarMetrics.SideMargin,
                bottom = ChatListBatchBarMetrics.BottomMargin
            )
    ) {
        val border = BorderStroke(MaodouDesign.Stroke.thin, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        if (backdrop != null) {
            val tint = surfaceBg.copy(alpha = 0.78f)
            // 玻璃分支不再套 Surface：Surface 的 elevation 阴影会被外层 clip 裁进 78% 透明
            // 玻璃底内，叠出两条横向亮带（W38 P2-1）。与 SearchBar / CapsuleTabBar 一样
            // 直接用 glassSurface + border。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .glassSurface(
                        backdrop = backdrop,
                        shape = shape,
                        tint = tint,
                        blurRadius = MaodouDesign.Spacing.compact * glassBlur,
                    )
                    .border(border, shape)
            ) {
                BatchBarRow(
                    hasSelection = hasSelection,
                    onBatchPin = onBatchPin,
                    onBatchMarkRead = onBatchMarkRead,
                    onBatchMute = onBatchMute,
                    onBatchArchive = onBatchArchive,
                    onBatchDelete = onBatchDelete
                )
            }
        } else {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = shape,
                color = surfaceBg,
                border = border,
                tonalElevation = MaodouDesign.Elevation.floating,
                shadowElevation = MaodouDesign.Elevation.compact
            ) {
                BatchBarRow(
                    hasSelection = hasSelection,
                    onBatchPin = onBatchPin,
                    onBatchMarkRead = onBatchMarkRead,
                    onBatchMute = onBatchMute,
                    onBatchArchive = onBatchArchive,
                    onBatchDelete = onBatchDelete
                )
            }
        }
    }
}

@Composable
private fun BatchBarRow(
    hasSelection: Boolean,
    onBatchPin: () -> Unit,
    onBatchMarkRead: () -> Unit,
    onBatchMute: () -> Unit,
    onBatchArchive: () -> Unit,
    onBatchDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // 8 + 48 + 8 = 64dp，与底部导航条同高。
            .padding(horizontal = MaodouDesign.Spacing.tight, vertical = MaodouDesign.Spacing.sm),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        BatchBarAction(
            icon = Icons.Outlined.PushPin,
            label = stringResource(R.string.chat_pin),
            enabled = hasSelection,
            tint = MaterialTheme.colorScheme.primary,
            onClick = onBatchPin,
            modifier = Modifier.weight(1f)
        )
        BatchBarAction(
            icon = Icons.Outlined.DoneAll,
            label = stringResource(R.string.chat_mark_read),
            enabled = hasSelection,
            tint = MaterialTheme.colorScheme.onSurface,
            onClick = onBatchMarkRead,
            modifier = Modifier.weight(1f)
        )
        BatchBarAction(
            icon = Icons.Outlined.NotificationsOff,
            label = stringResource(R.string.swipe_mute),
            enabled = hasSelection,
            tint = MaterialTheme.colorScheme.onSurface,
            onClick = onBatchMute,
            modifier = Modifier.weight(1f)
        )
        BatchBarAction(
            icon = Icons.Outlined.Archive,
            label = stringResource(R.string.chat_archive),
            enabled = hasSelection,
            tint = MaterialTheme.colorScheme.onSurface,
            onClick = onBatchArchive,
            modifier = Modifier.weight(1f)
        )
        BatchBarAction(
            icon = Icons.Outlined.Delete,
            label = stringResource(R.string.chat_delete),
            enabled = hasSelection,
            tint = MaterialTheme.colorScheme.error,
            onClick = onBatchDelete,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun BatchBarAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
            .clip(MaodouDesign.DesignShapes.pill)
            .alpha(if (enabled) 1f else 0.42f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = MaodouDesign.Spacing.tight, horizontal = MaodouDesign.Spacing.xxs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(MaodouDesign.Size.iconCompact)
        )
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
