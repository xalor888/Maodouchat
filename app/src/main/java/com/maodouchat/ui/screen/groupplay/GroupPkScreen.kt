package com.maodouchat.ui.screen.groupplay

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.domain.groups.GroupPkUiState
import com.maodouchat.domain.groups.GroupPkValidationPolicy
import com.maodouchat.domain.groups.GroupPlayJsonPolicy
import com.maodouchat.domain.groups.PkListItem
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

class GroupPkViewModel(application: Application, savedStateHandle: SavedStateHandle) :
    AndroidViewModel(application) {

    val chatId: String = savedStateHandle["chatId"] ?: ""

    private val _uiState = MutableStateFlow(GroupPkUiState())
    val uiState: StateFlow<GroupPkUiState> = _uiState.asStateFlow()
    private val _closablePkIds = MutableStateFlow<Set<String>>(emptySet())
    val closablePkIds: StateFlow<Set<String>> = _closablePkIds.asStateFlow()
    private val _closingPkId = MutableStateFlow<String?>(null)
    val closingPkId: StateFlow<String?> = _closingPkId.asStateFlow()
    // 1.314：i18n —— 用资源字符串替代硬编码中文错误文案

    init {
        if (chatId.isNotBlank()) {
            refresh()
            // U02 延伸：实时分发器经非 ui 的 AppRuntime 取（同 AppRuntimeInstrumentedTest 覆盖）。
            val dispatcher = com.maodouchat.session.AppRuntime.realtimeDispatcherOrNull(getApplication())
            viewModelScope.launch {
                dispatcher?.groupPlayEvents?.collect { event ->
                    if (event.chatId == chatId) {
                        refresh()
                    }
                }
            }
        } else {
            _uiState.value = _uiState.value.copy(
                loading = false,
                error = localizedString(R.string.group_play_load_failed),
            )
        }
    }

    fun refresh() {
        if (chatId.isBlank()) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(loading = true, error = null)
            val resp = GroupPlayHttp.get(authToken(), "/api/chats/$chatId/pk")
            if (!resp.ok) {
                _uiState.value = _uiState.value.copy(
                    loading = false,
                    error = com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        resp.errorText,
                        localizedString(R.string.group_play_load_failed)
                    )
                )
                return@launch
            }
            val pks = runCatching { GroupPlayJsonPolicy.parsePkList(resp.body) }.getOrNull()
            if (pks == null) {
                _uiState.value = _uiState.value.copy(loading = false, error = localizedString(R.string.group_play_load_failed))
                return@launch
            }
            _closablePkIds.value = parseClosablePkIds(
                resp.body,
                com.maodouchat.session.CurrentSession.ownerUserId(),
            )
            _uiState.value = _uiState.value.copy(loading = false, pks = pks)
        }
    }

    fun updateLeft(t: String) {
        _uiState.value = _uiState.value.copy(leftTitle = t)
    }

    fun updateRight(t: String) {
        _uiState.value = _uiState.value.copy(rightTitle = t)
    }

    fun createPk() {
        val s = _uiState.value
        if (s.creating) return
        val left = s.leftTitle.trim()
        val right = s.rightTitle.trim()
        if (!GroupPkValidationPolicy.isValidTitles(left, right)) {
            _uiState.value = s.copy(error = localizedString(R.string.group_play_pk_titles_invalid), notice = null)
            return
        }
        _uiState.value = s.copy(creating = true, error = null, notice = null)
        viewModelScope.launch {
            val body = JSONObject().apply {
                put("leftTitle", left)
                put("rightTitle", right)
            }.toString()
            val resp = GroupPlayHttp.post(authToken(), "/api/chats/$chatId/pk", body)
            if (!resp.ok) {
                _uiState.value = _uiState.value.copy(
                    creating = false,
                    error = com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        resp.errorText,
                        localizedString(R.string.group_play_create_failed)
                    )
                )
            } else {
                _uiState.value = _uiState.value.copy(creating = false, leftTitle = "", rightTitle = "")
                refresh()
            }
        }
    }

    fun vote(pkId: String, choice: String) {
        if (_uiState.value.votingPkId != null) return
        _uiState.value = _uiState.value.copy(votingPkId = pkId, error = null, notice = null)
        viewModelScope.launch {
            val body = JSONObject().put("choice", choice).toString()
            val resp = GroupPlayHttp.post(authToken(), "/api/pk/$pkId/vote", body)
            _uiState.value = _uiState.value.copy(votingPkId = null)
            if (resp.ok) {
                _uiState.value = _uiState.value.copy(notice = localizedString(R.string.group_play_vote_ok), error = null)
                refresh()
            } else {
                _uiState.value = _uiState.value.copy(
                    error = com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        resp.errorText,
                        localizedString(R.string.group_play_vote_failed)
                    )
                )
            }
        }
    }

    fun closePk(pkId: String) {
        if (_closingPkId.value != null) return
        _closingPkId.value = pkId
        viewModelScope.launch {
            val resp = GroupPlayHttp.post(authToken(), "/api/pk/$pkId/close", "{}")
            _closingPkId.value = null
            if (resp.ok) {
                _uiState.value = _uiState.value.copy(
                    notice = localizedString(R.string.group_play_pk_ended),
                    error = null,
                )
                refresh()
            } else {
                _uiState.value = _uiState.value.copy(
                    error = com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        resp.errorText,
                        localizedString(R.string.group_play_close_failed)
                    ),
                )
            }
        }
    }
}

