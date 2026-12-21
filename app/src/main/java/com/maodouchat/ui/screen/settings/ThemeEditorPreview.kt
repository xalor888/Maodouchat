package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.ThemeFamily
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.resolveThemePaint

internal const val THEME_EDITOR_PREVIEW_CARD_TAG = "theme_editor_preview_card"
internal const val THEME_EDITOR_PREVIEW_INCOMING_TAG = "theme_editor_preview_incoming"
internal const val THEME_EDITOR_PREVIEW_OUTGOING_TAG = "theme_editor_preview_outgoing"

/** 主题编辑器实时聊天预览的解析后配色快照。 */
internal data class ThemePreviewColors(
    val accent: Color,
    val windowBackground: Color,
    val chatBackground: Color,
    val incomingBubble: Color,
    val incomingBubbleBorder: Color,
    val incomingText: Color,
    val incomingTime: Color,
    val outgoingBubble: Color,
    val outgoingText: Color,
    val outgoingTime: Color,
    val primaryText: Color,
    val systemMessageBackground: Color,
    val systemMessageText: Color,
    val inputBackground: Color,
    val unreadBadge: Color,
)

/**
 * 解析当前变体下用于预览卡片的有效颜色。
 *
 * 优先级：当前选中变体的 [draft] 覆盖 → [savedColors] 已保存覆盖 → 当前主题家族/变体默认值。
 * 规则与 `CustomThemeStore.applyOverrides` 对齐：
 * - `text_primary` 覆盖 `colorScheme.onBackground`、`colorScheme.onSurface`、`chatPalette.textPrimary`；
 * - `chat_inText` 随后覆盖 `chatPalette.textPrimary` 与 `colorScheme.onSurface`，并将
 *   `chatBubbleReceivedBorder` 派生为 `chat_inText.copy(alpha = 0.25f)`；
 * - `textHint`（用于 `incomingTime`）与 `systemMessageText` 不会被 `applyOverrides` 修改；
 * - `system_message` 保留 0.6f 透明度叠加。
 */
internal fun resolveThemePreviewColors(
    savedColors: Map<String, Int>,
    draft: Map<String, Color> = emptyMap(),
    variant: String = "light",
    family: ThemeFamily = ThemeFamily.MAODOU,
): ThemePreviewColors {
    val dark = variant == "dark"
    val basePaint = resolveThemePaint(family, dark)

    fun effective(slot: String): Color? = draft[slot] ?: savedColors[slot]?.let(::Color)

    val accent = effective("accent") ?: basePaint.colorScheme.primary
    val windowBackground = effective("window_background") ?: basePaint.colorScheme.background
    val chatBackground = effective("chat_background") ?: basePaint.chatPalette.chatBackground
    val incomingBubble = effective("chat_inBubble") ?: basePaint.chatPalette.chatBubbleReceived
    val primaryTextOverride = effective("text_primary")
    val incomingTextOverride = effective("chat_inText")
    // applyOverrides 中 chat_inText 会同时覆盖 palette.textPrimary 与 scheme.onSurface
    val primaryText = incomingTextOverride ?: primaryTextOverride ?: basePaint.chatPalette.textPrimary
    val incomingText = primaryText
    val incomingBubbleBorder = incomingTextOverride?.copy(alpha = 0.25f)
        ?: basePaint.chatPalette.chatBubbleReceivedBorder
    // applyOverrides 不会修改 textHint 与 systemMessageText
    val incomingTime = basePaint.chatPalette.textHint
    val outgoingBubble = effective("chat_outBubble")
        ?: basePaint.sentBubbleSpec?.color
        ?: accent
    val outgoingTextOverride = effective("chat_outText")
    val outgoingText = outgoingTextOverride
        ?: basePaint.sentBubbleSpec?.content
        ?: Color.White
    val outgoingTime = if (outgoingTextOverride != null) {
        outgoingText.copy(alpha = 0.7f)
    } else {
        basePaint.sentBubbleSpec?.contentSecondary ?: outgoingText.copy(alpha = 0.7f)
    }
    val systemMessageBackground = effective("system_message")?.copy(alpha = 0.6f)
        ?: basePaint.chatPalette.systemMessageBackground
    val systemMessageText = basePaint.chatPalette.systemMessageText
    val inputBackground = effective("input_background") ?: basePaint.chatPalette.chatInputBackground
    val unreadBadge = effective("unread_badge") ?: basePaint.chatPalette.unreadRed

    return ThemePreviewColors(
        accent = accent,
        windowBackground = windowBackground,
        chatBackground = chatBackground,
        incomingBubble = incomingBubble,
        incomingBubbleBorder = incomingBubbleBorder,
        incomingText = incomingText,
        incomingTime = incomingTime,
        outgoingBubble = outgoingBubble,
        outgoingText = outgoingText,
        outgoingTime = outgoingTime,
        primaryText = primaryText,
        systemMessageBackground = systemMessageBackground,
        systemMessageText = systemMessageText,
        inputBackground = inputBackground,
        unreadBadge = unreadBadge,
    )
}

