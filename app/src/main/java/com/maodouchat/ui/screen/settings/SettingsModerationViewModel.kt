package com.maodouchat.ui.screen.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.core.model.ModerationUiState
import com.maodouchat.core.model.UpdateModerationRuleRequest
import com.maodouchat.domain.conversation.ModerationRuleSettingsPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * 「内容审核」设置页的 ViewModel（G120 从 `SettingsSubViewModels.kt` 拆出，原 371 行）。
 *
 * 管风险事件列表、审核规则（开关 + 阈值）、举报处理（通过/驳回）与复核。
 * 含它的 UI 状态数据类 `ModerationUiState`。
 *
 * **拆解约束**：不直接抓应用级数据库单例；网络经 `data/repository` 的薄仓库（G328c 起不再直连 `ApiService`），会话态经 `CurrentSession`。
 * 纯搬移，不改判断。
 */

class ModerationViewModel(application: Application) : AndroidViewModel(application) {
    private var reportsGeneration = 0L
    private var reportsJob: kotlinx.coroutines.Job? = null
    private var riskEventsGeneration = 0L
    private var riskEventsJob: kotlinx.coroutines.Job? = null
    private var rulesGeneration = 0L
    private var rulesJob: kotlinx.coroutines.Job? = null
    private val mutationMutex = Mutex()
    private val _uiState = MutableStateFlow(ModerationUiState())
    val uiState: StateFlow<ModerationUiState> = _uiState.asStateFlow()

    val filters = listOf("OPEN", "IN_REVIEW", "RESOLVED", "REJECTED", "ALL")

    private fun text(id: Int): String = getApplication<Application>().getString(id)

    private fun isCurrentOwner(expectedUserId: String): Boolean =
        com.maodouchat.security.BackgroundSessionGate.mayContinue(
            expectedUserId = expectedUserId,
        )