@Composable
fun GroupPkScreen(
    onBack: () -> Unit,
    viewModel: GroupPkViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val closablePkIds by viewModel.closablePkIds.collectAsStateWithLifecycle()
    val closingPkId by viewModel.closingPkId.collectAsStateWithLifecycle()

    GroupPlayScaffold(
        title = stringResource(R.string.group_play_pk_title),
        onBack = onBack
    ) {
        item {
            GroupPlayCard(
                title = stringResource(R.string.group_play_pk_create),
                subtitle = stringResource(R.string.group_play_pk_create_subtitle)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                    OutlinedTextField(
                        value = state.leftTitle,
                        onValueChange = viewModel::updateLeft,
                        label = { Text(stringResource(R.string.group_play_pk_left_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = state.rightTitle,
                        onValueChange = viewModel::updateRight,
                        label = { Text(stringResource(R.string.group_play_pk_right_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { viewModel.createPk() },
                        enabled = !state.creating,
                        modifier = Modifier.fillMaxWidth().heightIn(min = MaodouDesign.Size.minTouchTarget)
                    ) {
                        if (state.creating) {
                            CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconCompact), strokeWidth = MaodouDesign.Stroke.actionIndicator)
                        } else {
                            Text(stringResource(R.string.group_play_pk_create))
                        }
                    }
                }
            }
        }

        state.notice?.let { msg ->
            item { Text(msg, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
        }

        item {
            Text(
                stringResource(R.string.group_play_pk_list_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = MaodouDesign.Spacing.sm)
            )
        }

        when {
            state.loading -> item { GroupPlayLoadingState() }
            state.error != null -> item { GroupPlayErrorState(message = state.error.orEmpty(), onRetry = viewModel::refresh) }
            state.pks.isEmpty() -> item {
                GroupPlayEmptyState(
                    title = stringResource(R.string.group_play_pk_empty_title),
                    description = stringResource(R.string.group_play_pk_empty_desc)
                )
            }
        }

        items(state.pks, key = { it.id }) { pk ->
            PkCard(
                pk = pk,
                voting = state.votingPkId == pk.id,
                onVote = { choice -> viewModel.vote(pk.id, choice) },
                canClose = pk.id in closablePkIds,
                closing = closingPkId == pk.id,
                onClose = { viewModel.closePk(pk.id) },
            )
        }
    }
}

@Composable
private fun PkCard(
    pk: PkListItem,
    voting: Boolean,
    onVote: (String) -> Unit,
    canClose: Boolean,
    closing: Boolean,
    onClose: () -> Unit,
) {
    val total = pk.leftCount + pk.rightCount
    val leftFraction = if (total > 0) pk.leftCount.toFloat() / total else 0.5f
    GroupPlayCard(
        trailing = if (!pk.active) {
            {
                Text(
                    stringResource(R.string.group_play_closed),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        } else null
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    pk.leftTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "${pk.leftCount} : ${pk.rightCount}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    pk.rightTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            GroupPlayDualBar(leftFraction = leftFraction)
            if (pk.active) {
                Row(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                    Button(
                        onClick = { onVote("left") },
                        enabled = !voting,
                        modifier = Modifier.weight(1f).heightIn(min = MaodouDesign.Size.minTouchTarget)
                    ) {
                        Text(stringResource(R.string.group_play_pk_vote_left))
                    }
                    Button(
                        onClick = { onVote("right") },
                        enabled = !voting,
                        modifier = Modifier.weight(1f).heightIn(min = MaodouDesign.Size.minTouchTarget)
                    ) {
                        Text(stringResource(R.string.group_play_pk_vote_right))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    buildString {
                        append(pluralStringResource(R.plurals.group_play_voters_count, pk.totalVoters, pk.totalVoters))
                        pk.votedChoiceTitle?.let {
                            append(" · ")
                            append(stringResource(R.string.group_play_voted_choice, it))
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (voting) CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconSmall), strokeWidth = MaodouDesign.Stroke.actionIndicator)
                if (pk.active && canClose) {
                    TextButton(onClick = onClose, enabled = !closing) {
                        if (closing) {
                            CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconSmall), strokeWidth = MaodouDesign.Stroke.actionIndicator)
                        } else {
                            Text(stringResource(R.string.group_play_pk_end))
                        }
                    }
                }
            }
        }
    }
}
