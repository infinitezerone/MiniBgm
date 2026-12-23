package com.infinitezerone.minibgm.shared.presentation.search

import com.infinitezerone.minibgm.core.common.AppResult
import com.infinitezerone.minibgm.core.data.repository.AuthRepository
import com.infinitezerone.minibgm.core.data.repository.CollectionRepository
import com.infinitezerone.minibgm.core.data.repository.ScheduleRepository
import com.infinitezerone.minibgm.core.data.repository.SearchRepository
import com.infinitezerone.minibgm.core.model.CollectionType
import com.infinitezerone.minibgm.core.model.LocalSubjectMatch
import com.infinitezerone.minibgm.core.model.Subject
import com.infinitezerone.minibgm.core.model.SubjectType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PAGE_SIZE = 20

/** 跨端搜索排序维度（直接对接 Bangumi 官方 v0 服务端排序规则，不含本地化文案）。 */
enum class SharedSearchSort(
    val serverSort: String,
) {
    MATCH("match"),
    HEAT("heat"),
    SCORE("score"),
    RANK("rank"),
    ;

    companion object {
        fun fromServerSort(serverSort: String): SharedSearchSort =
            entries.firstOrNull { it.serverSort == serverSort } ?: MATCH
    }
}

/** 跨端搜索视图模式。 */
enum class SharedSearchViewMode {
    LIST,
    GRID,
}

/**
 * 一次性搜索用户提示语义事件（零 `@StringRes` / 零中文硬编码，由 Android / iOS UI 层解析）。
 */
sealed interface SharedSearchUserMessage {
    data class Marked(
        val collectionType: CollectionType,
        val subjectType: SubjectType,
    ) : SharedSearchUserMessage

    data class CheckinFailed(
        val serverMessage: String? = null,
    ) : SharedSearchUserMessage
}

/** 跨端共享的搜索 UI 状态快照。 */
data class SharedSearchUiState(
    val query: String = "",
    val hasSearched: Boolean = false,
    val selectedType: Int = 0,
    val selectedSort: SharedSearchSort = SharedSearchSort.MATCH,
    val viewMode: SharedSearchViewMode = SharedSearchViewMode.LIST,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val totalCount: Int = 0,
    val results: List<Subject> = emptyList(),
    val localMatches: List<LocalSubjectMatch> = emptyList(),
    /** 是否处于弱网/离线本地索引降级态（UI 在 [offlineNotice] 为空时展示本地化默认文案）。 */
    val isOfflineFallback: Boolean = false,
    val offlineNotice: String? = null,
    val userCollections: Map<Long, CollectionType> = emptyMap(),
    val showLoginPromptDialog: Boolean = false,
    val error: String? = null,
    val searchHistory: List<String> = emptyList(),
)

private data class SearchIntent(
    val text: String = "",
    val hasSearched: Boolean = false,
    val selectedType: Int = 0,
    val selectedSort: SharedSearchSort = SharedSearchSort.MATCH,
)

private data class SearchRequestKey(
    val query: String,
    val type: Int,
    val sort: SharedSearchSort,
)

private fun SearchIntent.requestKey(): SearchRequestKey? =
    if (!hasSearched || text.isBlank()) {
        null
    } else {
        SearchRequestKey(query = text.trim(), type = selectedType, sort = selectedSort)
    }

private data class SearchSession(
    val results: List<Subject> = emptyList(),
    val rawResults: List<Subject> = emptyList(),
    val serverCursor: Int = 0,
    val totalCount: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val localMatches: List<LocalSubjectMatch> = emptyList(),
    val isOfflineFallback: Boolean = false,
    val offlineNotice: String? = null,
    val error: String? = null,
)

