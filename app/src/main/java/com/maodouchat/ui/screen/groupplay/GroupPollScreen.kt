package com.maodouchat.ui.screen.groupplay

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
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
            _closablePollIds.value = parseClosablePollIds(
                resp.body,
                com.maodouchat.session.CurrentSession.ownerUserId(),
            )
            _uiState.value = _uiState.value.copy(loading = false, polls = polls)
        }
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

@Composable
fun GroupPollScreen(
    onBack: () -> Unit,
    viewModel: GroupPollViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val closablePollIds by viewModel.closablePollIds.collectAsStateWithLifecycle()
    val closingPollId by viewModel.closingPollId.collectAsStateWithLifecycle()

    GroupPlayScaffold(
        title = stringResource(R.string.group_play_poll_title),
        onBack = onBack
    ) {
        item {
            GroupPlayCard(
                title = stringResource(R.string.group_play_poll_create),
                subtitle = stringResource(R.string.group_play_poll_create_subtitle)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = state.question,
                        onValueChange = viewModel::updateQuestion,
                        label = { Text(stringResource(R.string.group_play_poll_question_hint)) },
                        modifier = Modifier.fillMaxWidth()
                    )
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
                                IconButton(
                                    onClick = { viewModel.removeOption(index) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = stringResource(R.string.group_play_poll_remove_option, index + 1),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            } else {
                                Spacer(Modifier.width(48.dp))
                            }
                        }
                    }
                    TextButton(onClick = { viewModel.addOption() }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.group_play_poll_add_option))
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
                        Spacer(modifier = Modifier.width(16.dp))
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
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        if (state.creating) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Text(stringResource(R.string.group_play_poll_create))
                        }
                    }
                }
            }
        }

        state.createdShare?.let { share ->
            item {
                GroupPlayCard(title = stringResource(R.string.group_play_poll_share_title)) {
                    Text(share, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = viewModel::clearCreatedShare, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.group_play_close))
                    }
                }
            }
        }

        state.notice?.let { msg ->
            item {
                Text(msg, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
            }
        }

        item {
            Text(
                stringResource(R.string.group_play_poll_vote),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        if (state.loading) {
            item { GroupPlayLoadingState() }
        } else if (state.error != null) {
            item { GroupPlayErrorState(message = state.error.orEmpty(), onRetry = viewModel::refresh) }
        } else if (state.polls.isEmpty()) {
            item {
                GroupPlayEmptyState(
                    title = stringResource(R.string.group_play_poll_empty_title),
                    description = stringResource(R.string.group_play_vote_hint)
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
    GroupPlayCard(
        title = poll.question,
        trailing = when {
            poll.closed -> {
                {
                    Text(
                        stringResource(R.string.group_play_closed),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
            canClose -> {
                {
                    TextButton(onClick = onClose, enabled = !closing) {
                        if (closing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Text(stringResource(R.string.group_play_poll_end))
                        }
                    }
                }
            }
            else -> null
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            poll.options.forEachIndexed { index, option ->
                val count = poll.counts.getOrElse(index) { 0 }
                val selected = if (poll.multi) index in pendingSelection else index in poll.myVotes
                val clickable = !poll.closed && !voting
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (clickable) {
                                Modifier.clickable {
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
                            } else {
                                Modifier
                            }
                        )
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GroupPlayPercentBar(
                        label = option,
                        count = count,
                        total = poll.totalVoters,
                        selected = selected
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    pluralStringResource(R.plurals.group_play_voters_count, poll.totalVoters, poll.totalVoters),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (poll.closed) {
                    Text(
                        stringResource(R.string.group_play_ended_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (voting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
}
