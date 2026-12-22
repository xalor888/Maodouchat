package com.maodouchat.ui.screen.chatdetail

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.BotCommandItem
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.User
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.RuntimeFlags
import com.maodouchat.domain.messaging.MentionPolicy
import kotlinx.coroutines.flow.filter

/**
 * 输入栏总装（G112 从 `ChatDetailComponents.kt` 拆出，原 267 行）。
 *
 * `ComposerPane` 是聊天页底部输入区的编排层：把 G89–G97 拆出的九个子组件
 * 按「面板开关 → 覆盖层 → 主操作行」的顺序组装起来，并持有它们共用的派生状态
 * （`mentionQuery` / `mentionCandidates` / `everyoneLabel` / `attachmentDisabledText`）
 * 与 `composerState` 的七个开关。
 *
 * 真正的 UI 实现已全部外移：
 * - `ChatDetailComposerInput`（输入框本体，G95）
 * - `ChatDetailComposerMainRow`（主操作行，G97）
 * - `ChatDetailComposerOverlays`（覆盖层编排，G96）
 * - `ChatDetailMentionPicker`（@提及候选，G89）
 * - `ChatDetailComposerPickers`（slash + @AI 命令条，G90）
 * - `ChatDetailAttachMenu`（附件菜单，G91）
 * - `ChatDetailVoiceAndSendBar`（语音/发送条，G93）
 * - `ChatDetailAiStatusStrip`（AI 状态条，G92）
 * - `ChatDetailAiEntryMenu`（AI 入口菜单，G94）
 *
 * 拆解约束：不抓任何全局单例、不读数据库、不 import `MaodouchatApp`。
 * 纯搬移，不改判断。
 */

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
@SuppressLint("LocalContextGetResourceValueCall") // 资源字符串均在回调/协程内读取，非组合作用域
internal fun ComposerPane(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    onScheduleSend: () -> Unit = {},
    onSendImage: () -> Unit,
    onSendViewOnceImage: () -> Unit = {},
    onSendSpoilerImage: () -> Unit = {},
    onPasteFromClipboard: () -> Unit = {},
    onSendVideo: () -> Unit,
    onSendFile: () -> Unit,
    /** 拍照：直接调起系统相机。 */
    onSendCamera: () -> Unit = {},
    /** 多选待发附件条（null = 当前没有待发附件，条不渲染）。 */
    pendingMedia: ChatDetailPendingMediaUi? = null,
    onSendGif: () -> Unit,
    onSendSticker: (String) -> Unit,
    onSendLocation: () -> Unit,
    onSendLiveLocation: () -> Unit = {},
    onRecordStart: () -> Unit,
    onRecordStop: () -> Unit,
    onRecordCancel: () -> Unit,
    isRecording: Boolean,
    isAiWorking: Boolean,
    isAiDraftStreaming: Boolean,
    aiSuggestions: List<String>,
    isAiReplyStreaming: Boolean,
    aiReplyStreamErrorCode: String?,
    onAiRewrite: (mode: String, targetLanguage: String?) -> Unit,
    onAiSuggestReplies: (tone: String) -> Unit,
    onAiSummarize: () -> Unit,
    onOpenAiSummaryHistory: () -> Unit,
    onOpenAiTasks: () -> Unit,
    onOpenConversationProfile: () -> Unit = {},
    onOpenWeeklyReport: () -> Unit = {},
    onEmotionReply: () -> Unit = {},
    onOpenMessageClassify: () -> Unit = {},
    onAiSuggestionClick: (String) -> Unit,
    onClearAiSuggestions: () -> Unit,
    onCancelAiReplyStream: () -> Unit,
    onRetryAiReplyStream: () -> Unit,
    aiEnabled: Boolean,
    isUpdatingAiSetting: Boolean,
    onAiEnabledChange: (Boolean) -> Unit,
    isGroupChat: Boolean,
    isChannelChat: Boolean = false,
    onSendNudge: () -> Unit = {},
    mentionParticipants: List<User> = emptyList(),
    currentUserId: String = "",
    /** 仅群主/管理员可选「@所有人」候选。 */
    canMentionEveryone: Boolean = true,
    attachmentsEnabled: Boolean = true,
    disabledAttachmentMessage: String? = null,
    silentSend: Boolean = false,
    onToggleSilentSend: () -> Unit = {},
    isSending: Boolean = false,
    /** 只读模式（广播频道订阅者）：隐藏输入区，显示单向广播提示。 */
    readOnly: Boolean = false,
    readOnlyMessage: String? = null,
    /** 密聊会话：禁用会话画像/周报等本地 AI 聚合（结果不应落可搜索缓存）。 */
    isSecretChat: Boolean = false,
    /** 发送名片，转发目标列表与回调（ChatInputBar 无 viewModel 引用）。 */
    contactCardTargets: List<Chat> = emptyList(),
    onLoadForwardTargets: () -> Unit = {},
    onSendContactCard: (userId: String, displayName: String) -> Unit = { _, _ -> },
    botCommands: List<BotCommandItem> = emptyList(),
    onOpenInlineBot: (() -> Unit)? = null,
    composerState: ComposerState = rememberComposerState(),
    editMessage: Message? = null,
    editDraft: String = "",
    onEditDraftChange: (String) -> Unit = {},
    onSaveEdit: () -> Unit = {},
    onCancelEdit: () -> Unit = {},
) {
    var showAttachMenu by composerState.attachMenu
    var showExpressionPanel by composerState.expressionPanel
    var expressionMode by composerState.expressionMode
    var showAiMenu by composerState.aiMenu
    var showDraftTranslationLanguages by composerState.translationLanguages
    var showQuickPhrases by composerState.quickPhrases
    var showContactCardPicker by composerState.contactCardPicker
    // 表情面板点 emoji：送到输入框光标处插入（而非直接拼到文本末尾）。
    // 由输入框消费后清空，避免同一个 emoji 连点两次时第二次不生效。
    var pendingEmojiInsert by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val attachmentDisabledText = disabledAttachmentMessage ?: stringResource(R.string.chat_attachment_unsupported)
    val effectiveValue = if (editMessage != null) editDraft else value
    val effectiveOnValueChange: (String) -> Unit = if (editMessage != null) onEditDraftChange else onValueChange
    val effectiveOnSend: () -> Unit = if (editMessage != null) onSaveEdit else onSend
    val mentionQuery = remember(effectiveValue, isGroupChat) {
        if (RuntimeFlags.isEnabled(context, RuntimeFlags.MENTIONS) &&
            MentionPolicy.shouldShowPicker(effectiveValue, isGroupChat)
        ) {
            MentionPolicy.activeQuery(effectiveValue)
        } else null
    }
    val mentionCandidates = remember(mentionQuery, mentionParticipants, currentUserId) {
        val q = mentionQuery ?: return@remember emptyList()
        MentionPolicy.filterCandidates(
            participants = mentionParticipants,
            currentUserId = currentUserId,
            filter = q.filter,
            includeEveryone = canMentionEveryone,
        )
    }
    val everyoneLabel = stringResource(R.string.chat_mention_everyone)
    BackHandler(enabled = showAttachMenu || showExpressionPanel || showAiMenu || showQuickPhrases) {
        composerState.dismissTopPanel()
    }

    if (showDraftTranslationLanguages) {
        TranslationLanguageDialog(
            onDismiss = { showDraftTranslationLanguages = false },
            onSelect = { language ->
                showDraftTranslationLanguages = false
                onAiRewrite("translate", language)
            }
        )
    }

    // 外层 Column 已 imePadding()，这里再去 navigationBarsPadding 会在键盘弹出时叠出
    // 双份空隙（ime inset 已含导航栏高度）；改为仅保留背景色，insets 由外层统一处理
    // ChatInputBar 画在 layerBackdrop 采样层内部。对同一层 drawBackdrop 会让
    // RenderThread prepareTree 无限递归（SIGSEGV stack overflow，打开任意会话即崩）。
    // 输入栏只用不透明表面；顶栏仍可安全采样，因为它在 Scaffold.topBar 外层。
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = MaodouDesign.Radius.card, topEnd = MaodouDesign.Radius.card))
            .background(MaterialTheme.colorScheme.surface)
    ) {
        if (readOnly) {
            // 广播频道订阅者：单向只读，仅显示提示条
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = MaodouDesign.Spacing.rowGutter, vertical = MaodouDesign.Spacing.rowGutter)
            ) {
                Icon(Icons.Outlined.Campaign, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(MaodouDesign.Size.iconDense))
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                Text(
                    readOnlyMessage ?: stringResource(R.string.chat_channel_read_only),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalChatPalette.current.textSecondary,
                    modifier = Modifier.weight(1f)
                )
            }
            return@Column
        }
        // AI 状态条（88 行）抽到 ChatDetailAiStatusStrip.kt，纯搬移不改判断。
        ChatDetailAiStatusStrip(
            isAiReplyStreaming = isAiReplyStreaming,
            isAiWorking = isAiWorking,
            isAiDraftStreaming = isAiDraftStreaming,
            aiSuggestions = aiSuggestions,
            aiReplyStreamErrorCode = aiReplyStreamErrorCode,
            onSuggestionClick = onAiSuggestionClick,
            onCancelStream = onCancelAiReplyStream,
            onRetryStream = onRetryAiReplyStream,
            onClearSuggestions = onClearAiSuggestions,
        )

        if (editMessage != null) {
            ComposerEditingStrip(
                originalPreview = editMessage.parsedContent(),
                onCancel = onCancelEdit,
            )
        }

        // 附件菜单（带动画）
        // 输入框覆盖层编排（126 行）抽到 ChatDetailComposerOverlays.kt，纯搬移不改判断。
        ChatDetailComposerOverlays(
            value = effectiveValue,
            onValueChange = effectiveOnValueChange,
            onInsertEmoji = { pendingEmojiInsert = it },
            isGroupChat = isGroupChat,
            isChannelChat = isChannelChat,
            aiEnabled = aiEnabled,
            attachmentsEnabled = attachmentsEnabled,
            disabledMessage = attachmentDisabledText,
            isSecretChat = isSecretChat,
            isSending = isSending,
            isAiWorking = isAiWorking,
            isUpdatingAiSetting = isUpdatingAiSetting,
            silentSend = silentSend,
            currentUserId = currentUserId,
            botCommands = botCommands,
            contactCardTargets = contactCardTargets,
            showExpressionPanel = showExpressionPanel,
            showAttachMenu = showAttachMenu,
            showQuickPhrases = showQuickPhrases,
            showContactCardPicker = showContactCardPicker,
            showAiMenu = showAiMenu,
            showDraftTranslationLanguages = showDraftTranslationLanguages,
            expressionMode = expressionMode,
            mentionQuery = mentionQuery,
            mentionCandidates = mentionCandidates,
            everyoneLabel = everyoneLabel,
            onExpressionModeChange = { expressionMode = it },
            onToggleExpressionPanel = { composerState.toggleExpressionPanel() },
            onDismissExpressionPanel = { showExpressionPanel = false },
            onToggleAttachMenu = { composerState.toggleAttachMenu() },
            onDismissAttachMenu = { showAttachMenu = false },
            onOpenQuickPhrases = { composerState.openQuickPhrases() },
            onDismissQuickPhrases = { showQuickPhrases = false },
            onOpenContactCardPicker = { composerState.openContactCardPicker() },
            onDismissContactCardPicker = { showContactCardPicker = false },
            onOpenInlineBot = onOpenInlineBot,
            onOpenAiMenu = { showAiMenu = true },
            onDismissAiMenu = { showAiMenu = false },
            onOpenTranslationLanguages = { showDraftTranslationLanguages = true },
            onDismissTranslationLanguages = { showDraftTranslationLanguages = false },
            onSendImage = onSendImage,
            onSendViewOnceImage = onSendViewOnceImage,
            onSendSpoilerImage = onSendSpoilerImage,
            onPasteFromClipboard = onPasteFromClipboard,
            onSendVideo = onSendVideo,
            onSendFile = onSendFile,
            onSendCamera = onSendCamera,
            pendingMedia = pendingMedia,
            onSendGif = onSendGif,
            onSendSticker = onSendSticker,
            onSendLocation = onSendLocation,
            onSendLiveLocation = onSendLiveLocation,
            onSendNudge = onSendNudge,
            onRecordStart = onRecordStart,
            onScheduleSend = onScheduleSend,
            onToggleSilentSend = onToggleSilentSend,
            onSendContactCard = onSendContactCard,
            onSend = effectiveOnSend,
            onRewrite = onAiRewrite,
            onSuggestReplies = onAiSuggestReplies,
            onSummarize = onAiSummarize,
            onOpenConversationProfile = onOpenConversationProfile,
            onOpenWeeklyReport = onOpenWeeklyReport,
            onEmotionReply = onEmotionReply,
            onOpenAiSummaryHistory = onOpenAiSummaryHistory,
            onOpenMessageClassify = onOpenMessageClassify,
            onOpenAiTasks = onOpenAiTasks,
            onAiEnabledChange = onAiEnabledChange,
            onLoadForwardTargets = onLoadForwardTargets,
        )
        // 主操作行（81 行）抽到 ChatDetailComposerMainRow.kt，纯搬移不改判断。
        ChatDetailComposerMainRow(
            value = effectiveValue,
            onValueChange = effectiveOnValueChange,
            pendingInsert = pendingEmojiInsert,
            onInsertConsumed = { pendingEmojiInsert = null },
            isGroupChat = isGroupChat,
            aiEnabled = aiEnabled,
            isSecretChat = isSecretChat,
            attachmentsEnabled = attachmentsEnabled,
            disabledMessage = attachmentDisabledText,
            isRecording = isRecording,
            isSending = isSending,
            silentSend = silentSend,
            isAiWorking = isAiWorking,
            isUpdatingAiSetting = isUpdatingAiSetting,
            showAiMenu = showAiMenu,
            showDraftTranslationLanguages = showDraftTranslationLanguages,
            onToggleAttachMenu = { composerState.toggleAttachMenu() },
            onToggleExpressionPanel = { composerState.toggleExpressionPanel() },
            onDismissAiMenu = { showAiMenu = false },
            onOpenTranslationLanguages = { showDraftTranslationLanguages = true },
            onSendImage = onSendImage,
            onSendViewOnceImage = onSendViewOnceImage,
            onSendSpoilerImage = onSendSpoilerImage,
            onPasteFromClipboard = onPasteFromClipboard,
            onSendVideo = onSendVideo,
            onSendFile = onSendFile,
            onSendGif = onSendGif,
            onSendSticker = onSendSticker,
            onSendLocation = onSendLocation,
            onSendLiveLocation = onSendLiveLocation,
            onSendNudge = onSendNudge,
            onRecordStart = onRecordStart,
            onRecordStop = onRecordStop,
            onRecordCancel = onRecordCancel,
            onScheduleSend = onScheduleSend,
            onToggleSilentSend = onToggleSilentSend,
            onSend = effectiveOnSend,
            onRewrite = onAiRewrite,
            onSuggestReplies = onAiSuggestReplies,
            onSummarize = onAiSummarize,
            onOpenConversationProfile = onOpenConversationProfile,
            onOpenWeeklyReport = onOpenWeeklyReport,
            onEmotionReply = onEmotionReply,
            onOpenAiSummaryHistory = onOpenAiSummaryHistory,
            onOpenMessageClassify = onOpenMessageClassify,
            onOpenAiTasks = onOpenAiTasks,
            onAiEnabledChange = onAiEnabledChange,
        )
}
}
