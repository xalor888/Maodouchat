package com.maodouchat.sync

import android.util.Log
import com.maodouchat.core.realtime.SyncEvent
import com.maodouchat.core.realtime.SyncEventKind
import com.maodouchat.core.realtime.SyncPayloadRef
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
    private val onChannelPublisherSettingsEvent: (SyncEvent) -> Unit = {},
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
                    logDebug(
                        "sync event conversation pts=${event.pts} conversationId=${event.conversationId} " +
                            "subtype=${conversationSubtype(event.payloadRef)} ref=${event.payloadRef}",
                    )
                    onConversationEvent(event)
                }
                SyncEventKind.CHANNEL_COMMENT -> {
                    logDebug("sync event channel comment pts=${event.pts} conversationId=${event.conversationId} ref=${event.payloadRef}")
                    onChannelCommentEvent(event)
                }
                SyncEventKind.CHANNEL_PUBLISHER_SETTINGS -> {
                    logDebug("sync event channel publisher settings pts=${event.pts} conversationId=${event.conversationId} ref=${event.payloadRef}")
                    onChannelPublisherSettingsEvent(event)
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

    companion object {
        private const val TAG = "AppSyncEventListener"

    /**
         * 把 `payloadRef` 映射成可读子类型，便于排查「为什么这个会话没刷新」。
         *
         * 用 [SyncPayloadRef] 常量而不是字面量：这些字符串与**服务端 `UserEventPayloadRef` 逐字对齐**
         * 并由 `scripts/check-event-kind-alignment.py` 在 CI 强制校验，改名会立刻失败。
         *
         * 注意：目前**只用于日志**。会话列表走 Room `Flow`（无需缓存失效），会话内容靠快照失效，
         * 因此还不需要按子类型做差异化行为；将来若要「成员变更提示」等 UI，从这里扩展即可。
         */
            internal fun conversationSubtype(payloadRef: String?): String = when (payloadRef) {
            SyncPayloadRef.MEMBERSHIP_CHANGED -> "membership_changed"
            SyncPayloadRef.METADATA_CHANGED -> "metadata_changed"
            SyncPayloadRef.CREATED -> "created"
            SyncPayloadRef.PRESENCE -> "presence"
            null -> "none"
            else -> "unknown"
        }
    }
}
