package com.maodouchat.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController

/**
 * 平板双栏布局入口（历史目的地 `Routes.CHAT_DETAIL_LIST_PANE`）。
 *
 * 宽屏外壳已经统一到主容器 [MainContainer]：宽度分级（Compact / Medium / Expanded）
 * 与双栏接线只有**一套**实现，所以这里不再维护第二份「列表 + 详情」代码，
 * 直接转交主容器——否则平板上会出现两套并存的宽屏实现（列表不同步、样式漂移）。
 *
 * 目的地保留是为了兼容历史深链 / 旧版本跳转；实际渲染与 `Routes.MAIN` 一致。
 */
@Composable
internal fun ChatDetailListPaneRoute(navController: NavHostController) {
    MainContainer(navController = navController)
}