/** 紧凑实时聊天预览卡片：随当前变体、已保存覆盖与草稿颜色即时刷新。 */
@Composable
internal fun ThemeEditorChatPreviewCard(
    colors: ThemePreviewColors,
    variant: String,
    modifier: Modifier = Modifier,
) {
    val variantLabel = stringResource(
        if (variant == "dark") R.string.theme_variant_dark else R.string.theme_variant_light
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(THEME_EDITOR_PREVIEW_CARD_TAG)
            .clip(MaodouDesign.DesignShapes.card)
            .background(colors.windowBackground)
            .border(
                MaodouDesign.Stroke.hairline,
                MaterialTheme.colorScheme.outlineVariant,
                MaodouDesign.DesignShapes.card,
            ),
    ) {
        // 顶部标题栏：展示 window_background、text_primary、accent、unread_badge
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            Text(
                text = stringResource(R.string.theme_editor_preview_title),
                style = MaterialTheme.typography.labelMedium,
                color = colors.primaryText,
            )
            Text(
                text = variantLabel,
                style = MaterialTheme.typography.labelSmall,
                color = colors.accent,
            )
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.unreadBadge)
                    .padding(
                        horizontal = MaodouDesign.Spacing.tight,
                        vertical = MaodouDesign.Spacing.bubbleBadgeInset,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "2",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                )
            }
        }

        // 聊天区域：展示 chat_background、system_message、收发气泡与时间、input_background
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.chatBackground)
                .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .clip(MaodouDesign.DesignShapes.pill)
                    .background(colors.systemMessageBackground)
                    .padding(
                        horizontal = MaodouDesign.Spacing.sm,
                        vertical = MaodouDesign.Spacing.xxs,
                    ),
            ) {
                Text(
                    text = stringResource(R.string.chat_today),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.systemMessageText,
                )
            }

            // 对方气泡
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
            ) {
                Surface(
                    shape = RoundedCornerShape(
                        topStart = MaodouDesign.Radius.bubbleTail,
                        topEnd = MaodouDesign.Radius.card,
                        bottomEnd = MaodouDesign.Radius.card,
                        bottomStart = MaodouDesign.Radius.card,
                    ),
                    color = colors.incomingBubble,
                    border = BorderStroke(
                        MaodouDesign.Stroke.hairline,
                        colors.incomingBubbleBorder,
                    ),
                    modifier = Modifier
                        .widthIn(max = MaodouDesign.Size.themeBubbleMaxWidth)
                        .testTag(THEME_EDITOR_PREVIEW_INCOMING_TAG),
                ) {
                    Column(
                        modifier = Modifier.padding(
                            horizontal = MaodouDesign.Spacing.compact,
                            vertical = MaodouDesign.Spacing.tight,
                        ),
                    ) {
                        Text(
                            text = stringResource(R.string.theme_editor_preview_msg_incoming),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.incomingText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "09:41",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.incomingTime,
                            modifier = Modifier.align(Alignment.End),
                        )
                    }
                }
            }

            // 自己气泡
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                Surface(
                    shape = RoundedCornerShape(
                        topStart = MaodouDesign.Radius.card,
                        topEnd = MaodouDesign.Radius.bubbleTail,
                        bottomEnd = MaodouDesign.Radius.card,
                        bottomStart = MaodouDesign.Radius.card,
                    ),
                    color = colors.outgoingBubble,
                    modifier = Modifier
                        .widthIn(max = MaodouDesign.Size.themeBubbleMaxWidth)
                        .testTag(THEME_EDITOR_PREVIEW_OUTGOING_TAG),
                ) {
                    Column(
                        modifier = Modifier.padding(
                            horizontal = MaodouDesign.Spacing.compact,
                            vertical = MaodouDesign.Spacing.tight,
                        ),
                    ) {
                        Text(
                            text = stringResource(R.string.theme_editor_preview_msg_outgoing),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.outgoingText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "09:42",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.outgoingTime,
                            modifier = Modifier.align(Alignment.End),
                        )
                    }
                }
            }

            // 迷你输入条：展示 input_background 与 accent
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = MaodouDesign.Spacing.xxs),
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(MaodouDesign.DesignShapes.pill)
                        .background(colors.inputBackground)
                        .padding(
                            horizontal = MaodouDesign.Spacing.md,
                            vertical = MaodouDesign.Spacing.xs,
                        ),
                ) {
                    Text(
                        text = stringResource(R.string.chat_message_placeholder),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.primaryText.copy(alpha = 0.55f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(MaodouDesign.Size.iconMedium)
                        .clip(CircleShape)
                        .background(colors.accent),
                )
            }
        }
    }
}
