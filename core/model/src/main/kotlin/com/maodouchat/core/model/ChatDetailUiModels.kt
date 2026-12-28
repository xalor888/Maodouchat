package com.maodouchat.core.model

// 常量

const val DEFAULT_TRANSLATION_LANGUAGE = "中文"
const val SYNCED_UNREAD_SUMMARY_DISPLAY_MAX_AGE_MS = 24L * 60L * 60L * 1_000L

// UI 状态

data class ChatDetailUiState(
    val contact: User = User("", ""),
    val chat: Chat? = null,
    val chatIsGroup: Boolean = false,
    val messages: List<Message> = emptyList(),
    /**
     * 本条消息的出站行因「收件人没有可用加密设备」进入等待态。消息本身仍是 SENDING
     * （outbox 未放弃），这个集合只驱动气泡上的解释文案，不改变送达阶梯。
     */
    val waitingDeviceMessageIds: Set<String> = emptySet(),
    /** 进入聊天时未读起点消息 id（渲染「以下为未读消息」分隔线）。 */
    val unreadSeparatorId: String? = null,
    val isLoadingOlderMessages: Boolean = false,
    val hasMoreOlderMessages: Boolean = false,
    val inputText: String = "",
    /** 已从本地恢复草稿（用户编辑输入后清除）。 */
    val hasSavedDraft: Boolean = false,
    val currentUserId: String = "",
    val currentDeviceId: Int = 1,
    val currentIdentityFingerprint: String = "",
    val isLoading: Boolean = false,
    /**
     * First open-chat history merge has finished (REST success or local fallback).
     * Until then the timeline must stay pinned to the newest bubble: reverseLayout
     * keeps the first painted (older) item when a later, newer tail is prepended.
     */
    val initialTimelineReady: Boolean = false,
    /** 8.52 UX：初次加载失败且无本地缓存时的错误文案（与「还没有消息」空态区分）。 */
    val initialLoadError: String? = null,
    val isRecording: Boolean = false,
    /** 0..1 最新振幅，供录音波形 UI */
    val recordingAmplitude: Float = 0f,
    /** 录音已进行毫秒 */
    val recordingElapsedMs: Long = 0L,
    /** 环形波形快照（最旧->最新） */
    val recordingWaveform: List<Float> = emptyList(),
    /** 发送前试听：本地文件路径 */
    val voicePreviewPath: String? = null,
    val voicePreviewDurationMs: Long = 0L,
    val isSending: Boolean = false,
    /** 当前在途的发送操作计数（文本/内联/附件准备/位置/语音预处理）；所有在途发送与准备中附件结束后 isSending 才回到 false。 */
    val pendingSendCount: Int = 0,
    val isReporting: Boolean = false,
    val identityWarning: String? = null,
    val safetyCode: String? = null,
    val contactIdentityFingerprint: String? = null,
    val trustState: IdentityTrustState = IdentityTrustState.UNKNOWN,
    val showSafetyCodeDialog: Boolean = false,
    val canVerifyIdentity: Boolean = false,
    val deviceSafetyStates: List<DeviceSafetyState> = emptyList(),
    val isLoadingDeviceSafety: Boolean = false,
    val deviceSafetyWarning: String? = null,
    val groupEncryptionWarning: String? = null,
    /** 0.65 新功能：群成员 userId → 角色（OWNER/ADMIN/MEMBER），消息发送者旁渲染群主/管理员徽章。 */
    val memberRoleByUser: Map<String, String> = emptyMap(),
    /** 群成员 userId → 群内昵称（群聊消息发送者显示名优先使用群昵称）。 */
    val memberNicknameByUser: Map<String, String> = emptyMap(),
    val typingContact: String? = null,
    val forwardTargets: List<Chat> = emptyList(),
    val isForwarding: Boolean = false,
    val isContactBlocked: Boolean = false,
    val isBlockingContact: Boolean = false,
    val groupCandidates: List<User> = emptyList(),
    val isUpdatingGroup: Boolean = false,
    val readReceipts: List<ReadReceiptUi> = emptyList(),
    val isLoadingReadReceipts: Boolean = false,
    /** 群聊消息已读人数缓存（messageId → 已读/总数）。 */
    val groupReadCounts: Map<String, ReadCountUi> = emptyMap(),
    /** 频道消息去重阅读数（messageId → 阅读数）；非频道会话为空。 */
    val channelViewCounts: Map<String, Long> = emptyMap(),
    /** 声明式插件消息装饰徽标（messageId → 有序徽标列表）；无匹配插件时为空。 */
    val pluginBadges: Map<String, List<MessagePluginBadge>> = emptyMap(),
    val showAiConsentDialog: Boolean = false,
    val isAiWorking: Boolean = false,
    val aiDraftOriginal: String? = null,
    val aiDraftPreview: String = "",
    val isAiDraftStreaming: Boolean = false,
    val aiDraftStreamErrorCode: String? = null,
    val aiSuggestions: List<String> = emptyList(),
    val isAiReplyStreaming: Boolean = false,
    val aiReplyStreamErrorCode: String? = null,
    val aiSummary: String? = null,
    val aiSummaryScope: AiSummaryScope? = null,
    val aiSummaryMessageCount: Int = 0,
    val showAiSummaryHistory: Boolean = false,
    val isAiSummaryHistoryLoading: Boolean = false,
    val aiSummaryHistory: List<AiSummaryHistoryUi> = emptyList(),
    val groupAiAnswer: String? = null,
    val groupAiQuestion: String = "",
    val groupAiMode: String = "answer",
    val groupAiTasks: List<AiGroupTask> = emptyList(),
    val isSavingGroupAiTasks: Boolean = false,
    val groupAiTasksSaved: Boolean = false,
    val groupAiTaskSaveError: String? = null,
    /** 当前答案是否已触发过「确认分享」，防止连点双发 */
    val groupAiAnswerShared: Boolean = false,
    val unreadAiSummary: String? = null,
    val unreadAiSummaryCount: Int = 0,
    val isUnreadSummaryLoading: Boolean = false,
    val transcribingVoiceMessageIds: Set<String> = emptySet(),
    val translatingMessageIds: Set<String> = emptySet(),
    val analyzingImageMessageIds: Set<String> = emptySet(),
    val aiImageAnalysisResult: String? = null,
    val aiImageAnalysisMode: AiImageAnalysisMode? = null,
    val analyzingFileMessageIds: Set<String> = emptySet(),
    val aiFileAnalysisResult: String? = null,
    val aiFileAnalysisMode: AiFileAnalysisMode? = null,
    val aiFileAnalysisName: String? = null,
    val fileTransferProgress: Map<String, Float> = emptyMap(),
    val fileTransferStates: Map<String, String> = emptyMap(),
    val fileTransferErrors: Map<String, String> = emptyMap(),
    val preparingAttachmentMessageIds: Set<String> = emptySet(),
    val downloadingFileMessageIds: Set<String> = emptySet(),
    val mediaDownloadErrorMessageIds: Set<String> = emptySet(),
    val fileReadyToOpenUri: String? = null,
    val semanticSearchResultIds: List<String> = emptyList(),
    val semanticSearchQuery: String = "",
    val isSemanticSearching: Boolean = false,
    val semanticSearchError: String? = null,
    val navigationTargetMessageId: String? = null,
    val navigationTargetTopicId: String? = null,
    val aiEnabled: Boolean = false,
    val isUpdatingAiSetting: Boolean = false,
    val aiOperations: List<AiOperationUi> = emptyList(),
    /** 群聊中我的角色 OWNER/ADMIN/MEMBER；单聊为空 */
    val myMemberRole: String? = null,
    /** 我在本群的禁言截止时间（0=未禁言）；加载群成员时填充 */
    val myMutedUntil: Long = 0L,
    /** 会话置顶消息（新->旧） */
    val pinnedMessages: List<PinnedMessageDto> = emptyList(),
    val isTogglingPin: Boolean = false,
    /** 1:1 阅后即焚秒数；0=关；群聊始终 0 */
    val disappearingMessageSeconds: Int = 0,
    val isUpdatingDisappearing: Boolean = false,
    /** 本会话待发的本地定时文本 */
    val scheduledMessages: List<ScheduledMessage> = emptyList(),
    val scheduledInfoMessage: String? = null,
    /** 导出聊天结果提示（成功/空/失败） */
    val exportInfoMessage: String? = null,
    /** 本地会话 PIN 锁：是否已设置；null=尚未查询 */
    val isChatLocked: Boolean? = null,
    /** 本次进入会话是否已通过 PIN（进程内有效） */
    val isChatUnlocked: Boolean = false,
    val chatLockInfoMessage: String? = null,
    /** 当前打开的是密聊会话（chatType=SECRET）；null=尚未判定 */
    val isSecretChat: Boolean? = null,
    val secretChatInfoMessage: String? = null,
    /** 从普通单聊「发起密聊」成功后，导航到新的密聊会话。 */
    val openedSecretChatId: String? = null,
    /** 通用错误提示（功能禁用 / 操作失败），消费后清空 */
    val errorMessage: String? = null,
    /** 通用信息提示（操作成功），消费后清空 */
    val infoMessage: String? = null,
    /** Composer: next message is silent (no peer push). */
    val silentSend: Boolean = false,
    /** Active outbound live-location session (this device). */
    val activeLiveLocationMessageId: String? = null,
    val activeLiveLocationSessionId: String? = null,
    val activeLiveLocationUntil: Long? = null,
    /** Secret chat has a cached sealed-sender certificate for outbound. */
    val sealedSenderReady: Boolean = false,
    val sealedSenderExpiresInSec: Long = 0L,
    /** 本会话已入群/私聊的 bot 斜杠命令（明文 inbox，不碰成员密文）。 */
    val botCommands: List<BotCommandItem> = emptyList(),
    /**
     * 回复话题串·回复数徽章：messageId → 直接回复条数。来自本地 Room 一次 GROUP BY
     * 批量查询，0 条不出现在结果里（不显示徽章）。收到/发出都算。
     */
    val replyCounts: Map<String, Int> = emptyMap(),
    /** 当前打开的话题串根消息 id；null = 未打开串。 */
    val threadRootMessageId: String? = null,
    /** 话题串整串消息（根 + 后代，时间升序）；打开串时填充。 */
    val threadMessages: List<Message> = emptyList()
)

/** 开始一次在途发送（文本/内联/附件准备/位置/语音预处理）：递增 [ChatDetailUiState.pendingSendCount] 并置 [ChatDetailUiState.isSending] 为 true。 */
fun ChatDetailUiState.beginSend(): ChatDetailUiState =
    copy(
        pendingSendCount = pendingSendCount + 1,
        isSending = true,
    )

/** 结束一次已调用 [beginSend] 的在途发送：递减 [ChatDetailUiState.pendingSendCount] 并按剩余在途发送与准备中附件重算 [ChatDetailUiState.isSending]。 */
fun ChatDetailUiState.endSend(): ChatDetailUiState {
    val nextPending = (pendingSendCount - 1).coerceAtLeast(0)
    return copy(
        pendingSendCount = nextPending,
        isSending = nextPending > 0 || preparingAttachmentMessageIds.isNotEmpty(),
    )
}
