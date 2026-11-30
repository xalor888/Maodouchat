package com.maodouchat.ui.screen.chatlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * 会话列表的「回到前台刷新 + 公共状态横幅」副作用簇（从 `ChatListScreen.kt` 拆出，纯搬移）。
 *
 * 前台恢复时刷新未读优先级 / 锁定会话 / 密聊 / 公告 / 定时消息计数；
 * 首次进入时拉一次公共状态横幅。
 */
@Composable
internal fun ChatListScreenRefresh(
    viewModel: ChatListViewModel,
    onPublicBannerChange: (String?) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshUnreadPriorityPreference()
                viewModel.refreshLockedChats()
                viewModel.refreshSecretChats()
                viewModel.refreshOnForeground()
                viewModel.refreshAnnouncements()
                viewModel.refreshScheduledCounts()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        onPublicBannerChange(fetchPublicStatusBanner(context))
        viewModel.refreshSecretChats()
        viewModel.refreshLockedChats()
    }
}
