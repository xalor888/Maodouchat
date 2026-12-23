package com.maodouchat.sync

import android.util.Log
import com.maodouchat.core.realtime.SyncEvent
import com.maodouchat.core.realtime.SyncEventKind
import com.maodouchat.core.realtime.SyncEventListener
import kotlinx.coroutines.CancellationException

/**
 * 将 Phase 4 统一事件流指针（[SyncEvent]）桥接到既有 V2 会话收敛能力。
 *
 * 严格保持既有消息投递语义：
 * - [SyncEventKind.MESSAGE] / [SyncEventKind.GROUP_MESSAGE] 的 `payloadRef` 只是 messageId 指针，
 *   此处不解密、不写库，仅触发既有的设备 inbox 收敛入口；
 * - [SyncEventKind.CHANNEL_COMMENT] 只做轻量提示（频道有新评论），同样不解密、不写库；
 * - [SyncEventKind.PRESENCE] / [SyncEventKind.CONVERSATION] 仅记录日志或触发轻量内存刷新，
 *   不新增数据库写入；
 * - 吞掉可预期的 [Exception] 并记录日志，避免单次唤醒/刷新异常卡死游标推进；
 *   [CancellationException] 与不可恢复的 [Error] 原样上抛。
 */
internal class AppSyncEventListener(
    private val onWakeInbox: () -> Unit,
    private val onPresenceEvent: (SyncEvent) -> Unit = {},
    private val onConversationEvent: (SyncEvent) -> Unit = {},
    private val onChannelCommentEvent: (SyncEvent) -> Unit = {},
    private val logDebug: (String) -> Unit = { message -> Log.d(TAG, message) },
    private val logWarn: (String, Throwable) -> Unit = { message, error -> Log.w(TAG, message, error) },
) : SyncEventListener {

    override suspend fun onEvent(event: SyncEvent) {
        try {
            when (event.kind) {
                SyncEventKind.MESSAGE,
                SyncEventKind.GROUP_MESSAGE,
                -> {
                    logDebug("sync event wake inbox kind=${event.kind} pts=${event.pts} ref=${event.payloadRef}")
                    onWakeInbox()
                }
                SyncEventKind.PRESENCE -> {
                    logDebug("sync event presence pts=${event.pts} ref=${event.payloadRef}")
                    onPresenceEvent(event)
                }
                SyncEventKind.CONVERSATION -> {
                    logDebug("sync event conversation pts=${event.pts} conversationId=${event.conversationId} ref=${event.payloadRef}")
                    onConversationEvent(event)
                }
                SyncEventKind.CHANNEL_COMMENT -> {
                    logDebug("sync event channel comment pts=${event.pts} conversationId=${event.conversationId} ref=${event.payloadRef}")
                    onChannelCommentEvent(event)
                }
                else -> {
                    logDebug("sync event ignored kind=${event.kind} pts=${event.pts}")
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            logWarn("sync event handling failed kind=${event.kind} pts=${event.pts}", error)
        }
    }

    private companion object {
        const val TAG = "AppSyncEventListener"
    }
}
