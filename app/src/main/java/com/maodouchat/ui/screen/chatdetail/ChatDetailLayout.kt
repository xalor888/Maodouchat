package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/** Shell for the chat's existing top bar, snackbar host, and padded content. */
@Composable
internal fun ChatDetailScaffold(
    snackbarHost: @Composable () -> Unit,
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = snackbarHost,
        topBar = topBar,
        bottomBar = bottomBar,
        content = content,
    )
}

/**
 * 输入区贴底容器（Scaffold.bottomBar 的内容）。
 *
 * 不能把输入区留在 body 的 `imePadding()` Column 里：横屏 IME 会把整列压到比输入区自然高度
 * 还矮（411dp 屏只剩 ~59dp），Column 按剩余高度测量非 weight 子项，输入框会被压成 0 高度，
 * 整块输入栏不绘制。作为 bottomBar 后输入区按自身高度测量，Scaffold 再把它的高度计入
 * content 的 bottom padding，时间线自然让位——竖屏/无键盘时的几何与修复前逐 dp 一致。
 *
 * 底部 inset 取 IME 与导航栏的 union（逐边取大，不是相加）：本机实测键盘画到屏幕最底部
 * （手势条压在键盘上），`WindowInsets.ime` 已包含导航栏区域；即使导航栏仍报 24dp，union
 * 也不会重复叠加。键盘收起时 union 只剩导航栏 inset，不会多出下边距。
 * 两个参数可注入仅为测试（默认取真实 insets）。
 */
@Composable
internal fun ChatDetailComposerBottomBar(
    modifier: Modifier = Modifier,
    imeInsets: WindowInsets = WindowInsets.ime,
    navigationBarInsets: WindowInsets = WindowInsets.navigationBars,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(imeInsets.union(navigationBarInsets)),
        content = content,
    )
}

/** Fixed timeline viewport that preserves the overlay coordinate space used by chat controls. */
@Composable
internal fun ChatTimelinePane(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier,
        content = content,
    )
}