/**
 * 跨端共享搜索 ViewModel（Android Compose & iOS SwiftUI 唯一状态真源）：
 * - 纯 Kotlin KMP 实现，零 Android / `@StringRes` / 中文文案依赖；
 * - 保留服务端游标分页、双轨客户端即时排序、搜索历史、离线别名降级与 `NonCancellable` 收藏写回。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SharedSearchViewModel(
    private val searchRepository: SearchRepository,
    private val collectionRepository: CollectionRepository,
    private val authRepository: AuthRepository,
    private val scheduleRepository: ScheduleRepository,
    externalScope: CoroutineScope? = null,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    private val ownsScope = externalScope == null
    private val scope: CoroutineScope = externalScope ?: CoroutineScope(SupervisorJob() + mainDispatcher)

    private val searchIntent = MutableStateFlow(SearchIntent())
    private val viewMode = MutableStateFlow(SharedSearchViewMode.LIST)
    private val loginPromptVisible = MutableStateFlow(false)

    private val _userMessage = Channel<SharedSearchUserMessage>(Channel.BUFFERED)
    val userMessage: Flow<SharedSearchUserMessage> = _userMessage.receiveAsFlow()

    private val pageTriggers = SharedPagingTriggers()
    private val searchSession = MutableStateFlow(SearchSession())

    private val collectionsStream: Flow<Map<Long, CollectionType>> =
        combine(
            collectionRepository.getCollectionsByTypeStream(CollectionType.WISH),
            collectionRepository.getCollectionsByTypeStream(CollectionType.DOING),
            collectionRepository.getCollectionsByTypeStream(CollectionType.COLLECT),
        ) { wish, doing, collect ->
            val map = HashMap<Long, CollectionType>(wish.size + doing.size + collect.size)
            wish.forEach { map[it.subjectId] = CollectionType.WISH }
            doing.forEach { map[it.subjectId] = CollectionType.DOING }
            collect.forEach { map[it.subjectId] = CollectionType.COLLECT }
            map as Map<Long, CollectionType>
        }.catch { emit(emptyMap()) }

    val uiState: StateFlow<SharedSearchUiState> =
        combine(
            combine(searchSession, searchIntent, viewMode) { session, intent, mode ->
                SharedSearchUiState(
                    query = intent.text,
                    hasSearched = intent.hasSearched,
                    selectedType = intent.selectedType,
                    selectedSort = intent.selectedSort,
                    viewMode = mode,
                    isLoading = session.isLoading,
                    isLoadingMore = session.isLoadingMore,
                    hasMore = session.hasMore,
                    totalCount = session.totalCount,
                    results = session.results,
                    localMatches = session.localMatches,
                    isOfflineFallback = session.isOfflineFallback,
                    offlineNotice = session.offlineNotice,
                    error = session.error,
                )
            },
            collectionsStream,
            searchRepository.getSearchHistory().catch { emit(emptyList()) },
            loginPromptVisible,
        ) { base, collections, history, loginPrompt ->
            base.copy(
                userCollections = collections,
                searchHistory = history,
                showLoginPromptDialog = loginPrompt,
            )
        }.stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = SharedSearchUiState(),
        )

    var listScrollIndex: Int = 0
        private set
    var listScrollOffset: Int = 0
        private set
    var gridScrollIndex: Int = 0
        private set
    var gridScrollOffset: Int = 0
        private set
    var searchGeneration: Int = 0
        private set

    init {
        searchIntent
            .map { it.requestKey() }
            .distinctUntilChanged()
            .onEach { key ->
                if (key == null) searchSession.value = SearchSession()
            }.flatMapLatest { key ->
                if (key == null) {
                    emptyFlow()
                } else {
                    pageTriggers.signals().onEach { signal -> runSearchSession(key, signal) }
                }
            }.launchIn(scope)
    }

    fun onQueryChange(query: String) {
        if (searchIntent.value.text == query) return
        searchIntent.value = searchIntent.value.copy(text = query, hasSearched = false)
    }

    fun onTypeSelect(type: Int) {
        if (searchIntent.value.selectedType == type) return
        searchIntent.value = searchIntent.value.copy(selectedType = type)
    }

    fun onSortChange(sort: SharedSearchSort) {
        if (searchIntent.value.selectedSort == sort) return
        searchSession.update { it.copy(results = sortResults(it.rawResults, sort)) }
        searchIntent.value = searchIntent.value.copy(selectedSort = sort)
    }

    fun onViewModeToggle() {
        viewMode.value =
            if (viewMode.value == SharedSearchViewMode.LIST) {
                SharedSearchViewMode.GRID
            } else {
                SharedSearchViewMode.LIST
            }
    }

    fun toggleCollection(
        subject: Subject,
        targetType: CollectionType,
    ) {
        scope.launch {
            val isLoggedIn = authRepository.isLoggedIn.first()
            if (!isLoggedIn) {
                loginPromptVisible.value = true
                return@launch
            }

            val currentType = uiState.value.userCollections[subject.id]
            if (currentType == targetType) return@launch

            val subjectType = SubjectType.fromValue(subject.type)

            withContext(NonCancellable) {
                val syncResult =
                    collectionRepository.updateCollectionStatus(
                        subjectId = subject.id,
                        type = targetType,
                        subjectType = subject.type,
                    )

                when (syncResult) {
                    is AppResult.Success -> {
                        _userMessage.trySend(SharedSearchUserMessage.Marked(targetType, subjectType))
                    }

                    is AppResult.Error -> {
                        _userMessage.trySend(
                            SharedSearchUserMessage.CheckinFailed(
                                serverMessage = syncResult.message.ifBlank { null },
                            ),
                        )
                    }

                    is AppResult.Loading -> Unit
                }
            }
        }
    }

    fun dismissLoginPrompt() {
        loginPromptVisible.value = false
    }

    fun search(overrideQuery: String? = null) {
        val targetQuery = (overrideQuery ?: searchIntent.value.text).trim()
        if (targetQuery.isBlank()) return
        val next = searchIntent.value.copy(text = targetQuery, hasSearched = true)
        val keyChanged = next.requestKey() != searchIntent.value.requestKey()
        searchIntent.value = next
        if (!keyChanged) pageTriggers.retry()
    }

    fun deleteHistoryItem(query: String) {
        scope.launch {
            searchRepository.removeSearchHistory(query)
        }
    }

    fun clearAllHistory() {
        scope.launch {
            searchRepository.clearSearchHistory()
        }
    }

    fun onListScrollPositionChanged(
        index: Int,
        offset: Int,
    ) {
        listScrollIndex = index
        listScrollOffset = offset
    }

    fun onGridScrollPositionChanged(
        index: Int,
        offset: Int,
    ) {
        gridScrollIndex = index
        gridScrollOffset = offset
    }

    fun clearQuery() {
        resetScrollState()
        searchIntent.value = searchIntent.value.copy(text = "", hasSearched = false)
    }

    fun loadMore() {
        pageTriggers.loadMore()
    }

    fun clear() {
        if (ownsScope) {
            scope.cancel()
        }
    }

    private fun resetScrollState() {
        listScrollIndex = 0
        listScrollOffset = 0
        gridScrollIndex = 0
        gridScrollOffset = 0
        searchGeneration += 1
    }

    private suspend fun runSearchSession(
        key: SearchRequestKey,
        signal: SharedPagingSignal,
    ) {
        val isMore = signal is SharedPagingSignal.More
        val current = searchSession.value

        if (isMore) {
            if (current.isLoading || current.isLoadingMore || !current.hasMore) return
            searchSession.value = current.copy(isLoadingMore = true)
        } else {
            resetScrollState()
            searchRepository.addSearchHistory(key.query)
            searchSession.value =
                current.copy(
                    isLoading = true,
                    isLoadingMore = false,
                    hasMore = false,
                    totalCount = 0,
                    error = null,
                    isOfflineFallback = false,
                    offlineNotice = null,
                    localMatches = emptyList(),
                )
        }

        val offset = if (isMore) current.serverCursor else 0
        val localMatches = scheduleRepository.searchLocalSubjects(key.query)
        when (
            val result =
                searchRepository.searchSubjects(
                    query = key.query,
                    type = key.type,
                    sort = key.sort.serverSort,
                    limit = PAGE_SIZE,
                    offset = offset,
                )
        ) {
            is AppResult.Success -> {
                val newItems = result.data.list
                val existingIds = current.rawResults.map { it.id }.toSet()
                val rawResults =
                    if (isMore) {
                        current.rawResults + newItems.filter { it.id !in existingIds }
                    } else {
                        newItems
                    }
                val serverCursor = offset + newItems.size
                val totalCount =
                    if (isMore && result.data.total <= 0) current.totalCount else result.data.total
                searchSession.value =
                    SearchSession(
                        results = sortResults(rawResults, key.sort),
                        rawResults = rawResults,
                        serverCursor = serverCursor,
                        totalCount = totalCount,
                        hasMore = newItems.isNotEmpty() && rawResults.size < totalCount,
                        isLoading = false,
                        isLoadingMore = false,
                        localMatches =
                            if (isMore) {
                                current.localMatches
                            } else {
                                localMatches.filter { m -> newItems.none { it.id == m.bgmId } }
                            },
                        isOfflineFallback = false,
                        offlineNotice = null,
                        error = null,
                    )
            }

            is AppResult.Error -> {
                if (isMore) {
                    searchSession.value = searchSession.value.copy(isLoadingMore = false)
                } else {
                    val offline = localMatches.take(6)
                    searchSession.value =
                        if (offline.isNotEmpty()) {
                            searchSession.value.copy(
                                isLoading = false,
                                localMatches = offline,
                                isOfflineFallback = true,
                                offlineNotice = result.message.ifBlank { null },
                            )
                        } else {
                            searchSession.value.copy(
                                isLoading = false,
                                error = result.message,
                                localMatches = emptyList(),
                                isOfflineFallback = false,
                                offlineNotice = null,
                            )
                        }
                }
            }

            is AppResult.Loading -> Unit
        }
    }

    private fun sortResults(
        list: List<Subject>,
        sort: SharedSearchSort,
    ): List<Subject> =
        when (sort) {
            SharedSearchSort.MATCH -> list
            SharedSearchSort.HEAT -> list.sortedByDescending { it.collection?.collect ?: 0 }
            SharedSearchSort.SCORE ->
                list.sortedWith(
                    compareByDescending<Subject> { it.rating?.score ?: 0.0 }
                        .thenByDescending { it.rating?.total ?: 0 },
                )
            SharedSearchSort.RANK ->
                list.sortedWith(
                    compareBy<Subject> {
                        val r = it.rating?.rank ?: 0
                        if (r > 0) r else Int.MAX_VALUE
                    }.thenByDescending { it.rating?.score ?: 0.0 },
                )
        }
}
