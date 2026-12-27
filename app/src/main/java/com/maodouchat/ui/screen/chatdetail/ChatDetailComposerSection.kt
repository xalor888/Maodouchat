package com.maodouchat.ui.screen.chatdetail

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.domain.messaging.ChatSendGuard

/**
 * 输入区（`ComposerPane`）的接线从 `ChatDetailRoute.kt` 抽出（纯搬移不改判断）：
 * 发送/定时/附件/位置/录音/名片等回调、AI 面板入口与提及参数的装配。
 *
 * 依赖全经参数注入；组合期内不新增状态所有权。
 */
@Suppress("LocalContextGetResourceValueCall") // 资源字符串在回调内读取，非组合作用域；lint 无法区分（同 ChatDetailRoute）
@Composable
internal fun ChatDetailComposerSection(
    state: ChatDetailUiState,
    viewModel: ChatDetailViewModel,
    aiPanels: ChatDetailAiPanelState,
    aiResults: ChatDetailAiResultState,
    schedule: ChatDetailScheduleState,
    targets: ChatDetailMessageTargetState,
    flows: ChatDetailConversationFlowState,
    pickers: ChatDetailPickers,
    sendPending: ChatDetailSendPendingState,
    listScrollScope: CoroutineScope,
    onOpenAiTasks: (chatId: String) -> Unit,
    editMessage: com.maodouchat.core.model.Message?,
    editDraft: String,
    onEditDraftChange: (String) -> Unit,
    onSaveEdit: () -> Unit,
    onCancelEdit: () -> Unit,
) {
    val context = LocalContext.current
    val secretActive = state.isSecretChat == true
    var showInlineQueryDialog by rememberSaveable { mutableStateOf(false) }
    val channelNoticeKind = com.maodouchat.domain.groups.ChannelPublisherPolicy.composerNoticeKind(
        isChannel = state.chat?.isChannel == true,
        myRole = state.myMemberRole,
    )
    // 拍照入口（与既有 9 个 picker 分开，见 ChatDetailCameraPickers.kt）。
    val cameraPickers = rememberChatDetailCameraPickers(
        onCameraCaptured = { uri -> sendPending.onPicked(uri, isVideo = false) },
        onCameraUnavailable = {
            Toast.makeText(context, context.getString(R.string.chat_camera_unavailable), Toast.LENGTH_SHORT).show()
        },
    )
    // 多选待发附件：一批附件的草稿态（不该跨进程存活，见 ChatDetailPendingMediaState）。
    val pendingMedia = rememberChatDetailPendingMediaState()
    // 多选选择器（见 ChatDetailMediaPickers.kt）。
    val mediaPickers = rememberChatDetailMediaPickers(
        onMediaPicked = { picks -> pendingMedia.add(picks) },
        // 多选入口调不起来时的降级单选（沿用既有 picker，行为与从前一致）。
        fallbackSingleImage = { pickers.image.launch("image/*") },
        fallbackSingleVideo = { pickers.video.launch("video/*") },
        fallbackSingleFile = { pickers.file.launch(arrayOf("*/*")) },
        messages = ChatDetailMediaPickerMessages(
            image = context.getString(R.string.chat_image_picker_unavailable),
            video = context.getString(R.string.chat_video_picker_unavailable),
            file = context.getString(R.string.chat_image_picker_unavailable),
        ),
    )
    val pendingMediaUi = ChatDetailPendingMediaUi(
        items = pendingMedia.items,
        onRemove = { pendingMedia.remove(it) },
        onClear = { pendingMedia.clear() },
        onSend = {
            val picks = pendingMedia.items
            pendingMedia.clear()
            viewModel.sendMediaPicks(picks)
        },
    )
    ComposerPane(
        value = state.inputText,
        onValueChange = { viewModel.onInputChange(it) },
        editMessage = editMessage,
        editDraft = editDraft,
        onEditDraftChange = onEditDraftChange,
        onSaveEdit = onSaveEdit,
        onCancelEdit = onCancelEdit,
        onSend = {
            viewModel.sendMessage(replyTarget = targets.replyTarget)
            targets.replyTarget = null
        },
        onScheduleSend = {
            if (state.inputText.isBlank()) {
                Toast.makeText(context, context.getString(R.string.schedule_need_text), Toast.LENGTH_SHORT).show()
            } else {
                schedule.showScheduleDialog = true
            }
        },
        onOpenConversationProfile = { aiPanels.showConversationProfile = true },
        onOpenWeeklyReport = { aiPanels.showWeeklyReport = true },
        onEmotionReply = { aiResults.emotionReplyRequested = true },
        onOpenMessageClassify = { aiPanels.showMessageClassify = true },
        isSecretChat = secretActive,
        contactCardTargets = state.forwardTargets,
        onLoadForwardTargets = { viewModel.loadForwardTargets() },
        onSendContactCard = { userId, name -> viewModel.sendContactCard(userId, name) },
        onSendImage = {
            sendPending.viewOnce = false
            sendPending.spoiler = false
            listScrollScope.launch {
                kotlinx.coroutines.yield()
                mediaPickers.launchImages()
            }
        },
        onSendViewOnceImage = {
            if (state.chat?.isGroup == true) {
                Toast.makeText(context, context.getString(R.string.view_once_direct_only), Toast.LENGTH_SHORT).show()
            } else {
                // 阅后即燃是逐条消息的标记，多选没法逐条表达 → 这里保持单选。
                sendPending.viewOnce = true
                sendPending.spoiler = false
                listScrollScope.launch {
                    kotlinx.coroutines.yield()
                    runCatching { pickers.image.launch("image/*") }
                        .onFailure {
                            Toast.makeText(context, context.getString(R.string.chat_image_picker_unavailable), Toast.LENGTH_SHORT).show()
                        }
                }
            }
        },
        onSendSpoilerImage = {
            // 剧透同理（逐条消息的标记）→ 保持单选。
            sendPending.spoiler = true
            sendPending.viewOnce = false
            listScrollScope.launch {
                kotlinx.coroutines.yield()
                runCatching { pickers.image.launch("image/*") }
                    .onFailure {
                        Toast.makeText(context, context.getString(R.string.chat_image_picker_unavailable), Toast.LENGTH_SHORT).show()
                    }
            }
        },
        // 从系统剪贴板粘贴图片直接进入确认发送流程
        onPasteFromClipboard = {
            // 重置阅后即焚/剧透意图，否则上一次取消选图器残留的标志
            // 会泄漏到后续普通视频/图片发送
            sendPending.viewOnce = false
            sendPending.spoiler = false
            listScrollScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val resultUri = runCatching {
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val clip = cm.primaryClip ?: return@runCatching null
                    if (clip.itemCount <= 0) return@runCatching null
                    val item = clip.getItemAt(0)
                    val uri = item.uri
                    val mime = uri?.let { u ->
                        runCatching { context.contentResolver.getType(u) }.getOrNull()
                    }
                    if (uri != null && mime?.startsWith("image/") == true) {
                        return@runCatching uri
                    }
                    val bmp = uri?.let { source ->
                        com.maodouchat.ui.screen.explore.decodeClipboardBitmap(
                            openStream = { context.contentResolver.openInputStream(source) },
                        )
                    } ?: return@runCatching null
                    val dir = java.io.File(context.cacheDir, "attachment-sources").apply { mkdirs() }
                    val file = java.io.File(dir, "paste_${System.currentTimeMillis()}.png")
                    file.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
                    bmp.recycle()
                    android.net.Uri.fromFile(file)
                }.getOrNull()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    if (resultUri != null) {
                        sendPending.imageConfirm = PendingImageSend(resultUri, false, false)
                    } else {
                        Toast.makeText(context, context.getString(R.string.chat_clipboard_no_image), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        },
        onSendVideo = {
            // 多选走的发送路径不读这两个开关，但先复位：
            // 否则上一次「阅后即燃」取消后残留的标志会留在这里。
            sendPending.viewOnce = false
            sendPending.spoiler = false
            listScrollScope.launch {
                kotlinx.coroutines.yield()
                mediaPickers.launchVideos()
            }
        },
        onSendFile = {
            sendPending.viewOnce = false
            sendPending.spoiler = false
            listScrollScope.launch {
                kotlinx.coroutines.yield()
                mediaPickers.launchFiles()
            }
        },
        onSendCamera = {
            // 拍照权限与失败都在 ChatDetailCameraPickers 里处理完，这里只管发起。
            listScrollScope.launch {
                kotlinx.coroutines.yield()
                cameraPickers.launchCamera()
            }
        },
        pendingMedia = pendingMediaUi,
        onSendGif = { aiPanels.showGifSearch = true },
        onSendSticker = { viewModel.sendSticker(it) },
        onSendLocation = {
            if (com.maodouchat.util.LocationProvider.hasLocationPermission(context)) viewModel.sendCurrentLocation()
            else {
                flows.pendingLiveLocationPermission = false
                pickers.locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        },
        onSendLiveLocation = {
            if (com.maodouchat.util.LocationProvider.hasLocationPermission(context)) flows.showLiveLocationDuration = true
            else {
                flows.pendingLiveLocationPermission = true
                pickers.locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        },
        onRecordStart = {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                viewModel.startRecording()
            } else {
                pickers.recordAudioPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        },
        onRecordStop = { viewModel.stopRecordingAndSend() },
        onRecordCancel = { viewModel.cancelRecording() },
        isRecording = state.isRecording,
        isAiWorking = state.isAiWorking,
        isAiDraftStreaming = state.isAiDraftStreaming,
        aiSuggestions = state.aiSuggestions,
        isAiReplyStreaming = state.isAiReplyStreaming,
        aiReplyStreamErrorCode = state.aiReplyStreamErrorCode,
        onAiRewrite = { mode, targetLanguage -> viewModel.requestAiRewrite(mode, targetLanguage) },
        onAiSuggestReplies = { tone -> viewModel.requestAiSuggestions(tone) },
        onAiSummarize = { aiPanels.showAiSummaryScopeDialog = true },
        onOpenAiSummaryHistory = { viewModel.openAiSummaryHistory() },
        onOpenAiTasks = { state.chat?.id?.let(onOpenAiTasks) },
        onAiSuggestionClick = { viewModel.applyAiSuggestion(it) },
        onClearAiSuggestions = { viewModel.clearAiSuggestions() },
        onCancelAiReplyStream = { viewModel.cancelAiReplyStream() },
        onRetryAiReplyStream = viewModel::retryAiReplyStream,
        aiEnabled = state.aiEnabled,
        isUpdatingAiSetting = state.isUpdatingAiSetting,
        onAiEnabledChange = { viewModel.setAiEnabledForChat(it) },
        isGroupChat = state.chatIsGroup,
        isChannelChat = state.chat?.isChannel == true,
        onSendNudge = { viewModel.sendNudge() },
        mentionParticipants = state.chat?.participants.orEmpty(),
        currentUserId = state.currentUserId,
        // 仅群主/管理员可选「@所有人」，与发送守卫共用同一判定
        canMentionEveryone = ChatSendGuard.canMentionEveryone(state.myMemberRole, state.chatIsGroup),
        silentSend = state.silentSend,
        onToggleSilentSend = viewModel::toggleSilentSend,
        isSending = state.isSending,
        readOnly = channelNoticeKind != com.maodouchat.domain.groups.ChannelComposerNoticeKind.NONE,
        readOnlyMessage = when (channelNoticeKind) {
            com.maodouchat.domain.groups.ChannelComposerNoticeKind.ADMIN_READ_ONLY_PENDING_SERVER ->
                stringResource(R.string.channel_admin_read_only_pending_server)
            com.maodouchat.domain.groups.ChannelComposerNoticeKind.SUBSCRIBER_READ_ONLY ->
                stringResource(R.string.chat_channel_read_only)
            com.maodouchat.domain.groups.ChannelComposerNoticeKind.NONE -> null
        },
        botCommands = state.botCommands,
        onOpenInlineBot = if (state.chat?.isChannel == true) null else ({ showInlineQueryDialog = true }),
    )
    if (showInlineQueryDialog) {
        InlineQueryDialog(
            chatId = state.chat?.id ?: viewModel.activeChatId.ifBlank { viewModel.chatId },
            tokenProvider = { viewModel.token },
            botCommands = state.botCommands,
            onSendText = { text ->
                viewModel.sendMessage(replyTarget = targets.replyTarget, forceText = text)
                targets.replyTarget = null
            },
            onDismiss = { showInlineQueryDialog = false },
        )
    }
}
