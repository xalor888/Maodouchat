package com.maodouchat.ui.screen.chatdetail

import androidx.compose.runtime.Immutable
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessagePluginBadge
import com.maodouchat.core.model.ReadCountUi
import com.maodouchat.domain.conversation.ChatItem
import com.maodouchat.ui.theme.MotionSettings

/**
 * 单条时间线 item 的输入快照（1.369 渲染性能）。
 *
 * 此前 `ChatDetailTimelineItem` 直接收整块 `ChatDetailUiState`（119 个字段、28 个集合），
 * 而 `ChatDetailUiState` 在 `core/model` 里不能加 `@Immutable`
 * （`ArchitectureTest.coreAndDomainMustNotDependOnAndroid` 禁止 core/domain 依赖任何
 * `androidx` 类，含 `androidx.compose.runtime.Immutable`），编译器因此判它 unstable：
 * unstable 参数一律视为变化，composable 无法跳过。
 *
 * 结果就是：输入框每敲一个字符 → `ChatDetailUiState.inputText` 变化 → 整个 state 变化 →
 * 所有可见气泡逐条重组。这是「输入卡顿」的直接来源。
 *
 * 这里把 item 真正读的字段收进一个 app 层可标注 `@Immutable` 的 holder：
 * - 输入文本不在其中，敲键盘不再改变任何行的入参；
 * - 所有字段都是只读快照，state 每次更新整体替换、从不原地改（已核查：
 *   无 `messages.add/remove` 之类的原地修改）。
 *
 * 稳定性由 `ChatDetailTimelineRowStabilityTest` 以「值相等的新实例不触发重组」断言。
 */
@Immutable
internal data class ChatDetailTimelineRowInputs(
    val currentUserId: String = "",
    val chatId: String? = null,
    val chatIsGroup: Boolean = false,
    val isGroupChat: Boolean = false,
    val isChannelChat: Boolean = false,
    val isSecretChat: Boolean = false,
    val myMemberRole: String? = null,
    val hasMoreOlderMessages: Boolean = false,
    val messages: List<Message> = emptyList(),
    val messagesById: Map<String, Message> = emptyMap(),
    val memberRoleByUser: Map<String, String> = emptyMap(),
    val groupReadCounts: Map<String, ReadCountUi> = emptyMap(),
    /** 频道消息去重阅读数：messageId → 阅读数（非频道为空）。 */
    val channelViewCounts: Map<String, Long> = emptyMap(),
    /** Local per-channel toggle for rendering author signatures beneath channel posts. */
    val channelSignMessages: Boolean = false,
    /** Local per-channel toggle for appending role titles in author signatures. */
    val channelIncludeCustomTitle: Boolean = true,
    /** 声明式插件消息装饰徽标：messageId → 有序徽标列表（无插件时为空）。 */
    val pluginBadges: Map<String, List<MessagePluginBadge>> = emptyMap(),
    /** 可验证 `mw/1` 文本水印徽标：messageId → 验签元数据 UI 模型（无命中时为空）。 */
    val watermarkBadges: Map<String, WatermarkBadgeUi> = emptyMap(),
    val waitingDeviceMessageIds: Set<String> = emptySet(),
    val transcribingVoiceMessageIds: Set<String> = emptySet(),
    val translatingMessageIds: Set<String> = emptySet(),
    val preparingAttachmentMessageIds: Set<String> = emptySet(),
    val mediaDownloadErrorMessageIds: Set<String> = emptySet(),
    val fileTransferProgress: Map<String, Float> = emptyMap(),
    val fileTransferStates: Map<String, String> = emptyMap(),
    val fileTransferErrors: Map<String, String> = emptyMap(),
    // 选中集不在这里：它在 item lambda 里被读会让「选中一行」失效所有可见行。
    // 行内改为按 `ChatDetailDraftState.selection`（State 句柄）建按 id 的 derivedStateOf，
    // 见 docs/render-performance.md §11。
    val messageSelectionMode: Boolean = false,
    val animatingMessageId: String? = null,
    /** 已按当前搜索命中算好的消息 id，行内不再持有整个搜索结果列表。 */
    val searchHitMessageId: String? = null,
    val navigationHighlightMessageId: String? = null,
    val localSafetyEnabled: Boolean = false,
    val dismissedSafetyMessageIds: Set<String> = emptySet(),
    val allItems: List<ChatItem> = emptyList(),
    val motion: MotionSettings? = null,
    /** 回复话题串·回复数徽章：messageId → 直接回复条数（0 条不显示）。 */
    val replyCounts: Map<String, Int> = emptyMap(),
) {
    companion object {
        /**
         * 从整块 state 提取行内真正读取的字段。`searchHitMessageId` 由调用方传入，
         * 因为命中计算同时依赖搜索索引与导航高亮。
         */
        fun from(
            state: ChatDetailUiState,
            messageSelectionMode: Boolean,
            animatingMessageId: String?,
            searchHitMessageId: String?,
            navigationHighlightMessageId: String?,
            localSafetyEnabled: Boolean,
            dismissedSafetyMessageIds: Set<String>,
            messagesById: Map<String, Message>,
            allItems: List<ChatItem>,
            motion: MotionSettings,
            watermarkBadges: Map<String, WatermarkBadgeUi> = emptyMap(),
            channelSignMessages: Boolean = false,
            channelIncludeCustomTitle: Boolean = true,
        ): ChatDetailTimelineRowInputs = ChatDetailTimelineRowInputs(
            currentUserId = state.currentUserId,
            chatId = state.chat?.id,
            chatIsGroup = state.chatIsGroup,
            isGroupChat = state.chat?.isGroup == true,
            isChannelChat = state.chat?.isChannel == true,
            isSecretChat = state.isSecretChat == true,
            myMemberRole = state.myMemberRole,
            hasMoreOlderMessages = state.hasMoreOlderMessages,
            messages = state.messages,
            messagesById = messagesById,
            memberRoleByUser = state.memberRoleByUser,
            groupReadCounts = state.groupReadCounts,
            channelViewCounts = state.channelViewCounts,
            channelSignMessages = channelSignMessages,
            channelIncludeCustomTitle = channelIncludeCustomTitle,
            pluginBadges = state.pluginBadges,
            watermarkBadges = watermarkBadges,
            waitingDeviceMessageIds = state.waitingDeviceMessageIds,
            transcribingVoiceMessageIds = state.transcribingVoiceMessageIds,
            translatingMessageIds = state.translatingMessageIds,
            preparingAttachmentMessageIds = state.preparingAttachmentMessageIds,
            mediaDownloadErrorMessageIds = state.mediaDownloadErrorMessageIds,
            fileTransferProgress = state.fileTransferProgress,
            fileTransferStates = state.fileTransferStates,
            fileTransferErrors = state.fileTransferErrors,
            messageSelectionMode = messageSelectionMode,
            animatingMessageId = animatingMessageId,
            searchHitMessageId = searchHitMessageId,
            navigationHighlightMessageId = navigationHighlightMessageId,
            localSafetyEnabled = localSafetyEnabled,
            dismissedSafetyMessageIds = dismissedSafetyMessageIds,
            allItems = allItems,
            motion = motion,
            replyCounts = state.replyCounts,
        )
    }
}
