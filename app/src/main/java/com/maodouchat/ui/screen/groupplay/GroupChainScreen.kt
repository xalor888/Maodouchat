package com.maodouchat.ui.screen.groupplay

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.domain.groups.GroupChainUiState
import com.maodouchat.domain.groups.GroupChainValidationPolicy
import com.maodouchat.domain.groups.GroupPlayJsonPolicy
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

class GroupChainViewModel(application: Application, savedStateHandle: SavedStateHandle) :
    AndroidViewModel(application) {

    val chatId: String = savedStateHandle["chatId"] ?: ""

    private val _uiState = MutableStateFlow(GroupChainUiState())
    val uiState: StateFlow<GroupChainUiState> = _uiState.asStateFlow()
    // 1.314：i18n —— 用资源字符串替代硬编码中文错误文案
    private fun text(id: Int): String = getApplication<Application>().getString(id)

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
                error = text(R.string.group_play_load_failed),
            )
        }
    }

    fun refresh() {
        if (chatId.isBlank()) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(loading = true, error = null)
            val resp = GroupPlayHttp.get(authToken(), "/api/chats/$chatId/chains")
            if (!resp.ok) {
                _uiState.value = _uiState.value.copy(
                    loading = false,
                    error = com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        resp.errorText,
                        text(R.string.group_play_load_failed)
                    )
                )
                return@launch
            }
            val chains = runCatching { GroupPlayJsonPolicy.parseChainList(resp.body) }.getOrNull()
            if (chains == null) {
                _uiState.value = _uiState.value.copy(loading = false, error = text(R.string.group_play_load_failed))
                return@launch
            }
            _uiState.value = _uiState.value.copy(loading = false, chains = chains)
        }
    }

    fun updateTitle(t: String) {
        _uiState.value = _uiState.value.copy(title = t)
    }

    fun updateTopic(t: String) {
        _uiState.value = _uiState.value.copy(topic = t)
    }

    fun createChain() {
        val s = _uiState.value
        if (s.creating) return
        val title = s.title.trim()
        val topic = s.topic.trim()
        if (!GroupChainValidationPolicy.isValidTitle(title) || !GroupChainValidationPolicy.isValidTopic(topic)) {
            _uiState.value = s.copy(error = text(R.string.group_play_chain_title_invalid))
            return
        }
        _uiState.value = s.copy(creating = true, error = null)
        viewModelScope.launch {
            val body = JSONObject().apply {
                put("title", title)
                put("topic", topic)
                put("maxEntries", 200)
            }.toString()
            val resp = GroupPlayHttp.post(authToken(), "/api/chats/$chatId/chains", body)
            if (!resp.ok) {
                _uiState.value = _uiState.value.copy(
                    creating = false,
                    error = com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        resp.errorText,
                        text(R.string.group_play_create_failed)
                    )
                )
            } else {
                _uiState.value = _uiState.value.copy(creating = false, title = "", topic = "")
                refresh()
            }
        }
    }

    fun openChain(chainId: String) {
        viewModelScope.launch {
            val resp = GroupPlayHttp.get(authToken(), "/api/chains/$chainId")
            if (!resp.ok) {
                _uiState.value = _uiState.value.copy(
                    error = com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        resp.errorText,
                        text(R.string.group_play_chain_not_found)
                    )
                )
                return@launch
            }
            val detail = GroupPlayJsonPolicy.parseChainDetail(resp.body)
            if (detail == null) {
                _uiState.value = _uiState.value.copy(error = text(R.string.group_play_chain_not_found))
                return@launch
            }
            _uiState.value = _uiState.value.copy(detail = detail)
        }
    }

    fun closeDetail() {
        _uiState.value = _uiState.value.copy(detail = null)
    }

    fun updateEntryInput(v: String) {
        _uiState.value = _uiState.value.copy(entryInput = v)
    }

    fun joinChain() {
        val detail = _uiState.value.detail ?: return
        if (detail.submitting) return
        if (!GroupChainValidationPolicy.canJoin(detail.myJoined, detail.active)) {
            _uiState.value = _uiState.value.copy(error = text(R.string.group_play_chain_entry_failed))
            return
        }
        val content = _uiState.value.entryInput.trim()
        if (!GroupChainValidationPolicy.isValidEntryContent(content)) {
            _uiState.value = _uiState.value.copy(error = text(R.string.group_play_chain_entry_failed))
            return
        }
        _uiState.value = _uiState.value.copy(detail = detail.copy(submitting = true), error = null)
        viewModelScope.launch {
            val body = JSONObject().put("content", content).toString()
            val resp = GroupPlayHttp.post(authToken(), "/api/chains/${detail.chainId}/entries", body)
            if (resp.ok) {
                _uiState.value = _uiState.value.copy(
                    entryInput = "",
                    detail = detail.copy(submitting = false, myJoined = true)
                )
                openChain(detail.chainId)
                refresh()
            } else {
                _uiState.value = _uiState.value.copy(
                    detail = detail.copy(submitting = false),
                    error = com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        resp.errorText,
                        text(R.string.group_play_chain_entry_failed)
                    )
                )
            }
        }
    }

}

