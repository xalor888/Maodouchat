package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessagePluginBadge
import com.maodouchat.core.model.ReadCountUi

data class ChatMessageRowState(
    val message: Message,
    val isOwn: Boolean,
    val showAvatar: Boolean,
    val showSenderName: Boolean = false,
    val isGroupEdge: Boolean = true,
    val senderName: String?,
    val replyToPreview: ReplyPreview?,
    val isSearchHit: Boolean,
    val animateEntry: Boolean,
    val isAnimatingRemoval: Boolean,
    val isSelected: Boolean,
    val selectionMode: Boolean,
    val currentUserId: String,
    val isVoiceTranscribing: Boolean,
    val isTranslating: Boolean,
    val fileTransferProgress: Float?,
    val fileTransferState: String?,
    val fileTransferError: String?,
    val mediaDownloadFailed: Boolean,
    val safetyWarning: String?,
    val isGroupChat: Boolean = false,
    /** 群聊发送消息下方的已读进度环数据。 */
    val groupReadCount: ReadCountUi? = null,
    /** 0.65 新功能：发送者群内角色（OWNER/ADMIN），渲染名字旁徽章。 */
    val memberRole: String? = null,
    val secretChatId: String? = null,
    /** 收件人暂无可用设备：气泡下方显示解释，避免看起来像永久发送失败。 */
    val waitingForDevice: Boolean = false,
    /** 回复话题串：该根消息的直接回复条数（0 = 不显示徽章）。 */
    val replyCount: Int = 0,
    /** 频道消息去重阅读数（null = 不展示，非频道或尚未拉取）。 */
    val channelViewCount: Long? = null,
    /** Optional channel post author signature footnote (null when disabled or non-channel). */
    val channelPostSignature: String? = null,
    /** 声明式插件消息装饰徽标（空列表 = 不组合徽标行，零额外 scope）。 */
    val pluginBadges: List<MessagePluginBadge> = emptyList(),
)
