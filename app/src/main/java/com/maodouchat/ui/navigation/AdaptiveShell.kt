package com.maodouchat.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.maodouchat.ui.component.NavigationRailBar
import com.maodouchat.ui.component.rememberMainTabItems
import com.maodouchat.ui.layout.AdaptiveLayout
import com.maodouchat.ui.layout.WindowWidthClass
import com.maodouchat.ui.layout.rememberAdaptiveLayoutState

/**
 * 宽屏外壳 —— 全应用**唯一**的一套宽屏装配。
 *
 * - Compact：单栏（内容由调用方铺满整屏，底部导航栏由调用方自己画）；
 * - Medium：左侧紧凑 NavigationRail + 单栏内容；
 * - Expanded：左侧展开 NavigationRail + 双栏（左 [listPane] / 右 [detailPane]）。
 *
 * 双栏复用 [AdaptiveLayout]（可拖拽分隔条 + 左栏比例持久化）。
 * 详情宿主（嵌套 NavHost）由调用方持有并传进来，所以这里不会重建它——
 * 宽度分级切换 / 旋转屏幕都不会丢聊天位置。
 */
@Composable
internal fun AdaptiveShell(
    widthClass: WindowWidthClass,
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    listPane: @Composable () -> Unit,
    detailPane: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    contactsBadgeCount: Int = 0,
) {
    if (widthClass == WindowWidthClass.Compact) {
        listPane()
        return
    }
    val adaptiveState = rememberAdaptiveLayoutState(isTwoPane = widthClass.supportsTwoPane)
    Row(modifier = modifier.fillMaxSize()) {
        NavigationRailBar(
            selectedTab = selectedTab,
            onTabSelected = onTabSelected,
            expanded = widthClass == WindowWidthClass.Expanded,
            tabs = rememberMainTabItems(contactsBadgeCount = contactsBadgeCount),
            modifier = Modifier.fillMaxHeight(),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        ) {
            AdaptiveLayout(
                state = adaptiveState,
                listPane = listPane,
                detailPane = detailPane,
                narrowContent = listPane,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