@Composable
fun GroupChainScreen(
    onBack: () -> Unit,
    viewModel: GroupChainViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    GroupPlayScaffold(
        title = stringResource(R.string.group_play_chain_title),
        onBack = onBack
    ) {
        item {
            GroupPlayCard(
                title = stringResource(R.string.group_play_chain_create),
                subtitle = stringResource(R.string.group_play_chain_create_subtitle)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                    OutlinedTextField(
                        value = state.title,
                        onValueChange = viewModel::updateTitle,
                        label = { Text(stringResource(R.string.group_play_chain_title_hint)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = state.topic,
                        onValueChange = viewModel::updateTopic,
                        label = { Text(stringResource(R.string.group_play_chain_topic_hint)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { viewModel.createChain() },
                        enabled = !state.creating,
                        modifier = Modifier.fillMaxWidth().heightIn(min = MaodouDesign.Size.minTouchTarget)
                    ) {
                        if (state.creating) {
                            CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconCompact), strokeWidth = MaodouDesign.Stroke.actionIndicator)
                        } else {
                            Text(stringResource(R.string.group_play_chain_create))
                        }
                    }
                }
            }
        }

        item {
            Text(
                stringResource(R.string.group_play_chain_list_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = MaodouDesign.Spacing.sm)
            )
        }

        when {
            state.loading -> item { GroupPlayLoadingState() }
            state.error != null && state.chains.isEmpty() ->
                item { GroupPlayErrorState(message = state.error.orEmpty(), onRetry = viewModel::refresh) }
            state.chains.isEmpty() -> item {
                GroupPlayEmptyState(
                    title = stringResource(R.string.group_play_chain_empty_title),
                    description = stringResource(R.string.group_play_chain_empty_desc)
                )
            }
        }

        state.error?.takeIf { state.chains.isNotEmpty() }?.let { err ->
            item {
                Text(
                    com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        err,
                        stringResource(R.string.error_operation_failed)
                    ),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        items(state.chains, key = { it.id }) { chain ->
            val detail = state.detail
            val expanded = detail != null && detail.chainId == chain.id
            GroupPlayCard(
                trailing = if (chain.myJoined) {
                    {
                        Text(
                            stringResource(R.string.group_play_chain_joined),
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                } else null
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.openChain(chain.id) }
                        .heightIn(min = MaodouDesign.Size.minTouchTarget),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)
                ) {
                    Text(
                        chain.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        chain.topic,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.group_play_chain_progress, chain.entryCount, chain.maxEntries),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        if (!chain.active) {
                            Text(
                                stringResource(R.string.group_play_closed),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (expanded && detail != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.group_play_chain_detail_title, detail.entryCount, detail.maxEntries),
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { viewModel.closeDetail() },
                                modifier = Modifier.size(MaodouDesign.Size.minTouchTarget)
                            ) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.group_play_close),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (detail.entries.isEmpty()) {
                            Text(
                                stringResource(R.string.group_play_chain_detail_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        detail.entries.forEach { entry ->
                            Text(
                                "${entry.sequence}. ${entry.userId}: ${entry.content}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (!detail.active) {
                            Text(
                                stringResource(R.string.group_play_chain_ended),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else if (detail.myJoined) {
                            Text(
                                stringResource(R.string.group_play_chain_joined),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelMedium
                            )
                        } else {
                            OutlinedTextField(
                                value = state.entryInput,
                                onValueChange = viewModel::updateEntryInput,
                                label = { Text(stringResource(R.string.group_play_chain_entry_hint)) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = { viewModel.joinChain() },
                                enabled = !detail.submitting,
                                modifier = Modifier.fillMaxWidth().heightIn(min = MaodouDesign.Size.minTouchTarget)
                            ) {
                                if (detail.submitting) {
                                    CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconCompact), strokeWidth = MaodouDesign.Stroke.actionIndicator)
                                } else {
                                    Text(stringResource(R.string.group_play_chain_join))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
