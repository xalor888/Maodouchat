package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.maodouchat.R
import com.maodouchat.ui.component.linearPressEffect
import com.maodouchat.ui.theme.MaodouDesign
import kotlin.math.roundToInt

/**
 * 工作台微件预览簇（拖拽包装 + 气泡/名片/快捷操作/统计微件），从 ThemeWorkbenchScreen.kt 按簇搬出。
 */

/** 包装拖拽手柄与卡片容器 */
@Composable
internal fun DraggableWidgetWrapper(
    title: String,
    subtitle: String,
    paint: com.maodouchat.theme.ThemePaint,
    cardShape: Shape,
    elevation: androidx.compose.ui.unit.Dp,
    scale: Float,
    isBeingDragged: Boolean,
    offsetY: Float,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onHeightChanged: (Int) -> Unit = {},
    content: @Composable () -> Unit
) {
    Surface(
        shape = cardShape,
        color = paint.colorScheme.surface,
        shadowElevation = elevation,
        border = androidx.compose.foundation.BorderStroke(
            MaodouDesign.Stroke.thin,
            if (isBeingDragged) paint.colorScheme.primary.copy(alpha = 0.8f)
            else paint.colorScheme.outlineVariant.copy(alpha = 0.4f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (isBeingDragged) 10f else 1f)
            .offset { IntOffset(0, offsetY.roundToInt()) }
            .shadow(elevation, cardShape)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .onSizeChanged { onHeightChanged(it.height) }
    ) {
        Column(
            modifier = Modifier.padding(MaodouDesign.Spacing.rowGutter)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = paint.colorScheme.onSurface
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = paint.chatPalette.textSecondary
                    )
                }

                // 拖拽手柄
                Box(
                    modifier = Modifier
                        .size(MaodouDesign.Size.minTouchTarget)
                        .clip(RoundedCornerShape(MaodouDesign.Radius.sm))
                        .background(
                            if (isBeingDragged) paint.colorScheme.primaryContainer
                            else paint.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                        )
                        // 用 draggable + startDragImmediately：手柄一按下就进入拖拽并消费事件，
                        // 父级 verticalScroll 抢不到手势；旧的 detectDragGestures 要等触摸斜率
                        // 才认领，滑动常被外层滚动先吃掉，导致长按拖动「完全不生效」。
                        .draggable(
                            state = rememberDraggableState { delta -> onDrag(delta) },
                            orientation = Orientation.Vertical,
                            startDragImmediately = true,
                            onDragStarted = { onDragStart() },
                            onDragStopped = { onDragEnd() },
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.DragHandle,
                        contentDescription = stringResource(R.string.settings_theme_widget_drag_handle),
                        tint = if (isBeingDragged) paint.colorScheme.primary else paint.chatPalette.textSecondary,
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                    )
                }
            }

            Spacer(Modifier.height(MaodouDesign.Spacing.compact))

            content()
        }
    }
}

/** 会话气泡微件预览 */
@Composable
internal fun ChatBubblePreviewWidget(
    paint: com.maodouchat.theme.ThemePaint,
    bubbleShape: com.maodouchat.ui.theme.BubbleShapes
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MaodouDesign.Radius.sm))
            .background(paint.chatPalette.chatBackground)
            .padding(MaodouDesign.Spacing.compact),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
    ) {
        // 接收气泡
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start
        ) {
            Surface(
                shape = bubbleShape.received,
                color = paint.chatPalette.chatBubbleReceived,
                border = androidx.compose.foundation.BorderStroke(MaodouDesign.Stroke.thin, paint.chatPalette.chatBubbleReceivedBorder),
                modifier = Modifier.widthIn(max = MaodouDesign.Size.themeBubbleMaxWidth)
            ) {
                Column(modifier = Modifier.padding(MaodouDesign.Spacing.compact)) {
                    Text(
                        stringResource(R.string.settings_theme_preview_incoming),
                        style = MaterialTheme.typography.bodySmall,
                        color = paint.chatPalette.textPrimary
                    )
                    Text(
                        "10:42",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                        color = paint.chatPalette.textHint,
                        modifier = Modifier.align(Alignment.End)
                    )
                }
            }
        }

        // 发送气泡
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            val sentBg = paint.sentBubbleSpec?.color ?: paint.colorScheme.primary
            val sentContent = paint.sentBubbleSpec?.content ?: paint.colorScheme.onPrimary

            Surface(
                shape = bubbleShape.sent,
                color = sentBg,
                modifier = Modifier.widthIn(max = MaodouDesign.Size.themeBubbleMaxWidth)
            ) {
                Column(modifier = Modifier.padding(MaodouDesign.Spacing.compact)) {
                    Text(
                        stringResource(R.string.settings_theme_preview_outgoing),
                        style = MaterialTheme.typography.bodySmall,
                        color = sentContent
                    )
                    Text(
                        "10:43",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                        color = sentContent.copy(alpha = 0.7f),
                        modifier = Modifier.align(Alignment.End)
                    )
                }
            }
        }
    }
}

