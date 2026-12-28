package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.core.model.Message

/**
 * [ChatDetailViewModel] 的 AI 记账委托属性（原位搬移自 ChatDetailViewModel.kt）。
 * 通过同包扩展属性读写 `deps.aiBookkeeping`，调用方无需修改 import 或调用方式。
 */
internal val ChatDetailViewModel.aiConversationProfileSource
    get() = deps.aiConversationProfileSource

internal val ChatDetailViewModel.aiChatClassificationSource
    get() = deps.aiChatClassificationSource

internal val ChatDetailViewModel.aiEmotionReplySource
    get() = deps.aiEmotionReplySource

internal val ChatDetailViewModel.aiWeeklyReportSource
    get() = deps.aiWeeklyReportSource

internal val ChatDetailViewModel.aiSummaryRepo
    get() = deps.aiSummaryRepo

internal val ChatDetailViewModel.aiTaskRepo
    get() = deps.aiTaskRepo

internal val ChatDetailViewModel.aiOperationRepo
    get() = deps.aiOperationRepo

internal val ChatDetailViewModel.aiMessageResultStore
    get() = deps.aiMessageResultStore

internal suspend fun ChatDetailViewModel.commitAiMessageResult(
    operationId: String?,
    message: Message,
    expectedUserId: String,
    expectedChatId: String,
): Boolean = deps.aiOperationsController.commitAiMessageResult(
    operationId,
    message,
    expectedUserId,
    expectedChatId,
)

internal var ChatDetailViewModel.pendingAiAction
    get() = deps.aiBookkeeping.pendingAiAction
    set(value) { deps.aiBookkeeping.pendingAiAction = value }

internal var ChatDetailViewModel.pendingAiOperationRetryId
    get() = deps.aiBookkeeping.pendingAiOperationRetryId
    set(value) { deps.aiBookkeeping.pendingAiOperationRetryId = value }

internal var ChatDetailViewModel.aiSettingsLoaded
    get() = deps.aiBookkeeping.aiSettingsLoaded
    set(value) { deps.aiBookkeeping.aiSettingsLoaded = value }

internal var ChatDetailViewModel.unreadSummaryAttemptedForKey
    get() = deps.aiBookkeeping.unreadSummaryAttemptedForKey
    set(value) { deps.aiBookkeeping.unreadSummaryAttemptedForKey = value }

internal var ChatDetailViewModel.unreadSummaryInFlightKey
    get() = deps.aiBookkeeping.unreadSummaryInFlightKey
    set(value) { deps.aiBookkeeping.unreadSummaryInFlightKey = value }

internal val ChatDetailViewModel.semanticSearchGate
    get() = deps.aiBookkeeping.semanticSearchGate

internal val ChatDetailViewModel.aiOperationJobs
    get() = deps.aiBookkeeping.aiOperationJobs

internal val ChatDetailViewModel.aiAutoRetryJobs
    get() = deps.aiBookkeeping.aiAutoRetryJobs

internal val ChatDetailViewModel.aiAutoRetryAt
    get() = deps.aiBookkeeping.aiAutoRetryAt

internal val ChatDetailViewModel.aiOperationQueueMutex
    get() = deps.aiBookkeeping.aiOperationQueueMutex

internal val ChatDetailViewModel.aiOperationJson
    get() = deps.aiBookkeeping.aiOperationJson

internal var ChatDetailViewModel.aiRewriteStreamJob
    get() = deps.aiBookkeeping.aiRewriteStreamJob
    set(value) { deps.aiBookkeeping.aiRewriteStreamJob = value }

internal var ChatDetailViewModel.aiReplyStreamJob
    get() = deps.aiBookkeeping.aiReplyStreamJob
    set(value) { deps.aiBookkeeping.aiReplyStreamJob = value }

internal var ChatDetailViewModel.semanticSearchJob
    get() = deps.aiBookkeeping.semanticSearchJob
    set(value) { deps.aiBookkeeping.semanticSearchJob = value }

internal var ChatDetailViewModel.groupAiJob
    get() = deps.aiBookkeeping.groupAiJob
    set(value) { deps.aiBookkeeping.groupAiJob = value }

internal var ChatDetailViewModel.manualSummaryJob
    get() = deps.aiBookkeeping.manualSummaryJob
    set(value) { deps.aiBookkeeping.manualSummaryJob = value }

internal var ChatDetailViewModel.unreadSummaryJob
    get() = deps.aiBookkeeping.unreadSummaryJob
    set(value) { deps.aiBookkeeping.unreadSummaryJob = value }

internal val ChatDetailViewModel.aiRewriteGate
    get() = deps.aiBookkeeping.aiRewriteGate

internal val ChatDetailViewModel.aiReplyGate
    get() = deps.aiBookkeeping.aiReplyGate

internal val ChatDetailViewModel.groupAiGate
    get() = deps.aiBookkeeping.groupAiGate

internal val ChatDetailViewModel.manualSummaryGate
    get() = deps.aiBookkeeping.manualSummaryGate

internal var ChatDetailViewModel.lastAiRewriteMode
    get() = deps.aiBookkeeping.lastAiRewriteMode
    set(value) { deps.aiBookkeeping.lastAiRewriteMode = value }

internal var ChatDetailViewModel.lastAiRewriteTargetLanguage
    get() = deps.aiBookkeeping.lastAiRewriteTargetLanguage
    set(value) { deps.aiBookkeeping.lastAiRewriteTargetLanguage = value }

internal var ChatDetailViewModel.lastAiReplyTone
    get() = deps.aiBookkeeping.lastAiReplyTone
    set(value) { deps.aiBookkeeping.lastAiReplyTone = value }
