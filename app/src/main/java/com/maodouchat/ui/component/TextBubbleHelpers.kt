package com.maodouchat.ui.component

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maodouchat.R
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.MarkdownDetectionPolicy
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.RuntimeFlags

/** TG ChatMessageCell.java:7401：气泡左右各留 40dp，合计 80dp。 */
private val BubbleHorizontalGutter = 80.dp

// ─── LocalChatBubbleParentWidth ───
/**
 * 时间线所在容器的父宽。双栏右栏可能窄于窗口，TG 取的是
 * `min(getParentWidth(), displaySize.y) - dp(80)`，不能继续用窗口宽代替父宽。
 * 未提供时（预览 / 非聊天时间线调用点）退回窗口容器宽。
 */
internal val LocalChatBubbleParentWidth = compositionLocalOf<Dp?> { null }

/** 当前消息是否处于分组边缘：媒体气泡没有 isGroupEdge 参数，经此继承文本气泡的贴近角。 */
internal val LocalBubbleGroupEdge = compositionLocalOf { true }

/**
 * 当前气泡在连发组里的首/尾位置。
 *
 * 文本气泡有 `isGroupEdge` 参数，但媒体/语音/文件/贴纸气泡只读 CompositionLocal；
 * 统一由聊天详情行提供，五种气泡因此共享同一套圆角规则（首条上沿、组尾下沿大圆角，
 * 中间同侧收 6dp）。
 */
internal val LocalBubbleGroupPosition = compositionLocalOf<BubbleGroupPosition> { BubbleGroupPosition.Solo }

internal fun bubbleMaxWidthFor(parentWidth: Dp, screenHeight: Dp): Dp =
    minOf(parentWidth, screenHeight) - BubbleHorizontalGutter

/**
 * 时间戳是否已内嵌在正文行尾（非 Markdown 文本消息）。
 * 抽成普通函数，避免气泡布局里多一层 composable scope。
 */
internal fun isTimestampInlinedInBody(
    context: Context,
    type: MessageType,
    markdown: Boolean,
    body: String,
): Boolean = !(RuntimeFlags.isEnabled(context, RuntimeFlags.MARKDOWN) && (
    type == MessageType.MARKDOWN ||
        markdown ||
        MarkdownDetectionPolicy.looksLikeMarkdown(body)
    ))

// ─── bubbleTextHorizontalPadding ───
/**
 * 气泡正文左右内边距：TG `ui/Cells/ChatMessageCell.java:13856-13860`。
 *
 * - 本人：`dp(11)`；
 * - 对方组尾（带贴近角）：`dp(17)`；对方组中（上/下都贴）：`dp(11)`；
 * - 再叠加 `getExtraTextX()`（`ChatMessageCell.java:12313-12324`）：
 *   `bubbleRadius >= 15` 加 2dp，`>= 11` 加 1dp。
 *
 * 垂直方向 TG 是固定 `dp(8)`（`:13881` `textY = dp(8)`），与 MD 现有 8dp 一致，不参与派生。
 */
internal fun bubbleTextHorizontalPadding(
    isOwnMessage: Boolean,
    isGroupEdge: Boolean,
    bubbleRadius: Dp,
): Dp {
    val base = if (!isOwnMessage && isGroupEdge) {
        MaodouDesign.BubbleText.insetTail
    } else {
        MaodouDesign.BubbleText.inset
    }
    val extra = when {
        bubbleRadius >= MaodouDesign.BubbleText.radiusHighThreshold -> MaodouDesign.BubbleText.radiusExtraHigh
        bubbleRadius >= MaodouDesign.BubbleText.radiusMidThreshold -> MaodouDesign.BubbleText.radiusExtraMid
        else -> Dp.Hairline
    }
    return base + extra
}

/** 组合作用域内取当前主题圆角档位，缓存派生结果。 */
@Composable
internal fun rememberBubbleTextHorizontalPadding(isOwnMessage: Boolean, isGroupEdge: Boolean): Dp {
    val radius = com.maodouchat.ui.theme.LocalBubbleShapes.current.radius
    return remember(radius, isOwnMessage, isGroupEdge) {
        bubbleTextHorizontalPadding(isOwnMessage, isGroupEdge, radius)
    }
}

