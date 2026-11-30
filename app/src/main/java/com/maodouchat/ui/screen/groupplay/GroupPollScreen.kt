package com.maodouchat.ui.screen.groupplay

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import com.maodouchat.data.repository.GroupPollNetworkRepository
import com.maodouchat.domain.groups.GroupPlayErrorPolicy
import com.maodouchat.domain.groups.GroupPlayJsonPolicy
import com.maodouchat.domain.groups.GroupPollPolicy
import com.maodouchat.domain.groups.GroupPollUiState
import com.maodouchat.domain.groups.PollListItem
import com.maodouchat.ui.theme.LocalChatPalette
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class GroupPollViewModel(application: Application, savedStateHandle: SavedStateHandle) :
    AndroidViewModel(application) {

    val chatId: String = savedStateHandle["chatId"] ?: ""

    private val _uiState = MutableStateFlow(GroupPollUiState())
    val uiState: StateFlow<GroupPollUiState> = _uiState.asStateFlow()
    private val _closablePollIds = MutableStateFlow<Set<String>>(emptySet())
    val closablePollIds: StateFlow<Set<String>> = _closablePollIds.asStateFlow()
    private val _closingPollId = MutableStateFlow<String?>(null)
    val closingPollId: StateFlow<String?> = _closingPollId.asStateFlow()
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
            // 9.4xx：/polls/sync 的 PollSnapshot 不含 myVotes（已投状态永远不显示），
            // 改用 /polls 端点（PollDto 含 myVotes）
            val resp = GroupPlayHttp.get(authToken(), "/api/chats/$chatId/polls")
            if (!resp.ok) {
                _uiState.value = _uiState.value.copy(
                    loading = false,
                    error = resp.errorText ?: localizedString(R.string.group_play_load_failed)
                )
                return@launch
            }
            val polls = runCatching { GroupPlayJsonPolicy.parsePolls(resp.body) }.getOrNull()
            if (polls == null) {
                _uiState.value = _uiState.value.copy(loading = false, error = localizedString(R.string.group_play_load_failed))
                return@launch
            }
            _closablePollIds.value = parseClosablePollIds(resp.body)
            _uiState.value = _uiState.value.copy(loading = false, polls = polls)
        }
    }

    /** PollDto 带 creatorId，但共享的 PollListItem 不含；这里只为本页解析“我创建的”。 */
    private fun parseClosablePollIds(body: String): Set<String> {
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

    fun updateQuestion(q: String) {
        _uiState.value = _uiState.value.copy(question = q)
    }

    fun updateOption(index: Int, value: String) {
        val options = _uiState.value.options.toMutableList()
        if (index in options.indices) options[index] = value
        _uiState.value = _uiState.value.copy(options = options)
    }

    fun addOption() {
        val options = _uiState.value.options.toMutableList()
        if (options.size < 12) options.add("")
        _uiState.value = _uiState.value.copy(options = options)
    }

    fun removeOption(index: Int) {
        val options = _uiState.value.options.toMutableList()
        if (options.size > 2 && index in options.indices) options.removeAt(index)
        _uiState.value = _uiState.value.copy(options = options)
    }

    fun toggleMulti() {
        _uiState.value = _uiState.value.copy(multi = !_uiState.value.multi)
    }

    fun toggleAnonymous() {
        _uiState.value = _uiState.value.copy(anonymous = !_uiState.value.anonymous)
    }

    fun createPoll() {
        val s = _uiState.value
        val question = s.question.trim()
        val options = GroupPollPolicy.sanitizePollOptions(s.options)
        if (!GroupPollPolicy.isValidPollQuestion(question) || !GroupPollPolicy.isValidPollOptions(options)) {
            _uiState.value = s.copy(error = localizedString(R.string.group_play_poll_invalid), notice = null)
            return
        }
        if (s.creating) return
        _uiState.value = s.copy(creating = true, error = null, notice = null)
        viewModelScope.launch {
            val result = GroupPollNetworkRepository().createPoll(authToken(), chatId, question, options, s.multi, s.anonymous)
            // 9.4xx：接口返回整段 PollDto JSON（executeForText 原始 body），
            // 此前把整段 JSON 当 pollId 塞进分享快捷符 → 群友无法投票
            val pollId = result.getOrNull()?.let { GroupPlayJsonPolicy.parsePollId(it) }
            if (pollId == null) {
                val fail = result.exceptionOrNull()?.message.orEmpty()
                val serverError = GroupPlayErrorPolicy.serverErrorText(fail)
                _uiState.value = _uiState.value.copy(
                    creating = false,
                    error = serverError ?: localizedString(R.string.group_play_create_failed)
                )
            } else {
                val share = GroupPollPolicy.formatPollShare(pollId, question, options, s.multi)
                _uiState.value = _uiState.value.copy(
                    creating = false,
                    createdShare = share,
                    question = "",
                    options = mutableListOf("", "")
                )
                refresh()
            }
        }
    }

    fun clearCreatedShare() {
        _uiState.value = _uiState.value.copy(createdShare = null)
    }

    fun vote(pollId: String, indexes: List<Int>) {
        if (_uiState.value.votingPollId != null) return
        _uiState.value = _uiState.value.copy(votingPollId = pollId, error = null, notice = null)
        viewModelScope.launch {
            val result = GroupPollNetworkRepository().votePoll(authToken(), pollId, indexes)
            _uiState.value = _uiState.value.copy(votingPollId = null)
            if (result.isSuccess) {
                _uiState.value = _uiState.value.copy(notice = localizedString(R.string.group_play_vote_ok), error = null)
                refresh()
            } else {
                val fail = result.exceptionOrNull()?.message.orEmpty()
                val serverError = GroupPlayErrorPolicy.serverErrorText(fail)
                _uiState.value = _uiState.value.copy(error = serverError ?: localizedString(R.string.group_play_vote_failed))
            }
        }
    }

    fun closePoll(pollId: String) {
        if (_closingPollId.value != null) return
        _closingPollId.value = pollId
        viewModelScope.launch {
            val resp = GroupPlayHttp.post(authToken(), "/api/polls/$pollId/close", "{}")
            _closingPollId.value = null
            if (resp.ok) {
                _uiState.value = _uiState.value.copy(
                    notice = localizedString(R.string.group_play_poll_ended),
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
fun GroupPollScreen(
    onBack: () -> Unit,
    viewModel: GroupPollViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val closablePollIds by viewModel.closablePollIds.collectAsStateWithLifecycle()
    val closingPollId by viewModel.closingPollId.collectAsStateWithLifecycle()


    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.group_play_poll_title), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.group_play_back), tint = MaterialTheme.colorScheme.primary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        LazyColumn(
            // 9.4xx：imePadding 防止键盘遮挡输入框
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 创建投票
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = state.question,
                        onValueChange = viewModel::updateQuestion,
                        label = { Text(stringResource(R.string.group_play_poll_question_hint)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    // 9.4xx：选项行整行宽度 + 独立删除按钮，避免拥挤误触
                    state.options.forEachIndexed { index, opt ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = opt,
                                onValueChange = { viewModel.updateOption(index, it) },
                                label = { Text(stringResource(R.string.group_play_poll_option_hint, index + 1)) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            if (state.options.size > 2) {
                                TextButton(
                                    onClick = { viewModel.removeOption(index) },
                                    modifier = Modifier.width(48.dp)
                                ) {
                                    Text("✕", color = LocalChatPalette.current.textSecondary)
                                }
                            } else {
                                Spacer(Modifier.width(48.dp))
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(stringResource(R.string.group_play_poll_add_option),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { viewModel.addOption() })
                    }
                    // 无障碍：整行可点（Checkbox 传 null 避免无名第二目标），TalkBack 读行即读选项名。
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.toggleable(value = state.multi, onValueChange = { viewModel.toggleMulti() })
                        ) {
                            Checkbox(checked = state.multi, onCheckedChange = null)
                            Text(stringResource(R.string.group_play_poll_multi))
                        }
                        Spacer(Modifier.width(16.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.toggleable(value = state.anonymous, onValueChange = { viewModel.toggleAnonymous() })
                        ) {
                            Checkbox(checked = state.anonymous, onCheckedChange = null)
                            Text(stringResource(R.string.group_play_poll_anonymous))
                        }
                    }
                    Button(
                        onClick = { viewModel.createPoll() },
                        enabled = !state.creating,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (state.creating) CircularProgressIndicator(modifier = Modifier.width(20.dp).height(20.dp))
                        else Text(stringResource(R.string.group_play_poll_create))
                    }
                }
            }

            state.createdShare?.let { share ->
                item {
                    Column {
                        Text(share, style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = viewModel::clearCreatedShare) {
                            Text(stringResource(R.string.group_play_close))
                        }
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

            item {
                Text(stringResource(R.string.group_play_poll_vote), style = MaterialTheme.typography.titleMedium)
            }
            if (!state.loading && state.polls.isEmpty() && state.error == null) {
                item {
                    Text(
                        stringResource(R.string.group_play_vote_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
            items(state.polls, key = { it.id }) { poll ->
                PollCard(
                    poll = poll,
                    voting = state.votingPollId == poll.id,
                    onVote = { indexes -> viewModel.vote(poll.id, indexes) },
                    canClose = poll.id in closablePollIds,
                    closing = closingPollId == poll.id,
                    onClose = { viewModel.closePoll(poll.id) },
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun PollCard(
    poll: PollListItem,
    voting: Boolean,
    onVote: (List<Int>) -> Unit,
    canClose: Boolean,
    closing: Boolean,
    onClose: () -> Unit,
) {
    var pendingSelection by remember(poll.id, poll.myVotes) { mutableStateOf(poll.myVotes.toSet()) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row {
            Text(poll.question, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (poll.closed) Text(stringResource(R.string.group_play_closed), color = MaterialTheme.colorScheme.outline)
            else if (canClose) {
                TextButton(onClick = onClose, enabled = !closing) {
                    if (closing) {
                        CircularProgressIndicator(modifier = Modifier.width(16.dp).height(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.group_play_poll_end))
                    }
                }
            }
        }
        poll.options.forEachIndexed { index, option ->
            val count = poll.counts.getOrElse(index) { 0 }
            val selected = if (poll.multi) index in pendingSelection else index in poll.myVotes
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !poll.closed && !voting) {
                        if (!poll.multi) {
                            onVote(listOf(index))
                        } else {
                            val next = if (index in pendingSelection) {
                                pendingSelection - index
                            } else {
                                pendingSelection + index
                            }
                            // 服务端拒绝空投票；至少保留一个已选项。
                            if (next.isNotEmpty()) {
                                pendingSelection = next
                                onVote(next.sorted())
                            }
                        }
                    }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (poll.multi) {
                    Checkbox(checked = selected, onCheckedChange = null)
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = if (poll.multi) "$option  ($count)" else "${if (selected) "●" else "○"} $option  ($count)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
            }
        }
        Text(
            pluralStringResource(R.plurals.group_play_voters_count, poll.totalVoters, poll.totalVoters),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline
        )
        if (voting) CircularProgressIndicator(modifier = Modifier.width(16.dp).height(16.dp))
    }
}