    private fun launchMutation(
        fallbackErrorId: Int,
        block: suspend (ownerUserId: String) -> Unit,
    ) {
        val ownerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
        if (!com.maodouchat.session.CurrentSession.hasSession() || ownerUserId.isBlank()) {
            _uiState.update { it.copy(errorMessage = text(R.string.error_session_expired)) }
            return
        }
        if (!mutationMutex.tryLock()) return
        val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                if (!isCurrentOwner(ownerUserId)) return@launch
                _uiState.update { it.copy(isUpdating = true, errorMessage = null, infoMessage = null) }
                block(ownerUserId)
            } catch (error: kotlinx.coroutines.CancellationException) {
                if (isCurrentOwner(ownerUserId)) {
                    _uiState.update { it.copy(isUpdating = false) }
                }
                throw error
            } catch (error: Throwable) {
                if (isCurrentOwner(ownerUserId)) {
                    _uiState.update {
                        it.copy(
                            isUpdating = false,
                            errorMessage = SettingsServerErrorText.localize(error.message, fallbackErrorId) { id -> text(id) },
                        )
                    }
                }
            }
        }
        job.invokeOnCompletion { mutationMutex.unlock() }
    }

    init {
        refreshAll()
    }

    fun setSection(section: String) {
        if (section !in setOf("REPORTS", "RISKS", "RULES")) return
        _uiState.update { it.copy(section = section) }
    }

    fun refreshAll() {
        loadReports()
        loadRiskEvents()
        loadRules()
    }

    fun setFilter(status: String) {
        if (status !in filters) return
        _uiState.update { it.copy(statusFilter = status) }
        loadReports()
    }

    fun loadReports() {
        val generation = ++reportsGeneration
        reportsJob?.cancel()
        val ownerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
        if (!com.maodouchat.session.CurrentSession.hasSession() || ownerUserId.isBlank()) {
            if (reportsGeneration == generation) {
                _uiState.update { it.copy(isLoading = false, errorMessage = text(R.string.error_session_expired)) }
            }
            return
        }
        val filter = _uiState.value.statusFilter
        if (!isCurrentOwner(ownerUserId)) return
        _uiState.update { it.copy(isLoading = true, errorMessage = null) }
        val job = viewModelScope.launch {
            try {
                if (!isCurrentOwner(ownerUserId)) {
                    return@launch
                }
                com.maodouchat.data.repository.ModerationNetworkRepository().adminReports(filter).fold(
                    onSuccess = { reports ->
                        if (reportsGeneration == generation && isCurrentOwner(ownerUserId)) {
                            _uiState.update { it.copy(isLoading = false, reports = reports) }
                        }
                    },
                    onFailure = { error ->
                        if (reportsGeneration == generation && isCurrentOwner(ownerUserId)) {
                            _uiState.update { it.copy(isLoading = false, errorMessage = SettingsServerErrorText.localize(error.message, R.string.moderation_reports_load_failed) { id -> text(id) }) }
                        }
                    }
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                if (reportsGeneration == generation && isCurrentOwner(ownerUserId)) {
                    _uiState.update { it.copy(isLoading = false) }
                }
                throw error
            } catch (error: Throwable) {
                if (reportsGeneration == generation && isCurrentOwner(ownerUserId)) {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = SettingsServerErrorText.localize(error.message, R.string.moderation_reports_load_failed) { id -> text(id) },
                        )
                    }
                }
            }
        }
        reportsJob = job
        job.invokeOnCompletion {
            if (reportsJob === job) reportsJob = null
        }
    }

    fun loadRiskEvents() {
        val generation = ++riskEventsGeneration
        riskEventsJob?.cancel()
        val ownerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
        if (!com.maodouchat.session.CurrentSession.hasSession() || ownerUserId.isBlank()) {
            if (riskEventsGeneration == generation) {
                _uiState.update { it.copy(errorMessage = text(R.string.error_session_expired)) }
            }
            return
        }
        val job = viewModelScope.launch {
            try {
                if (!isCurrentOwner(ownerUserId)) return@launch
                com.maodouchat.data.repository.ModerationNetworkRepository().riskEvents(needsReview = true).fold(
                    onSuccess = { events ->
                        if (riskEventsGeneration == generation && isCurrentOwner(ownerUserId)) {
                            _uiState.update { it.copy(riskEvents = events) }
                        }
                    },
                    onFailure = { error ->
                        if (riskEventsGeneration == generation && isCurrentOwner(ownerUserId)) {
                            _uiState.update { it.copy(errorMessage = SettingsServerErrorText.localize(error.message, R.string.moderation_risks_load_failed) { id -> text(id) }) }
                        }
                    }
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (riskEventsGeneration == generation && isCurrentOwner(ownerUserId)) {
                    _uiState.update {
                        it.copy(errorMessage = SettingsServerErrorText.localize(error.message, R.string.moderation_risks_load_failed) { id -> text(id) })
                    }
                }
            }
        }
        riskEventsJob = job
        job.invokeOnCompletion {
            if (riskEventsJob === job) riskEventsJob = null
        }
    }

    fun loadRules() {
        val generation = ++rulesGeneration
        rulesJob?.cancel()
        val ownerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
        if (!com.maodouchat.session.CurrentSession.hasSession() || ownerUserId.isBlank()) {
            if (rulesGeneration == generation) {
                _uiState.update { it.copy(errorMessage = text(R.string.error_session_expired)) }
            }
            return
        }
        val job = viewModelScope.launch {
            try {
                if (!isCurrentOwner(ownerUserId)) return@launch
                com.maodouchat.data.repository.ModerationNetworkRepository().moderationRules().fold(
                    onSuccess = { rules ->
                        if (rulesGeneration == generation && isCurrentOwner(ownerUserId)) {
                            _uiState.update { it.copy(rules = rules) }
                        }
                    },
                    onFailure = { error ->
                        if (rulesGeneration == generation && isCurrentOwner(ownerUserId)) {
                            _uiState.update { it.copy(errorMessage = SettingsServerErrorText.localize(error.message, R.string.moderation_rules_load_failed) { id -> text(id) }) }
                        }
                    }
                )
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Throwable) {
                if (rulesGeneration == generation && isCurrentOwner(ownerUserId)) {
                    _uiState.update {
                        it.copy(errorMessage = SettingsServerErrorText.localize(error.message, R.string.moderation_rules_load_failed) { id -> text(id) })
                    }
                }
            }
        }
        rulesJob = job
        job.invokeOnCompletion {
            if (rulesJob === job) rulesJob = null
        }
    }

    fun setRuleEnabled(ruleId: String, enabled: Boolean) {
        rulesGeneration++
        rulesJob?.cancel()
        launchMutation(R.string.moderation_rule_update_failed) { ownerUserId ->
            com.maodouchat.data.repository.ModerationNetworkRepository().updateModerationRule(ruleId = ruleId, request = UpdateModerationRuleRequest(enabled = enabled)).fold(
                onSuccess = { updated ->
                    if (!isCurrentOwner(ownerUserId)) return@fold
                    _uiState.update {
                        it.copy(
                            isUpdating = false,
                            rules = it.rules.map { rule -> if (rule.id == updated.id) updated else rule },
                            infoMessage = if (enabled) text(R.string.moderation_rule_enabled) else text(R.string.moderation_rule_disabled)
                        )
                    }
                },
                onFailure = { error ->
                    if (isCurrentOwner(ownerUserId)) {
                        _uiState.update { it.copy(isUpdating = false, errorMessage = SettingsServerErrorText.localize(error.message, R.string.moderation_rule_update_failed) { id -> text(id) }) }
                    }
                }
            )
        }
    }

    fun updateRuleSettings(ruleId: String, action: String, hitThreshold: Int, windowMinutes: Long) {
        val request = UpdateModerationRuleRequest(
            action = action,
            hitThreshold = ModerationRuleSettingsPolicy.clampHitThreshold(hitThreshold),
            windowMs = ModerationRuleSettingsPolicy.windowMs(windowMinutes)
        )
        rulesGeneration++
        rulesJob?.cancel()
        launchMutation(R.string.moderation_rule_save_failed) { ownerUserId ->
            com.maodouchat.data.repository.ModerationNetworkRepository().updateModerationRule(ruleId = ruleId, request = request).fold(
                onSuccess = { updated ->
                    if (!isCurrentOwner(ownerUserId)) return@fold
                    _uiState.update {
                        it.copy(
                            isUpdating = false,
                            rules = it.rules.map { rule -> if (rule.id == updated.id) updated else rule },
                            infoMessage = text(R.string.moderation_rule_saved)
                        )
                    }
                },
                onFailure = { error ->
                    if (isCurrentOwner(ownerUserId)) {
                        _uiState.update { it.copy(isUpdating = false, errorMessage = SettingsServerErrorText.localize(error.message, R.string.moderation_rule_save_failed) { id -> text(id) }) }
                    }
                }
            )
        }
    }

    fun acknowledgeRiskEvent(eventId: String) {
        riskEventsGeneration++
        riskEventsJob?.cancel()
        launchMutation(R.string.moderation_acknowledge_failed) { ownerUserId ->
            com.maodouchat.data.repository.ModerationNetworkRepository().acknowledgeRiskEvent(eventId = eventId).fold(
                onSuccess = {
                    if (!isCurrentOwner(ownerUserId)) return@fold
                    _uiState.update {
                        it.copy(
                            isUpdating = false,
                            riskEvents = it.riskEvents.filterNot { event -> event.id == eventId },
                            infoMessage = text(R.string.moderation_risk_acknowledged)
                        )
                    }
                },
                onFailure = { error ->
                    if (isCurrentOwner(ownerUserId)) {
                        _uiState.update { it.copy(isUpdating = false, errorMessage = SettingsServerErrorText.localize(error.message, R.string.moderation_acknowledge_failed) { id -> text(id) }) }
                    }
                }
            )
        }
    }

    fun updateReport(reportId: String, status: String, note: String? = null) {
        reportsGeneration++
        reportsJob?.cancel()
        _uiState.update { it.copy(isLoading = false) }
        launchMutation(R.string.moderation_status_update_failed) { ownerUserId ->
            com.maodouchat.data.repository.ModerationNetworkRepository().updateReportStatus(reportId = reportId, status = status, resolutionNote = note).fold(
                onSuccess = { updated ->
                    if (!isCurrentOwner(ownerUserId)) return@fold
                    _uiState.update {
                        it.copy(
                            isUpdating = false,
                            reports = it.reports.map { report -> if (report.id == updated.id) updated else report }
                                .filter { report -> it.statusFilter == "ALL" || report.status == it.statusFilter },
                            infoMessage = text(R.string.moderation_report_updated)
                        )
                    }
                },
                onFailure = { error ->
                    if (isCurrentOwner(ownerUserId)) {
                        _uiState.update { it.copy(isUpdating = false, errorMessage = SettingsServerErrorText.localize(error.message, R.string.moderation_status_update_failed) { id -> text(id) }) }
                    }
                }
            )
        }
    }

    fun applyReportAction(reportId: String, action: String, note: String? = null) {
        reportsGeneration++
        reportsJob?.cancel()
        _uiState.update { it.copy(isLoading = false) }
        launchMutation(R.string.moderation_action_failed) { ownerUserId ->
            com.maodouchat.data.repository.ModerationNetworkRepository().applyReportAction(reportId = reportId, action = action, resolutionNote = note).fold(
                onSuccess = { updated ->
                    if (!isCurrentOwner(ownerUserId)) return@fold
                    _uiState.update {
                        it.copy(
                            isUpdating = false,
                            reports = it.reports.map { report -> if (report.id == updated.id) updated else report }
                                .filter { report -> it.statusFilter == "ALL" || report.status == it.statusFilter },
                            infoMessage = when (action) {
                                "DELETE_CONTENT" -> text(R.string.moderation_content_deleted)
                                "RESTRICT_MESSAGES_24H" -> text(R.string.moderation_messages_restricted)
                                "RESTRICT_POSTS_7D" -> text(R.string.moderation_posts_restricted)
                                "SUSPEND_24H" -> text(R.string.moderation_user_suspended)
                                else -> text(R.string.moderation_report_closed)
                            }
                        )
                    }
                },
                onFailure = { error ->
                    if (isCurrentOwner(ownerUserId)) {
                        _uiState.update { it.copy(isUpdating = false, errorMessage = SettingsServerErrorText.localize(error.message, R.string.moderation_action_failed) { id -> text(id) }) }
                    }
                }
            )
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, infoMessage = null) }
    }
}
