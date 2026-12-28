package com.maodouchat.ui.screen.chatdetail

import android.app.Application

// 构造顺序有语义：后面的协调器引用前面构造出来的仓库与子装配。
internal class ChatDetailDeps(
    application: Application,
    private val host: ChatDetailViewModel,
) {
    private val core = ChatDetailCoreDeps(application)
    private val attachment = ChatDetailAttachmentDeps(application, host, core)
    private val conversation = ChatDetailConversationDeps(application, host, core)
    private val groupSecurity = ChatDetailGroupSecurityDeps(application, host, core)
    private val messaging = ChatDetailMessagingDeps(application, host, core, attachment, groupSecurity)
    private val session = ChatDetailSessionDeps(application, host, core, messaging, conversation, groupSecurity)

    internal val aiConversationProfileSource get() = core.aiConversationProfileSource
    internal val aiChatClassificationSource get() = core.aiChatClassificationSource
    internal val aiEmotionReplySource get() = core.aiEmotionReplySource
    internal val aiWeeklyReportSource get() = core.aiWeeklyReportSource
    internal val messageRepo get() = core.messageRepo
    internal val attachmentDownloadCoordinator get() = attachment.attachmentDownloadCoordinator
    internal val messagePreviewController get() = messaging.messagePreviewController
    internal val messageGateway get() = messaging.messageGateway
    internal val commandFacade get() = core.commandFacade
    internal val attachmentIntentController get() = attachment.attachmentIntentController
    internal val chatLockRepo get() = core.chatLockRepo
    internal val secretTtlRepo get() = core.secretTtlRepo
    internal val messageTerminalStore get() = core.messageTerminalStore
    internal val messagingMutationFacade get() = messaging.messagingMutationFacade
    internal val conversationMessageMutationCoordinator get() = messaging.conversationMessageMutationCoordinator
    internal val conversationReactionCoordinator get() = messaging.conversationReactionCoordinator
    internal val aiSummaryRepo get() = core.aiSummaryRepo
    internal val aiTaskRepo get() = core.aiTaskRepo
    internal val aiOperationRepo get() = core.aiOperationRepo
    internal val userRepo get() = core.userRepo
    internal val chatRepo get() = core.chatRepo
    internal val chatDraftDao get() = core.chatDraftDao
    internal val outgoingFacade get() = messaging.outgoingFacade
    internal val conversationScheduleCoordinator get() = conversation.conversationScheduleCoordinator
    internal val chatScheduleController get() = conversation.chatScheduleController
    internal val conversationLocalStateCoordinator get() = conversation.conversationLocalStateCoordinator
    internal val voiceRecorder get() = core.voiceRecorder
    internal val recordingWaveformBuffer get() = core.recordingWaveformBuffer
    internal var recordingMeterJob
        get() = core.recordingMeterJob
        set(value) { core.recordingMeterJob = value }
    internal val signalProtocol get() = core.signalProtocol
    internal val groupMessagingCoordinator get() = core.groupMessagingCoordinator
    internal val groupLifecycleCoordinator get() = groupSecurity.groupLifecycleCoordinator
    internal val groupLifecycleService get() = groupSecurity.groupLifecycleService
    internal val conversationForwardCoordinator get() = messaging.conversationForwardCoordinator
    internal val aiMessageResultStore get() = core.aiMessageResultStore
    internal val readReceiptBookkeeping get() = core.readReceiptBookkeeping
    internal val aiBookkeeping get() = core.aiBookkeeping
    internal val liveLocationBookkeeping get() = core.liveLocationBookkeeping
    internal val draftBookkeeping get() = core.draftBookkeeping
    internal val attachmentPreparationJobs get() = core.attachmentPreparationJobs
    internal val inlineSendCompletions get() = core.inlineSendCompletions
    internal val timelineStateController get() = core.timelineStateController
    internal val searchSelectionStateController get() = core.searchSelectionStateController
    internal val groupSecurityStateController get() = core.groupSecurityStateController
    internal val mediaStateController get() = core.mediaStateController
    internal val readReceiptCoordinator get() = session.readReceiptCoordinator
    internal val pinStarController get() = conversation.pinStarController
    internal val nudgeSender get() = messaging.nudgeSender
    internal val retrySender get() = messaging.retrySender
    internal val attachmentSender get() = attachment.attachmentSender
    internal val moderationController get() = groupSecurity.moderationController
    internal val botGroupActionController get() = groupSecurity.botGroupActionController
    internal val realtimeController get() = session.realtimeController
    internal val voicePlaybackReporter get() = session.voicePlaybackReporter
    internal val messageMutationController get() = messaging.messageMutationController
    internal val chatSettingToggleController get() = conversation.chatSettingToggleController
    internal val chatJumpController get() = conversation.chatJumpController
    internal val chatCaptureAlertController get() = conversation.chatCaptureAlertController
    internal val composerSendController get() = messaging.composerSendController
    internal val inlineSendController get() = messaging.inlineSendController
    internal val contactCardController get() = conversation.contactCardController
    internal val aiOperationsController get() = conversation.aiOperationsController
    internal val attachmentObservationController get() = attachment.attachmentObservationController
    internal val messageObservationController get() = session.messageObservationController
    internal val messageStatusObservationController get() = session.messageStatusObservationController
    internal val groupRevisionHandler get() = session.groupRevisionHandler
    internal val scheduledMessageController get() = conversation.scheduledMessageController
    internal val chatReminderController get() = conversation.chatReminderController
    internal val chatExportController get() = conversation.chatExportController
    internal var lastCapturePeerNotifyAt
        get() = core.lastCapturePeerNotifyAt
        set(value) { core.lastCapturePeerNotifyAt = value }
    internal val identityVerificationController get() = groupSecurity.identityVerificationController
    internal val sessionCipherController get() = groupSecurity.sessionCipherController
    internal val messageLoadingController get() = session.messageLoadingController
    internal val outgoingHydrationController get() = session.outgoingHydrationController
    internal val groupCallController get() = groupSecurity.groupCallController
    internal val sessionTeardownController get() = session.sessionTeardownController
    internal val recipientId: String get() = host._uiState.value.contact.id
    internal val fileTransferController get() = attachment.fileTransferController
    internal val decryptStatus get() = messaging.decryptStatus
}
