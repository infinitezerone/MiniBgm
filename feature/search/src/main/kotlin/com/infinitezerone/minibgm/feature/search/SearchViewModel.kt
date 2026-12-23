package com.infinitezerone.minibgm.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.infinitezerone.minibgm.core.data.repository.AuthRepository
import com.infinitezerone.minibgm.core.data.repository.CollectionRepository
import com.infinitezerone.minibgm.core.data.repository.ScheduleRepository
import com.infinitezerone.minibgm.core.data.repository.SearchRepository
import com.infinitezerone.minibgm.core.model.CollectionType
import com.infinitezerone.minibgm.core.model.Subject
import com.infinitezerone.minibgm.shared.presentation.search.SharedSearchSort
import com.infinitezerone.minibgm.shared.presentation.search.SharedSearchUiState
import com.infinitezerone.minibgm.shared.presentation.search.SharedSearchUserMessage
import com.infinitezerone.minibgm.shared.presentation.search.SharedSearchViewMode
import com.infinitezerone.minibgm.shared.presentation.search.SharedSearchViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Android 端 `SearchViewModel` 生命周期宿主：
 * 全部搜索状态机、游标分页、双轨排序、离线降级与收藏写回已下沉至 `:shared-presentation` 的
 * [SharedSearchViewModel]，此处仅注入 `viewModelScope` 并向 Android Compose UI 映射状态快照。
 */
class SearchViewModel(
    searchRepository: SearchRepository,
    collectionRepository: CollectionRepository,
    authRepository: AuthRepository,
    scheduleRepository: ScheduleRepository,
) : ViewModel() {
    private val shared =
        SharedSearchViewModel(
            searchRepository = searchRepository,
            collectionRepository = collectionRepository,
            authRepository = authRepository,
            scheduleRepository = scheduleRepository,
            externalScope = viewModelScope,
        )

    /** 一次性语义提示事件（UI 层映射为本地化文案）。 */
    val userMessage: Flow<SharedSearchUserMessage> get() = shared.userMessage

    val uiState: StateFlow<SearchUiState> =
        shared.uiState
            .map { it.toAndroidUiState() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = shared.uiState.value.toAndroidUiState(),
            )

    val listScrollIndex: Int get() = shared.listScrollIndex
    val listScrollOffset: Int get() = shared.listScrollOffset
    val gridScrollIndex: Int get() = shared.gridScrollIndex
    val gridScrollOffset: Int get() = shared.gridScrollOffset
    val searchGeneration: Int get() = shared.searchGeneration

    fun onQueryChange(query: String) = shared.onQueryChange(query)

    fun onTypeSelect(type: Int) = shared.onTypeSelect(type)

    fun onSortChange(sort: SearchSort) = shared.onSortChange(SharedSearchSort.fromServerSort(sort.serverSort))

    fun onViewModeToggle() = shared.onViewModeToggle()

    fun toggleCollection(
        subject: Subject,
        targetType: CollectionType,
    ) = shared.toggleCollection(subject, targetType)

    fun dismissLoginPrompt() = shared.dismissLoginPrompt()

    fun search(overrideQuery: String? = null) = shared.search(overrideQuery)

    fun deleteHistoryItem(query: String) = shared.deleteHistoryItem(query)

    fun clearAllHistory() = shared.clearAllHistory()

    fun onListScrollPositionChanged(
        index: Int,
        offset: Int,
    ) = shared.onListScrollPositionChanged(index, offset)

    fun onGridScrollPositionChanged(
        index: Int,
        offset: Int,
    ) = shared.onGridScrollPositionChanged(index, offset)

    fun clearQuery() = shared.clearQuery()

    fun loadMore() = shared.loadMore()

    private fun SharedSearchUiState.toAndroidUiState(): SearchUiState =
        SearchUiState(
            query = query,
            hasSearched = hasSearched,
            selectedType = selectedType,
            selectedSort = SearchSort.entries.firstOrNull { it.serverSort == selectedSort.serverSort } ?: SearchSort.MATCH,
            viewMode =
                when (viewMode) {
                    SharedSearchViewMode.LIST -> SearchViewMode.LIST
                    SharedSearchViewMode.GRID -> SearchViewMode.GRID
                },
            isLoading = isLoading,
            isLoadingMore = isLoadingMore,
            hasMore = hasMore,
            totalCount = totalCount,
            results = results,
            localMatches = localMatches,
            // 弱网降级无服务端消息时给出占位符（SearchScreen/SearchResultsContainer 会用本地化文案兜底）
            offlineNotice =
                if (isOfflineFallback) {
                    offlineNotice ?: ""
                } else {
                    null
                },
            userCollections = userCollections,
            showLoginPromptDialog = showLoginPromptDialog,
            error = error,
            searchHistory = searchHistory,
        )
}
