package com.maodouchat.ui.screen.groupplay

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.domain.groups.GroupCheckinUiState
import com.maodouchat.domain.groups.GroupPlayJsonPolicy
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

class GroupCheckinViewModel(application: Application, savedStateHandle: SavedStateHandle) :
    AndroidViewModel(application) {

    val chatId: String = savedStateHandle["chatId"] ?: ""

    private val _uiState = MutableStateFlow(GroupCheckinUiState())
    val uiState: StateFlow<GroupCheckinUiState> = _uiState.asStateFlow()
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
            val meResp = GroupPlayHttp.get(authToken(), "/api/chats/$chatId/checkins/me")
            val rankResp = GroupPlayHttp.get(authToken(), "/api/chats/$chatId/checkins/rank")
            if (!meResp.ok || !rankResp.ok) {
                _uiState.value = _uiState.value.copy(
                    loading = false,
                    error = com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        meResp.errorText ?: rankResp.errorText,
                        localizedString(R.string.group_play_load_failed)
                    )
                )
                return@launch
            }
            val me = runCatching { JSONObject(meResp.body) }.getOrNull()
            val ranking = runCatching { GroupPlayJsonPolicy.parseCheckinRanking(rankResp.body) }.getOrNull()
            if (me == null || ranking == null) {
                _uiState.value = _uiState.value.copy(loading = false, error = localizedString(R.string.group_play_load_failed))
                return@launch
            }
            _uiState.value = _uiState.value.copy(
                loading = false,
                checkedIn = me.optBoolean("alreadyCheckedIn"),
                streak = me.optInt("streak"),
                totalCount = me.optInt("totalCount"),
                todayRank = me.optInt("todayRank"),
                todayCount = me.optInt("todayCount"),
                ranking = ranking
            )
        }
    }

    fun checkIn() {
        if (_uiState.value.checking || _uiState.value.checkedIn) return
        _uiState.value = _uiState.value.copy(checking = true, error = null)
        viewModelScope.launch {
            val resp = GroupPlayHttp.post(authToken(), "/api/chats/$chatId/checkins", "{}")
            if (!resp.ok) {
                _uiState.value = _uiState.value.copy(
                    checking = false,
                    error = com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
                        resp.errorText,
                        localizedString(R.string.group_play_checkin_failed)
                    )
                )
            } else {
                _uiState.value = _uiState.value.copy(checking = false)
                refresh()
            }
        }
    }
}

@Composable
fun GroupCheckinScreen(
    onBack: () -> Unit,
    viewModel: GroupCheckinViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    GroupPlayScaffold(
        title = stringResource(R.string.group_play_checkin_title),
        onBack = onBack
    ) {
        item {
            GroupPlayCard {
                Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md), modifier = Modifier.fillMaxWidth()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sectionGap)) {
                        StreakStat(
                            value = state.streak.toString(),
                            label = stringResource(R.string.group_play_checkin_streak_label),
                            modifier = Modifier.weight(1f)
                        )
                        StreakStat(
                            value = pluralStringResource(
                                R.plurals.group_play_checkin_total,
                                state.totalCount,
                                state.totalCount
                            ),
                            label = stringResource(R.string.group_play_checkin_total_label),
                            modifier = Modifier.weight(1f)
                        )
                        StreakStat(
                            value = if (state.todayRank > 0) "#${state.todayRank}" else "—",
                            label = stringResource(R.string.group_play_checkin_rank_label),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    // 连续天数可视化：最近 7 天圆点，天数越多点亮越多（不臆造具体某天，只表达连续强度）
                    CheckinStreakDots(streak = state.streak)
                    if (state.todayRank > 0) {
                        Text(
                            stringResource(
                                R.string.group_play_checkin_rank,
                                state.todayRank,
                                state.todayCount.coerceAtLeast(state.todayRank)
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Button(
                        onClick = { viewModel.checkIn() },
                        enabled = !state.checkedIn && !state.checking && !state.loading,
                        modifier = Modifier.fillMaxWidth().heightIn(min = MaodouDesign.Size.minTouchTarget)
                    ) {
                        if (state.checking) {
                            CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconCompact), strokeWidth = MaodouDesign.Stroke.actionIndicator)
                        } else {
                            Text(stringResource(if (state.checkedIn) R.string.group_play_checkin_done else R.string.group_play_checkin_now))
                        }
                    }
                }
            }
        }

        item {
            Text(
                stringResource(R.string.group_play_checkin_leaderboard),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = MaodouDesign.Spacing.sm)
            )
        }

        when {
            state.loading -> item { GroupPlayLoadingState() }
            state.error != null -> item { GroupPlayErrorState(message = state.error.orEmpty(), onRetry = viewModel::refresh) }
            state.ranking.isEmpty() -> item {
                GroupPlayEmptyState(
                    title = stringResource(R.string.group_play_checkin_empty_title),
                    description = stringResource(R.string.group_play_checkin_empty_desc)
                )
            }
        }

        itemsIndexed(state.ranking, key = { _, entry -> entry.userId }) { index, entry ->
            GroupPlayCard {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "${index + 1}",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.width(MaodouDesign.Size.leadingTileSize)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.userId,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        Text(
                            pluralStringResource(R.plurals.group_play_checkin_streak, entry.streak, entry.streak),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = entry.totalCount.toString(),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun StreakStat(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun CheckinStreakDots(streak: Int) {
    val days = 7
    val lit = streak.coerceIn(0, days)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(days) { i ->
            val active = i < lit
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(
                        if (active) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
            )
        }
    }
}
