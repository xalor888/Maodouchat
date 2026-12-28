package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import com.maodouchat.chatdetail.ChatDetailAccess
import com.maodouchat.chatdetail.ChatDetailDataAccess
import com.maodouchat.core.model.ChatMediaStateController
import com.maodouchat.core.model.mergeMessageVersions
import com.maodouchat.crypto.SignalProtocol
import com.maodouchat.crypto.SignalProtocolAccess
import com.maodouchat.domain.conversation.ChatGroupSecurityStateController
import com.maodouchat.domain.conversation.ChatSearchSelectionStateController
import com.maodouchat.domain.conversation.ChatTimelineStateController
import com.maodouchat.domain.messaging.AiChatClassificationSource
import com.maodouchat.domain.messaging.AiConversationProfileSource
import com.maodouchat.domain.messaging.AiEmotionReplySource
import com.maodouchat.domain.messaging.AiWeeklyReportSource
import com.maodouchat.domain.messaging.ChatDetailAiBookkeeping
import com.maodouchat.domain.messaging.ChatDetailDraftBookkeeping
import com.maodouchat.domain.messaging.ChatDetailLiveLocationBookkeeping
import com.maodouchat.domain.messaging.ChatDetailReadReceiptBookkeeping
import com.maodouchat.domain.messaging.MessageTerminalStore
import com.maodouchat.domain.messaging.VoiceRecordingWaveform
import com.maodouchat.group.GroupDetailAccess
import com.maodouchat.util.MediaCache
import com.maodouchat.util.VoiceRecorder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job

internal class ChatDetailCoreDeps(
    application: Application,
) {
    internal val aiConversationProfileSource: AiConversationProfileSource =
        ChatDetailDataAccess.aiConversationProfileSource(application)
    internal val aiChatClassificationSource: AiChatClassificationSource =
        ChatDetailDataAccess.aiChatClassificationSource(application)
    internal val aiEmotionReplySource: AiEmotionReplySource =
        ChatDetailDataAccess.aiEmotionReplySource(application)
    internal val aiWeeklyReportSource: AiWeeklyReportSource =
        ChatDetailDataAccess.aiWeeklyReportSource(application)
    internal val messageRepo = ChatDetailDataAccess.messageRepo()
    // App 作用域单例：主聊天、Agent、快捷回复共用同一持久化幂等台账。
    // 幂等键由 Room 持久化，跨进程与每次访问不再归零。
    internal val commandFacade
        get() = ChatDetailAccess.conversationCommandFacade()
    internal val chatLockRepo = ChatDetailDataAccess.chatLockRepo()
    internal val secretTtlRepo = ChatDetailDataAccess.secretTtlRepo()
    internal val messageTerminalStore = MessageTerminalStore(
        deleteCachedMedia = { messageId -> MediaCache.deleteCachedMediaForMessage(application, messageId) },
        deleteSearchDocument = ChatDetailDataAccess.messageSearchDao()::deleteDocument,
        deleteLocalMessage = messageRepo::deleteMessage,
        upsertLocalMessage = { message -> messageRepo.applyRevokedMessage(message) },
    )
    internal val aiSummaryRepo = ChatDetailDataAccess.aiSummaryRepo()
    internal val aiTaskRepo = ChatDetailDataAccess.aiTaskRepo()
    internal val aiOperationRepo = ChatDetailDataAccess.aiOperationRepo()
    internal val userRepo = ChatDetailDataAccess.userRepo()
    internal val chatRepo = ChatDetailDataAccess.chatRepo()
    internal val chatDraftDao = ChatDetailDataAccess.chatDraftDao()
    internal val voiceRecorder = VoiceRecorder(application)
    internal val recordingWaveformBuffer = VoiceRecordingWaveform()
    internal var recordingMeterJob: Job? = null
    internal val signalProtocol: SignalProtocol = SignalProtocolAccess.protocol
    internal val groupMessagingCoordinator = GroupDetailAccess.groupMessagingCoordinator(application)
    internal val aiMessageResultStore = ChatDetailDataAccess.aiMessageResultStore()
    internal val readReceiptBookkeeping = ChatDetailReadReceiptBookkeeping()
    internal val aiBookkeeping = ChatDetailAiBookkeeping()
    internal val liveLocationBookkeeping = ChatDetailLiveLocationBookkeeping()
    internal val draftBookkeeping = ChatDetailDraftBookkeeping()
    internal val attachmentPreparationJobs = ConcurrentHashMap<String, Job>()
    internal val inlineSendCompletions = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    internal val timelineStateController = ChatTimelineStateController(::mergeMessageVersions)
    internal val searchSelectionStateController = ChatSearchSelectionStateController()
    internal val groupSecurityStateController = ChatGroupSecurityStateController()
    internal val mediaStateController = ChatMediaStateController()
    internal val enqueueReadReceipt: suspend (String, String, Long?) -> Unit =
        { conversationId, throughMessageId, groupRevision ->
            ChatDetailAccess.messagingOutbox.enqueueReadReceipt(conversationId, throughMessageId, groupRevision)
        }
    internal var lastCapturePeerNotifyAt = 0L
}
