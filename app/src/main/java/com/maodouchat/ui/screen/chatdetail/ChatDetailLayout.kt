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
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.maodouchat.ui.layout.WindowWidthClassThresholds

internal val ZeroContentWindowInsets = WindowInsets(0, 0, 0, 0)

/** Shell for the chat's existing top bar, snackbar host, and padded content. */
@Composable
internal fun ChatDetailScaffold(
    snackbarHost: @Composable () -> Unit,
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit = {},
    contentWindowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = snackbarHost,
        topBar = topBar,
        bottomBar = bottomBar,
        contentWindowInsets = contentWindowInsets,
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

/**
 * 横屏手机 + IME：收起聊天顶栏，把高度让给消息列表。
 *
 * 411dp 高的手机横屏弹出键盘（IME 约 252dp）时，顶栏 84dp + 输入区 66dp + IME 252dp
 * 已经超过屏高，Scaffold body 只剩个位数 dp，`weight(1f)` 的消息列表被压到 0。
 * 输入时顶栏没有必须保留的操作（返回键先收键盘），收起后 body 拿到状态栏 inset
 * 以上的全部剩余高度，消息列表保持可滚动；键盘收起后顶栏自动回来。
 */
internal fun shouldCollapseChatTopBarForIme(imeVisible: Boolean, windowHeightDp: Int): Boolean =
    imeVisible && windowHeightDp < WindowWidthClassThresholds.MIN_LANDSCAPE_HEIGHT_DP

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
