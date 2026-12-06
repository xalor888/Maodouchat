package com.maodouchat.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign

/** 贴底导航与悬浮胶囊共用的控件尺寸，关掉悬浮底栏后按钮不应被撑大。 */
internal object PinnedBottomNavMetrics {
    val BarHeight = MaodouDesign.Size.bottomBarHeight
    val IconSize = MaodouDesign.Size.iconAction
    val LabelSize = 10.sp
    val PillHeight = MaodouDesign.Size.topBarCollapsedHeight
    val SidePadding = MaodouDesign.Spacing.sm
    val PillInset = MaodouDesign.Spacing.xs
}

/**
 * Pinned M3 bottom navigation. Geometry matches the floating capsule dock
 * (64dp bar, 22dp icons, 10sp labels) so turning the dock off does not
 * inflate the tab buttons.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AnimatedBottomNav(
    items: List<BottomNavItem>,
    selectedIndex: Int,
    onItemSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onItemLongClick: ((Int) -> Unit)? = null,
    onItemLongClickLabel: ((Int) -> String?)? = null
) {
    val motion = LocalMotionSettings.current
    val selectedTint = MaterialTheme.colorScheme.primary
    val unselectedTint = MaterialTheme.colorScheme.onSurfaceVariant
    val sidePadding = PinnedBottomNavMetrics.SidePadding
    val safeSelectedIndex = if (items.isEmpty()) 0 else selectedIndex.coerceIn(0, items.lastIndex)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(
            modifier = Modifier.align(Alignment.TopCenter),
            thickness = MaodouDesign.Stroke.hairline,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(PinnedBottomNavMetrics.BarHeight)
        ) {
            val tabCount = items.size.coerceAtLeast(1)
            val tabWidth = (maxWidth - sidePadding * 2) / tabCount
            val pillWidth = (tabWidth - PinnedBottomNavMetrics.PillInset * 2).coerceAtLeast(32.dp)
            val targetPillOffset = sidePadding + tabWidth * safeSelectedIndex + (tabWidth - pillWidth) / 2

            val pillOffset by animateDpAsState(
                targetValue = targetPillOffset,
                animationSpec = if (motion.animationsEnabled) {
                    spring(dampingRatio = 0.8f, stiffness = 380f)
                } else {
                    snap()
                },
                label = "navPillOffset"
            )

            if (items.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset { IntOffset(pillOffset.roundToPx(), 0) }
                        .size(width = pillWidth, height = PinnedBottomNavMetrics.PillHeight)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f))
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(horizontal = sidePadding),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEachIndexed { index, item ->
                    val isSelected = index == safeSelectedIndex
                    // 按压反馈：原来 indication = null 且无任何按压态，按下去界面毫无变化。
                    val tabInteraction = remember { MutableInteractionSource() }

                    val iconTint by animateColorAsState(
                        targetValue = if (isSelected) selectedTint else unselectedTint,
                        animationSpec = if (motion.animationsEnabled) {
                            spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessLow
                            )
                        } else {
                            snap()
                        },
                        label = "navTint$index"
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .navTabPressFeedback(tabInteraction)
                            .combinedClickable(
                                interactionSource = tabInteraction,
                                indication = null,
                                role = Role.Tab,
                                onClick = { onItemSelected(index) },
                                onLongClickLabel = onItemLongClickLabel?.invoke(index),
                                onLongClick = if (onItemLongClick != null) {
                                    { onItemLongClick(index) }
                                } else {
                                    null
                                }
                            ),
                        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs, Alignment.CenterVertically)
                    ) {
                        Box {
                            Icon(
                                imageVector = if (isSelected) item.selectedIcon else item.icon,
                                contentDescription = item.label,
                                tint = iconTint,
                                modifier = Modifier.size(PinnedBottomNavMetrics.IconSize)
                            )
                            if (item.badgeCount > 0) {
                                AnimatedNotificationBadge(
                                    count = item.badgeCount,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = MaodouDesign.Spacing.iconGap, y = -MaodouDesign.Spacing.iconGap)
                                )
                            }
                        }

                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = PinnedBottomNavMetrics.LabelSize,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                letterSpacing = 0.sp
                            ),
                            color = if (isSelected) selectedTint else unselectedTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
