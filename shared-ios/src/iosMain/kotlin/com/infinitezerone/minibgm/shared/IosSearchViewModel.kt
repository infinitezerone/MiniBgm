package com.infinitezerone.minibgm.shared

import com.infinitezerone.minibgm.shared.presentation.search.SharedSearchSort
import com.infinitezerone.minibgm.shared.presentation.search.SharedSearchViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** SwiftUI 侧搜索页整体状态快照。 */
data class IosSearchUiState(
    val query: String,
    val hasSearched: Boolean,
    val selectedSort: String,
    val isLoading: Boolean,
    val isLoadingMore: Boolean,
    val hasMore: Boolean,
    val results: List<IosSubjectSummary>,
    val searchHistory: List<String>,
    val isOfflineFallback: Boolean,
    val errorMessage: String?,
)

/**
 * Swift Export 薄适配器：100% 委托给 `:shared-presentation` 的 [SharedSearchViewModel]，
 * iOS 与 Android 共用游标分页、排序、搜索历史与离线降级逻辑。
 */
class IosSearchViewModel internal constructor(
    private val shared: SharedSearchViewModel,
) {
    val uiState: Flow<IosSearchUiState> =
        shared.uiState.map { state ->
            IosSearchUiState(
                query = state.query,
                hasSearched = state.hasSearched,
                selectedSort = state.selectedSort.serverSort,
                isLoading = state.isLoading,
                isLoadingMore = state.isLoadingMore,
                hasMore = state.hasMore,
                results =
                    state.results.map { subject ->
                        IosSubjectSummary(
                            id = subject.id,
                            title = subject.nameCn.ifBlank { subject.name },
                            subtitle = if (subject.nameCn.isNotBlank() && subject.name != subject.nameCn) subject.name else "",
                            coverUrl = subject.images?.common?.ifBlank { subject.images?.large.orEmpty() }.orEmpty(),
                            ratingScore = subject.rating?.score ?: 0.0,
                            airDate = subject.date.ifBlank { subject.airDate },
                        )
                    },
                searchHistory = state.searchHistory,
                isOfflineFallback = state.isOfflineFallback,
                errorMessage = state.error,
            )
        }

    fun onQueryChange(query: String) = shared.onQueryChange(query)

    fun onSortChange(serverSort: String) = shared.onSortChange(SharedSearchSort.fromServerSort(serverSort))

    fun search(query: String) = shared.search(query)

    fun loadMore() = shared.loadMore()

    fun deleteHistoryItem(query: String) = shared.deleteHistoryItem(query)

    fun clearAllHistory() = shared.clearAllHistory()

    fun clearQuery() = shared.clearQuery()

    fun clear() = shared.clear()
}
