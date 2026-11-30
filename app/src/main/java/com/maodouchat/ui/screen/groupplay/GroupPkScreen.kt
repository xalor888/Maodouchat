package com.maodouchat.ui.screen.groupplay

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
                    error = resp.errorText ?: localizedString(R.string.group_play_load_failed)
                )
                return@launch
            }
            val pks = runCatching { GroupPlayJsonPolicy.parsePkList(resp.body) }.getOrNull()
            if (pks == null) {
                _uiState.value = _uiState.value.copy(loading = false, error = localizedString(R.string.group_play_load_failed))
                return@launch
            }
            _closablePkIds.value = parseClosablePkIds(resp.body)
            _uiState.value = _uiState.value.copy(loading = false, pks = pks)
        }
    }

    /** PkDto 带 creatorId，但共享的 PkListItem 不含；这里只为本页解析“我创建的”。 */
    private fun parseClosablePkIds(body: String): Set<String> {
        val me = com.maodouchat.session.CurrentSession.ownerUserId()
        if (me.isBlank()) return emptySet()
        return runCatching {
            val array = org.json.JSONArray(body)
            buildSet {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    if (item.optString("creatorId") == me) {
                        item.optString("id").takeIf(String::isNotBlank)?.let(::add)
                    }
                }
            }
        }.getOrDefault(emptySet())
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
                    error = resp.errorText ?: localizedString(R.string.group_play_create_failed)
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
                    error = resp.errorText ?: localizedString(R.string.group_play_vote_failed)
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
                    error = resp.errorText ?: localizedString(R.string.group_play_close_failed),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupPkScreen(
    onBack: () -> Unit,
    viewModel: GroupPkViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val closablePkIds by viewModel.closablePkIds.collectAsStateWithLifecycle()
    val closingPkId by viewModel.closingPkId.collectAsStateWithLifecycle()


    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.group_play_pk_title), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.group_play_back), tint = MaterialTheme.colorScheme.primary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { padding ->
        LazyColumn(
            // 9.4xx：imePadding 防止键盘遮挡输入框
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // 9.4xx：两个输入框上下排列（此前一行内 weight(1f) 夹 "vs" 被压成窄条）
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
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (state.creating) CircularProgressIndicator(modifier = Modifier.width(20.dp).height(20.dp))
                        else Text(stringResource(R.string.group_play_pk_create))
                    }
                }
            }

            state.notice?.let { msg ->
                item { Text(msg, color = MaterialTheme.colorScheme.primary) }
            }
            state.error?.let { err ->
                item { Text(err, color = MaterialTheme.colorScheme.error) }
            }

            if (state.loading) {
                item { CircularProgressIndicator(modifier = Modifier.padding(24.dp)) }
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
                HorizontalDivider()
            }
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row {
            Text(
                "${pk.leftTitle}  ${pk.leftCount}  :  ${pk.rightCount}  ${pk.rightTitle}",
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f)
            )
            if (!pk.active) Text(stringResource(R.string.group_play_closed), color = MaterialTheme.colorScheme.outline)
            else if (canClose) {
                TextButton(onClick = onClose, enabled = !closing) {
                    if (closing) {
                        CircularProgressIndicator(modifier = Modifier.width(16.dp).height(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.group_play_pk_end))
                    }
                }
            }
        }
        if (pk.active) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onVote("left") },
                    enabled = !voting,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.group_play_pk_vote_left))
                }
                Button(
                    onClick = { onVote("right") },
                    enabled = !voting,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.group_play_pk_vote_right))
                }
            }
        }
        Text(
            buildString {
                append(pluralStringResource(R.plurals.group_play_voters_count, pk.totalVoters, pk.totalVoters))
                pk.votedChoiceTitle?.let {
                    append(" · ")
                    append(stringResource(R.string.group_play_voted_choice, it))
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline
        )
        if (voting) CircularProgressIndicator(modifier = Modifier.width(16.dp).height(16.dp))
    }
}