// ─── resolveBubbleMaxWidth ───
/**
 * 气泡最大宽度：TG `ui/Cells/ChatMessageCell.java:7401`（手机）与 `:7399`（平板）。
 *
 * - 手机：`Math.min(getParentWidth(), AndroidUtilities.displaySize.y) - dp(80)`
 * - 平板：`AndroidUtilities.getMinTabletSide() - dp(80)`
 *   （`getMinTabletSide()` 本身就是 `min(displaySize.x, displaySize.y)`，见
 *   `org/telegram/messenger/AndroidUtilities.java:3007`）
 *
 * 单栏下父宽≈窗口宽，两个分支等价于 **min(宽, 高) − 80dp**（左右各留 40dp）；
 * 双栏右侧会话栏会通过 [LocalChatBubbleParentWidth] 传入实际父宽，避免按整窗算宽。
 * 此前是「屏宽 × 0.78、封顶 480dp」（9.252 的临时口径），与 TG 不一致。
 *
 * 尺寸取自 `LocalWindowInfo.current.containerSize`（窗口容器的像素尺寸，再按密度折 dp），
 * 而不是 `Configuration.screenWidthDp/screenHeightDp`——后者的 inset 语义随
 * targetSdk 变化、且会被取整（lint `ConfigurationScreenWidthHeight` 也指向这条）。
 */
@Composable
internal fun resolveBubbleMaxWidth(): Dp {
    val density = LocalDensity.current
    val container = LocalWindowInfo.current.containerSize
    // 容器尺寸未知（预览 / 视图还没 attach）时不限宽，交给上层约束兜底
    if (container.width <= 0 || container.height <= 0) return Dp.Infinity
    val screenHeight = with(density) { container.height.toDp() }
    val parentWidth = LocalChatBubbleParentWidth.current
        ?: with(density) { container.width.toDp() }
    return bubbleMaxWidthFor(parentWidth, screenHeight).coerceAtLeast(Dp(0f))
}

// ─── resolveBubbleShape ───
internal fun bubbleShapeFor(
    base: androidx.compose.ui.graphics.Shape,
    isOwnMessage: Boolean,
    groupPosition: BubbleGroupPosition,
): androidx.compose.ui.graphics.Shape {
    val rounded = base as? androidx.compose.foundation.shape.RoundedCornerShape ?: return base
    // 主人口径：组内贴近角 6dp；组首上沿 / 组尾下沿保持主题大圆角。
    val tight = androidx.compose.foundation.shape.CornerSize(MaodouDesign.Radius.xs)
    return if (isOwnMessage) {
        androidx.compose.foundation.shape.RoundedCornerShape(
            topStart = rounded.topStart,
            topEnd = if (!groupPosition.isFirstInGroup) tight else rounded.topEnd,
            bottomStart = rounded.bottomStart,
            bottomEnd = if (!groupPosition.isLastInGroup) tight else rounded.bottomEnd
        )
    } else {
        androidx.compose.foundation.shape.RoundedCornerShape(
            topStart = if (!groupPosition.isFirstInGroup) tight else rounded.topStart,
            topEnd = rounded.topEnd,
            bottomStart = if (!groupPosition.isLastInGroup) tight else rounded.bottomStart,
            bottomEnd = rounded.bottomEnd
        )
    }
}

/**
 * 气泡圆角形状。
 *
 * 改前每次调用都 `RoundedCornerShape(…)` 现建（外加一个 `CornerSize`），而同一个气泡
 * 在一次组合里会被调用 1~3 次（clip + border + 背景各一处），滚动时每帧都重建。
 * 形状只由「发送方形状 + 是否本人 + 连发组首尾」决定，所以按这三者缓存。
 */
@Composable
internal fun resolveBubbleShape(isOwnMessage: Boolean, isGroupEdge: Boolean): androidx.compose.ui.graphics.Shape {
    val shapes = com.maodouchat.ui.theme.LocalBubbleShapes.current
    val groupPosition = LocalBubbleGroupPosition.current
    return remember(shapes, isOwnMessage, groupPosition) {
        val base = if (isOwnMessage) shapes.sent else shapes.received
        bubbleShapeFor(base, isOwnMessage, groupPosition)
    }
}

/** 输入框上方的「回复某条消息」提示条 */

// ─── ReplyTargetBar ───
@Composable
fun ReplyTargetBar(senderName: String, preview: String, onCancel: () -> Unit) {
    val palette = LocalChatPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.chatInputBackground)
            .padding(horizontal = MaodouDesign.Spacing.rowGutter, vertical = MaodouDesign.Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.message_reply_to, senderName), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(preview, style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textHint, maxLines = 1)
        }
        androidx.compose.material3.TextButton(onClick = onCancel) {
            Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textHint)
        }
    }
}

@Preview(showBackground = true)

// ─── RoleBadge ───
@Composable
internal fun RoleBadge(label: String, owner: Boolean) {
    val background = if (owner) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val foreground = if (owner) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
        color = foreground,
        modifier = Modifier
            .padding(start = MaodouDesign.Spacing.xs, bottom = MaodouDesign.Spacing.xxs)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
            .background(background)
            .padding(horizontal = MaodouDesign.Spacing.xs, vertical = 1.dp)
    )
}
