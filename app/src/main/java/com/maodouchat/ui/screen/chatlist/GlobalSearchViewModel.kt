package com.maodouchat.ui.screen.chatlist

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.maodouchat.R
import com.maodouchat.core.model.Chat
import com.maodouchat.domain.conversation.GlobalSearchMode
import com.maodouchat.domain.conversation.GlobalSearchQueryPolicy
import com.maodouchat.util.RuntimeFlags
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class GlobalSearchViewModel(application: Application) : AndroidViewModel(application) {
    // U02 延伸：仓库入口收进非 ui 的 AppRepositories（不再从 Application 强转后自取 database）。
    internal val searchRepository = com.maodouchat.data.repository.AppRepositories.messageSearch
    internal val chatRepository = com.maodouchat.data.repository.AppRepositories.chats
    internal val _uiState = MutableStateFlow(GlobalSearchUiState())
    val uiState: StateFlow<GlobalSearchUiState> = _uiState.asStateFlow()

    internal var chatsById: Map<String, Chat> = emptyMap()
    internal var localSearchJob: Job? = null
    internal var recentSearchJob: Job? = null
    internal var pendingAiQuery: String? = null
    internal var generation = 0L

    init {
        refreshIndex()
        _uiState.update { it.copy(recentSearches = RecentSearches.load(getApplication())) }
    }

    internal fun text(id: Int): String = getApplication<Application>().getString(id)

    fun onQueryChange(value: String) {
        if (!RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.GLOBAL_SEARCH)) {
            _uiState.update {
                it.copy(
                    query = GlobalSearchQueryPolicy.filterQuery(value),
                    results = emptyList(),
                    isSearching = false,
                    error = text(R.string.global_search_disabled)
                )
            }
            return
        }
        val query = GlobalSearchQueryPolicy.filterQuery(value)
        generation++
        localSearchJob?.cancel()
        _uiState.update {
            it.copy(
                query = query,
                results = emptyList(),
                isSearching = false,
                aiSearchCompleted = false,
                excludedChatCount = 0,
                error = null
            )
        }
        if (_uiState.value.mode == GlobalSearchMode.KEYWORD) {
            scheduleRecentSearch(query)
            scheduleLocalSearch(query)
        }
    }

    fun setMode(mode: GlobalSearchMode) {
        if (_uiState.value.mode == mode) return
        generation++
        localSearchJob?.cancel()
        recentSearchJob?.cancel()
        _uiState.update {
            it.copy(
                mode = mode,
                results = emptyList(),
                isSearching = false,
                aiSearchCompleted = false,
                excludedChatCount = 0,
                error = null
            )
        }
        // AI mode requires explicit confirm via requestAiSearch — never auto-run.
        if (mode == GlobalSearchMode.KEYWORD) scheduleLocalSearch(_uiState.value.query)
    }

    fun setFilterType(filterType: SearchFilterType) {
        if (_uiState.value.filterType == filterType) return
        // A filter change starts a different result set; bump the generation so an
        // in-flight query from the previous filter cannot overwrite the new results.
        generation++
        localSearchJob?.cancel()
        // 旧筛选的结果不能继续挂在界面上：筛选切换后立即清空，由 180ms 防抖后的
        // 新查询填充；否则用户在「图片」页会短暂看到「消息」页的命中。
        _uiState.update { it.copy(filterType = filterType, results = emptyList(), excludedChatCount = 0) }
        if (_uiState.value.mode == GlobalSearchMode.KEYWORD && _uiState.value.query.isNotBlank()) {
            scheduleLocalSearch(_uiState.value.query)
        }
    }

    fun useRecentSearch(query: String) {
        if (query.isBlank()) return
        onQueryChange(query)
    }

    fun clearRecentSearches() {
        recentSearchJob?.cancel()
        RecentSearches.clear(getApplication())
        _uiState.update { it.copy(recentSearches = emptyList()) }
    }

    internal fun recordRecentSearch(query: String) {
        val trimmed = GlobalSearchQueryPolicy.normalizeRecentQuery(query)
        if (trimmed.isBlank()) return
        val updated = RecentSearches.push(getApplication(), trimmed)
        _uiState.update { it.copy(recentSearches = updated) }
    }

    private companion object {
        val SERVER_MESSAGE_ID = Regex("^[A-Za-z0-9_-]{1,100}$")
    }
}
