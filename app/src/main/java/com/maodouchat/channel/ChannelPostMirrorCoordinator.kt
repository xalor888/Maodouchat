package com.maodouchat.channel

import android.util.Log
import com.maodouchat.domain.groups.ChannelPostDiscussionMirrorPolicy

/**
 * 频道新帖 → 讨论群镜像的**执行层**（B8）。
 *
 * 决策逻辑在 domain 的 [ChannelPostDiscussionMirrorPolicy]（纯函数、可单测）；本类只负责
 * 「取开关 → 决策 → 调发送器 → 吞掉异常」这段胶水，便于在发帖成功后一行接入。
 *
 * ## 三条硬约束
 *
 * 1. **绝不影响发帖**：任何异常（含发送失败）都被吞掉并记日志——镜像失败不能让用户以为帖子没发出去；
 * 2. **失败不重试**：镜像是一次性提示，重试只会让群里出现重复消息；
 * 3. **不缓存队列**：进程被回收就丢了，这比「稍后发到群里」更符合预期（用户没有要求离线镜像）。
 *
 * ## 待接线（诚实标注）
 *
 * 目前**没有调用方**，而且这是**架构性**的而非"还没接"：客户端没有频道发帖界面——频道帖子由
 * bot / 服务端以 service message 发布（`grep -rn "ChatType.CHANNEL" app/src/main/java` 无命中）。
 * 可行的接法有两条（见 `docs/rescue-roadmap.md` B8）：① bot 在发帖后用自己的群通道镜像；
 * ② 客户端在帖子详情提供「分享到讨论群」手动入口。**不要为了"接线"而虚构一个不存在的发帖回调。**
 */
class ChannelPostMirrorCoordinator(
    private val mirrorEnabled: () -> Boolean,
    private val discussionGroupId: String?,
    private val senderIsChannelAdmin: Boolean,
    private val translate: (String) -> String,
    private val sendGroupMessage: suspend (groupId: String, text: String) -> Result<Unit>,
    private val logWarn: (String) -> Unit = { message -> runCatching { Log.w(TAG, message) } },
) {
    /**
     * 发帖成功后调用。返回实际执行的决策（便于调用方测试与埋点），**永不抛异常**。
     */
    suspend fun onPostPublished(postPreview: String?): ChannelPostDiscussionMirrorPolicy.Decision {
        val decision = ChannelPostDiscussionMirrorPolicy.decide(
            mirrorEnabled = mirrorEnabled(),
            discussionGroupId = discussionGroupId,
            postPreview = postPreview,
            senderIsChannelAdmin = senderIsChannelAdmin,
            translate = translate,
        )
        if (decision !is ChannelPostDiscussionMirrorPolicy.Decision.Mirror) return decision
        try {
            sendGroupMessage(decision.groupId, decision.text)
                .onFailure { error -> logWarn("channel post mirror failed: ${error.javaClass.simpleName}") }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: Exception) {
            logWarn("channel post mirror threw: ${error.javaClass.simpleName}")
        }
        return decision
    }

    private companion object {
        const val TAG = "ChannelPostMirror"
    }
}
