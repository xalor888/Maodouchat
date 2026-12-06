package com.maodouchat.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.conversation.ExploreBadgeStore
import com.maodouchat.domain.conversation.UnreadBadgeStore
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign
import androidx.compose.ui.res.stringResource

/**
 * 左侧导航栏（宽屏桌面/平板惯例）。
 *
 * - Medium 档：紧凑形态，只显示图标（`expanded = false`）；
 * - Expanded 档：展开形态，图标 + 文字标签（`expanded = true`）。
 *
 * 图标、标签、角标与底部导航栏共用同一份数据（[rememberMainTabItems]），
 * 选中态也复用底栏的 token（`primary` 药丸底 + `textHint` 未选中色 +
 * [PinnedBottomNavMetrics] 的图标/字号），所以宽屏与手机看起来是同一套产品。
 */

/** 左侧导航栏的尺寸 token——与底部导航栏共用一套度量。 */
internal object NavigationRailMetrics {
    /** Medium 档：只显示图标的窄栏。 */
    val CompactWidth = 72.dp

    /** Expanded 档：图标 + 文字标签。 */
    val ExpandedWidth = 104.dp

    val IconSize = PinnedBottomNavMetrics.IconSize
    val ItemHeight = MaodouDesign.Size.topBarCollapsedHeight
    val PillWidth = MaodouDesign.Size.avatarMedium
    val PillHeight = MaodouDesign.Size.controlTile
    val PillRadius = MaodouDesign.Radius.lg
    val TopPadding = MaodouDesign.Spacing.sm
    val BottomPadding = MaodouDesign.Spacing.md
}

/**
 * 四个主 Tab 的图标 / 标签 / 角标——底部导航栏与左侧导航栏共用。
 *
 * @param contactsBadgeCount 通讯录角标（好友申请待处理数），与底部栏同一个来源。
 */
@Composable
fun rememberMainTabItems(contactsBadgeCount: Int = 0): List<LiquidBottomTabItem> {
    val unreadTotal by UnreadBadgeStore.totalUnread.collectAsState()
    val exploreBadge by ExploreBadgeStore.count.collectAsState()
    return listOf(
        LiquidBottomTabItem(
            icon = Icons.Outlined.ChatBubbleOutline,
            selectedIcon = Icons.Filled.ChatBubble,
            label = stringResource(R.string.nav_chats),
            badgeCount = unreadTotal,
        ),
        LiquidBottomTabItem(
            icon = Icons.Outlined.Group,
            selectedIcon = Icons.Filled.Group,
            label = stringResource(R.string.nav_contacts),
            badgeCount = contactsBadgeCount,
        ),
        LiquidBottomTabItem(
            icon = Icons.Outlined.Explore,
            selectedIcon = Icons.Filled.Explore,
            label = stringResource(R.string.nav_explore),
            badgeCount = exploreBadge,
        ),
        LiquidBottomTabItem(
            icon = Icons.Outlined.Settings,
            selectedIcon = Icons.Filled.Settings,
            label = stringResource(R.string.nav_settings),
        ),
    )
}

/**
 * 宽屏左侧导航栏。
 *
 * @param expanded 是否展开文字标签（Expanded 档展开，Medium 档收起）。
 */
@Composable
fun NavigationRailBar(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    expanded: Boolean,
    tabs: List<LiquidBottomTabItem>,
    modifier: Modifier = Modifier,
) {
    if (tabs.isEmpty()) return
    val motion = LocalMotionSettings.current
    val selectedTint = MaterialTheme.colorScheme.primary
    val unselectedTint = LocalChatPalette.current.textHint
    val railWidth = if (expanded) NavigationRailMetrics.ExpandedWidth else NavigationRailMetrics.CompactWidth
    val selectedIndex = selectedTab.coerceIn(0, tabs.size - 1)

    Column(
        modifier = modifier
            .width(railWidth)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surface)
            // 平板/桌面常态是 edge-to-edge，状态栏与手势条由这里消费；
            // 横屏时导航条在侧边，safeDrawingPadding 也会把那一侧让出来。
            .safeDrawingPadding()
            .padding(top = NavigationRailMetrics.TopPadding, bottom = NavigationRailMetrics.BottomPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        tabs.forEachIndexed { index, item ->
            val isSelected = index == selectedIndex
            val iconTint by animateColorAsState(
                targetValue = if (isSelected) selectedTint else unselectedTint,
                animationSpec = if (motion.animationsEnabled) {
                    spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessLow,
                    )
                } else {
                    snap()
                },
                label = "railTint$index",
            )
            // 按压反馈：原来 indication = null 且无任何按压态，按下去界面毫无变化。
            val tabInteraction = remember { MutableInteractionSource() }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .padding(vertical = MaodouDesign.Spacing.xxs)
                    .navTabPressFeedback(tabInteraction)
                    .clickable(
                        interactionSource = tabInteraction,
                        indication = null,
                    ) {
                        onTabSelected(index)
                    },
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(
                    MaodouDesign.Spacing.xxs,
                    Alignment.CenterVertically,
                ),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isSelected) {
                        // 选中态与底部导航栏同款：primary 药丸底。
                        Box(
                            modifier = Modifier
                                .size(
                                    width = NavigationRailMetrics.PillWidth,
                                    height = NavigationRailMetrics.PillHeight,
                                )
                                .clip(RoundedCornerShape(NavigationRailMetrics.PillRadius))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                        )
                    }
                    Icon(
                        imageVector = if (isSelected) item.selectedIcon else item.icon,
                        contentDescription = item.label,
                        tint = iconTint,
                        modifier = Modifier.size(NavigationRailMetrics.IconSize),
                    )
                    if (item.badgeCount > 0) {
                        AnimatedNotificationBadge(
                            count = item.badgeCount,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = MaodouDesign.Spacing.iconGap, y = -MaodouDesign.Spacing.iconGap),
                        )
                    }
                }
                if (expanded) {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (isSelected) selectedTint else unselectedTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