/** 联系人名片微件预览 */
@Composable
internal fun ContactProfileWidget(
    paint: com.maodouchat.theme.ThemePaint,
    shape: Shape
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(paint.colorScheme.surfaceVariant.copy(alpha = 0.4f))
            .padding(MaodouDesign.Spacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(MaodouDesign.Size.composerButton)
                .clip(CircleShape)
                .background(paint.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Text("MD", fontWeight = FontWeight.Bold, color = paint.colorScheme.onPrimary)
            // 在线绿点
            Box(
                modifier = Modifier
                    .size(MaodouDesign.Size.indicatorDot)
                    .clip(CircleShape)
                    .background(paint.chatPalette.onlineGreen)
                    .align(Alignment.BottomEnd)
            )
        }

        Spacer(Modifier.width(MaodouDesign.Spacing.md))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(R.string.settings_theme_preview_contact_name),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = paint.chatPalette.textPrimary
            )
            Text(
                stringResource(R.string.settings_theme_preview_contact_status),
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                color = paint.chatPalette.textSecondary
            )
        }

        Icon(
            Icons.Outlined.Lock,
            contentDescription = null,
            tint = paint.colorScheme.primary,
            modifier = Modifier.size(MaodouDesign.Size.iconDense)
        )
    }
}

/** 快捷操作面板微件预览 */
@Composable
internal fun QuickActionsWidget(
    paint: com.maodouchat.theme.ThemePaint,
    shape: Shape
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
    ) {
        QuickActionButton(stringResource(R.string.settings_theme_preview_action_call), Icons.Outlined.Call, paint, Modifier.weight(1f))
        QuickActionButton(stringResource(R.string.settings_theme_preview_action_mute), Icons.Outlined.Notifications, paint, Modifier.weight(1f))
        QuickActionButton(stringResource(R.string.settings_theme_preview_action_star), Icons.Outlined.Star, paint, Modifier.weight(1f))
    }
}

@Composable
private fun QuickActionButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    paint: com.maodouchat.theme.ThemePaint,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(MaodouDesign.Radius.control),
        color = paint.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = modifier
            .linearPressEffect()
            .clickable {}
    ) {
        Column(
            modifier = Modifier.padding(vertical = MaodouDesign.Spacing.compact, horizontal = MaodouDesign.Spacing.tight),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(icon, contentDescription = null, tint = paint.colorScheme.primary, modifier = Modifier.size(MaodouDesign.Size.iconDense))
            Spacer(Modifier.height(MaodouDesign.Spacing.xs))
            Text(label, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp), color = paint.chatPalette.textPrimary)
        }
    }
}

/** 核心统计概览微件预览 */
@Composable
internal fun StatsTileWidget(
    paint: com.maodouchat.theme.ThemePaint,
    shape: Shape
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(paint.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .padding(MaodouDesign.Spacing.md),
        horizontalArrangement = Arrangement.SpaceAround
    ) {
        val textColor = paint.colorScheme.onSurface
        val subColor = paint.chatPalette.textSecondary

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("128", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = textColor)
            Text(stringResource(R.string.settings_theme_preview_stat_today), style = MaterialTheme.typography.labelSmall, color = subColor)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("100%", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = textColor)
            Text(stringResource(R.string.settings_theme_preview_stat_e2ee), style = MaterialTheme.typography.labelSmall, color = subColor)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("0", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = textColor)
            Text(stringResource(R.string.settings_theme_preview_stat_unread), style = MaterialTheme.typography.labelSmall, color = subColor)
        }
    }
}

