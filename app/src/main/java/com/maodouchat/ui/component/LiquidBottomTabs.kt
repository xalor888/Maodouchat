/*
 * 悬浮胶囊底栏 — 几何与交互抄自 Murexide LiquidBottomTabs
 *（reference/Murexide/.../liquidglass/LiquidNavigation.kt）。
 * 原始 AndroidLiquidGlass catalog Copyright 2025 Kyant, Apache License 2.0。
 */
package com.maodouchat.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.liquidglass.LiquidBottomTabs as GlassBottomTabs
import com.maodouchat.ui.theme.liquidglass.snapNavigationIndex as glassSnapNavigationIndex

/** 一级页列表滚过悬浮底栏所需的底部留白（64 胶囊 + 外边距 + 导航条余量）。 */
val FloatingBottomBarContentPadding = 128.dp

/** 悬浮胶囊底栏的固定高度：上下外边距 8+10dp + 胶囊 64dp（不含导航条 inset）。 */
val FloatingBottomBarHeight = 82.dp

internal fun snapNavigationIndex(value: Float, tabsCount: Int): Int =
    glassSnapNavigationIndex(value, tabsCount)

internal fun liquidGlassContainerColor(isLightTheme: Boolean): Color {
    // 与 LiquidNavigation 的胶囊底色保持一致（0.62/0.55），压掉玻璃折射残影
    return if (isLightTheme) {
        Color(0xFFFAFAFA).copy(alpha = 0.62f)
    } else {
        Color(0xFF121212).copy(alpha = 0.55f)
    }
}

internal fun liquidGlassSelectedPillColor(isLightTheme: Boolean): Color {
    return if (isLightTheme) {
        Color.Black.copy(alpha = 0.10f)
    } else {
        Color.White.copy(alpha = 0.10f)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiquidBottomTabs(
    selectedTabIndex: Int,
    onTabSelected: (Int) -> Unit,
    tabs: List<LiquidBottomTabItem>,
    modifier: Modifier = Modifier,
    backdrop: Backdrop? = LocalLiquidGlassBackdrop.current,
    onTabLongClick: ((Int) -> Unit)? = null,
    onTabLongClickLabel: ((Int) -> String?)? = null,
) {
    if (tabs.isEmpty()) return
    val tabsCount = tabs.size
    val selectedIndex = selectedTabIndex.coerceIn(0, tabsCount - 1)
    val glassBackdrop = backdrop

    if (glassBackdrop == null) {
        // 容错渲染：当 Kyant backdrop 暂未就绪或设备不受支持时，以 M3 毛玻璃药丸底栏保底展示，绝不留白
        val isLightTheme = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        val fallbackBg = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f)
        val borderColor = if (isLightTheme) {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        } else {
            Color.White.copy(alpha = 0.12f)
        }
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = MaodouDesign.Spacing.sectionGap, top = MaodouDesign.Spacing.sm, end = MaodouDesign.Spacing.sectionGap, bottom = MaodouDesign.Spacing.compact)
                .height(MaodouDesign.Size.bottomBarHeight),
            shape = RoundedCornerShape(32.dp),
            color = fallbackBg,
            border = BorderStroke(1.dp, borderColor),
            tonalElevation = MaodouDesign.Elevation.floating,
            shadowElevation = 8.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEachIndexed { index, item ->
                    val selected = index == selectedIndex
                    val contentColor by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        label = "tabContentColor"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(MaodouDesign.Radius.sheet))
                            .background(
                                if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
                                else Color.Transparent
                            )
                            .linearPressEffect()
                            .combinedClickable(
                                role = Role.Tab,
                                onClick = { onTabSelected(index) },
                                onLongClickLabel = onTabLongClickLabel?.invoke(index),
                                onLongClick = if (onTabLongClick != null) {
                                    { onTabLongClick(index) }
                                } else {
                                    null
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        LiquidTabItemContent(
                            item = item,
                            selected = selected,
                            contentColor = contentColor
                        )
                    }
                }
            }
        }
        return
    }

    GlassBottomTabs(
        selectedTabIndex = selectedIndex,
        onTabSelected = onTabSelected,
        backdrop = glassBackdrop,
        tabsCount = tabsCount,
        onTabLongClick = onTabLongClick,
        onTabLongClickLabel = onTabLongClickLabel,
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = MaodouDesign.Spacing.sectionGap, top = MaodouDesign.Spacing.sm, end = MaodouDesign.Spacing.sectionGap, bottom = MaodouDesign.Spacing.compact),
    ) { index, selected, _ ->
        val item = tabs[index]
        val inherited = LocalContentColor.current
        val contentColor by animateColorAsState(
            targetValue = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                inherited
            },
            label = "liquid tab content"
        )
        LiquidTabItemContent(
            item = item,
            selected = selected,
            contentColor = contentColor,
            modifier = Modifier.fillMaxHeight()
        )
    }
}

@Composable
private fun LiquidTabItemContent(
    item: LiquidBottomTabItem,
    selected: Boolean,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box {
            Icon(
                imageVector = if (selected) item.selectedIcon else item.icon,
                contentDescription = item.label,
                tint = contentColor,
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
            color = contentColor,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                letterSpacing = 0.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
