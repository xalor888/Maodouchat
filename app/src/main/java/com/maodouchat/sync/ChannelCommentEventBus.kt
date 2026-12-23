package com.maodouchat.sync

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * 进程内频道新评论**提示通道**（hint channel）。
 *
 * 只传递发生新评论的 `channelId`，不承载评论正文；评论列表与正文仍由评论 API 拉取。
 * 使用 `extraBufferCapacity = 16` 与 [BufferOverflow.DROP_OLDEST]，[publish] 通过 `tryEmit`
 * 非阻塞发送，避免同步事件回调受 UI 订阅速度影响。
 */
object ChannelCommentEventBus {
    private val _events = MutableSharedFlow<String>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val events: SharedFlow<String> = _events.asSharedFlow()

    fun publish(channelId: String) {
        if (channelId.isBlank()) return
        _events.tryEmit(channelId)
    }
}
