package com.infinitezerone.minibgm.shared.presentation.collections

import com.infinitezerone.minibgm.core.common.AppResult
import com.infinitezerone.minibgm.core.common.onError
import com.infinitezerone.minibgm.core.common.onSuccess
import com.infinitezerone.minibgm.core.data.repository.AuthRepository
import com.infinitezerone.minibgm.core.data.repository.CollectionRepository
import com.infinitezerone.minibgm.core.data.repository.CollectionStatusCalculator
import com.infinitezerone.minibgm.core.model.CollectionType
import com.infinitezerone.minibgm.core.model.UserCollection
import com.infinitezerone.minibgm.core.model.UserProfile
import com.infinitezerone.minibgm.shared.presentation.search.SharedPagingSignal
import com.infinitezerone.minibgm.shared.presentation.search.SharedPagingTriggers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 跨端收藏条目类别筛选（不含本地化文案）。 */
enum class SharedCollectionSubjectFilter(
    val typeId: Int,
) {
    ALL(0),
    ANIME(2),
    BOOK(1),
    GAME(4),
    MUSIC(3),
    ;

    companion object {
        fun fromTypeId(typeId: Int): SharedCollectionSubjectFilter =
            entries.firstOrNull { it.typeId == typeId } ?: ALL
    }
}

/** 跨端收藏连载与囤番筛选维度（不含本地化文案）。 */
enum class SharedCollectionAirFilter {
    ALL,
    AIRING,
    FINISHED,
    BINGE,
}

/** 跨端共享的收藏列表单发语义事件（零 `@StringRes` / 零中文文案）。 */
sealed interface SharedUserCollectionsEvent {
    data class ProgressIncremented(
        val previous: UserCollection,
        val newEp: Int,
    ) : SharedUserCollectionsEvent

    data object CollectionUpdated : SharedUserCollectionsEvent

    data class CheckinFailed(
        val serverMessage: String? = null,
    ) : SharedUserCollectionsEvent

    data class UndoFailed(
        val serverMessage: String? = null,
    ) : SharedUserCollectionsEvent

    data class UpdateFailed(
        val serverMessage: String? = null,
    ) : SharedUserCollectionsEvent
}

/** 跨端共享的用户收藏列表 UI 状态快照。 */
data class SharedUserCollectionsUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoginRequired: Boolean = false,
    val error: String? = null,
    val isLoggedIn: Boolean = false,
    val activeProfile: UserProfile? = null,
    val selectedType: CollectionType = CollectionType.DOING,
    val selectedSubjectFilter: SharedCollectionSubjectFilter = SharedCollectionSubjectFilter.ALL,
    val selectedAirFilter: SharedCollectionAirFilter = SharedCollectionAirFilter.ALL,
    val bingeSubjectIds: Set<Long> = emptySet(),
    val collectionsByType: Map<CollectionType, List<UserCollection>> = emptyMap(),
    val loadingTypes: Set<CollectionType> = emptySet(),
    val loadingMoreTypes: Set<CollectionType> = emptySet(),
    val hasMoreByType: Map<CollectionType, Boolean> = emptyMap(),
    val errorByType: Map<CollectionType, String?> = emptyMap(),
    val updatingSubjectIds: Set<Long> = emptySet(),
) {
    val collections: List<UserCollection>
        get() = collectionsByType[selectedType].orEmpty()

    val visibleCollections: List<UserCollection>
        get() {
            val list = collectionsByType[selectedType].orEmpty()
            return when (selectedAirFilter) {
                SharedCollectionAirFilter.ALL -> list
                SharedCollectionAirFilter.AIRING -> list.filter { !CollectionStatusCalculator.isFinished(it) }
                SharedCollectionAirFilter.FINISHED -> list.filter { CollectionStatusCalculator.isFinished(it) }
                SharedCollectionAirFilter.BINGE ->
                    list.filter { !CollectionStatusCalculator.isFinished(it) && bingeSubjectIds.contains(it.subjectId) }
            }
        }
}

private const val COLLECTIONS_PAGE_SIZE = 50

private data class RequestKey(
    val profileId: Long?,
    val subjectTypeId: Int,
    val type: CollectionType,
)

private data class PartitionKey(
    val profileId: Long?,
    val subjectTypeId: Int,
    val type: CollectionType,
)

private fun RequestKey.toPartitionKey(): PartitionKey = PartitionKey(profileId, subjectTypeId, type)

private data class PartitionData(
    val collections: List<UserCollection> = emptyList(),
    val hasMore: Boolean = true,
    val error: String? = null,
)

private data class PagingProgress(
    val loadingTypes: Set<CollectionType> = emptySet(),
    val loadingMoreTypes: Set<CollectionType> = emptySet(),
    val isRefreshing: Boolean = false,
    val isLoginRequired: Boolean = false,
    val error: String? = null,
    val updatingSubjectIds: Set<Long> = emptySet(),
)

private data class CollectionsDataSlice(
    val partitions: Map<PartitionKey, PartitionData>,
    val progress: PagingProgress,
    val selectedType: CollectionType,
    val selectedSubjectFilter: SharedCollectionSubjectFilter,
    val selectedAirFilter: SharedCollectionAirFilter,
)

private data class CollectionsIdentitySlice(
    val isLoggedIn: Boolean,
    val activeProfile: UserProfile?,
    val bingeSubjectIds: Set<Long>,
)

/**
 * 跨端共享的用户收藏列表 ViewModel（Android Compose & iOS SwiftUI 可共用）：
 * - 纯 Kotlin KMP 实现，零 Android / `@StringRes` / 中文文案依赖；
 * - 复用 [SharedPagingTriggers]；保留分区缓存、换挡取消、乐观 +1/撤销/迁分区与失败整图回滚。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SharedUserCollectionsViewModel(
    private val collectionRepository: CollectionRepository,
    private val authRepository: AuthRepository,
    externalScope: CoroutineScope? = null,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    private val ownsScope = externalScope == null
    private val scope: CoroutineScope = externalScope ?: CoroutineScope(SupervisorJob() + mainDispatcher)

    private val selectedType = MutableStateFlow(CollectionType.DOING)
    private val selectedSubjectFilter = MutableStateFlow(SharedCollectionSubjectFilter.ALL)
    private val selectedAirFilter = MutableStateFlow(SharedCollectionAirFilter.ALL)
    private val isInitialized = MutableStateFlow(false)
    private val partitions = MutableStateFlow<Map<PartitionKey, PartitionData>>(emptyMap())
    private val progress = MutableStateFlow(PagingProgress())
    private val pagingTriggers = SharedPagingTriggers()

    private var currentRequestKey: RequestKey? = null

    private val _events = Channel<SharedUserCollectionsEvent>(Channel.BUFFERED)
    val events: Flow<SharedUserCollectionsEvent> = _events.receiveAsFlow()

    val uiState: StateFlow<SharedUserCollectionsUiState> =
        combine(
            combine(
                partitions,
                progress,
                selectedType,
                selectedSubjectFilter,
                selectedAirFilter,
            ) { parts, prog, type, subjectFilter, airFilter ->
                CollectionsDataSlice(parts, prog, type, subjectFilter, airFilter)
            },
            combine(
                authRepository.isLoggedIn,
                authRepository.activeProfile,
                collectionRepository.getBingeSubjectIdsStream(),
            ) { loggedIn, profile, binge ->
                CollectionsIdentitySlice(loggedIn, profile, binge)
            },
        ) { data, identity ->
            val currentProfileId = identity.activeProfile?.id
            val currentSubjectTypeId = data.selectedSubjectFilter.typeId
            val currentPartitions =
                data.partitions.filterKeys { it.profileId == currentProfileId && it.subjectTypeId == currentSubjectTypeId }
            SharedUserCollectionsUiState(
                isLoading = data.progress.loadingTypes.isNotEmpty(),
                isRefreshing = data.progress.isRefreshing,
                isLoginRequired = data.progress.isLoginRequired,
                error = data.progress.error,
                isLoggedIn = identity.isLoggedIn,
                activeProfile = identity.activeProfile,
                selectedType = data.selectedType,
                selectedSubjectFilter = data.selectedSubjectFilter,
                selectedAirFilter = data.selectedAirFilter,
                bingeSubjectIds = identity.bingeSubjectIds,
                collectionsByType = currentPartitions.mapKeys { it.key.type }.mapValues { it.value.collections },
                loadingTypes = data.progress.loadingTypes,
                loadingMoreTypes = data.progress.loadingMoreTypes,
                hasMoreByType = currentPartitions.mapKeys { it.key.type }.mapValues { it.value.hasMore },
                errorByType = currentPartitions.mapKeys { it.key.type }.mapValues { it.value.error },
                updatingSubjectIds = data.progress.updatingSubjectIds,
            )
        }.stateIn(scope, SharingStarted.Eagerly, SharedUserCollectionsUiState())

    init {
        combine(
            selectedType,
            selectedSubjectFilter,
            authRepository.activeProfile,
            isInitialized,
        ) { type, subjectFilter, profile, initialized ->
            if (!initialized) null else RequestKey(profile?.id, subjectFilter.typeId, type) to profile
        }.distinctUntilChangedBy { it?.first }
            .onEach { latest ->
                progress.value = PagingProgress(updatingSubjectIds = progress.value.updatingSubjectIds)
                currentRequestKey = latest?.first
                if (latest != null) prunePartitions(latest.first)
            }.flatMapLatest { latest ->
                if (latest == null) {
                    emptyFlow()
                } else {
                    val (key, profile) = latest
                    pagingTriggers.signals().onEach { signal -> runPagingSession(key, profile, signal) }
                }
            }.launchIn(scope)
    }

    fun setInitialType(type: CollectionType) {
        if (isInitialized.value) return
        selectedType.value = type
        isInitialized.value = true
    }

    fun selectType(type: CollectionType) {
        if (selectedType.value != type) selectedType.value = type
    }

    fun selectSubjectFilter(filter: SharedCollectionSubjectFilter) {
        if (selectedSubjectFilter.value != filter) selectedSubjectFilter.value = filter
    }

    fun selectAirFilter(filter: SharedCollectionAirFilter) {
        selectedAirFilter.value = filter
    }

    fun toggleBingeSubject(subjectId: Long) {
        scope.launch {
            collectionRepository.toggleBingeSubject(subjectId)
        }
    }

    fun refresh() {
        pagingTriggers.refresh()
    }

    fun retry() {
        pagingTriggers.retry()
    }

    fun loadMore(type: CollectionType = selectedType.value) {
        val key = currentRequestKey
        if (key == null || key.type != type) return
        pagingTriggers.loadMore()
    }

    fun clear() {
        if (ownsScope) {
            scope.cancel()
        }
    }

    private suspend fun runPagingSession(
        key: RequestKey,
        profile: UserProfile?,
        signal: SharedPagingSignal,
    ) {
        when (signal) {
            SharedPagingSignal.Initial -> loadPartitionHead(key, profile, force = false)
            SharedPagingSignal.Retry -> loadPartitionHead(key, profile, force = true)
            SharedPagingSignal.Refresh -> refreshPartitionHead(key, profile)
            SharedPagingSignal.More -> loadNextPage(key, profile)
        }
    }

    private suspend fun loadPartitionHead(
        key: RequestKey,
        profile: UserProfile?,
        force: Boolean,
    ) {
        if (profile == null) {
            progress.update { it.copy(isLoginRequired = true, error = null) }
            return
        }
        if (!force) {
            val cached = partitions.value[key.toPartitionKey()]
            if (cached != null && cached.error == null) return
        }
        progress.update { it.copy(loadingTypes = it.loadingTypes + key.type, isLoginRequired = false, error = null) }
        clearPartitionError(key)
        val result =
            collectionRepository.fetchUserCollections(
                username = usernameOf(profile),
                subjectType = key.subjectTypeId,
                type = key.type,
                limit = COLLECTIONS_PAGE_SIZE,
            )
        settlePartitionHead(key, result)
    }

    private suspend fun refreshPartitionHead(
        key: RequestKey,
        profile: UserProfile?,
    ) {
        if (profile == null) {
            progress.update { it.copy(isRefreshing = false, isLoginRequired = true, error = null) }
            return
        }
        val current = progress.value
        if (current.isRefreshing || current.loadingTypes.isNotEmpty()) return
        progress.update { it.copy(isRefreshing = true, isLoginRequired = false, error = null) }
        clearPartitionError(key)
        val result =
            collectionRepository.fetchUserCollections(
                username = usernameOf(profile),
                subjectType = key.subjectTypeId,
                type = key.type,
                limit = COLLECTIONS_PAGE_SIZE,
            )
        settlePartitionHead(key, result)
    }

    private fun settlePartitionHead(
        key: RequestKey,
        result: AppResult<List<UserCollection>>,
    ) {
        result
            .onSuccess { data ->
                partitions.update { state ->
                    state + (
                        key.toPartitionKey() to
                            PartitionData(
                                collections = data,
                                hasMore = data.size >= COLLECTIONS_PAGE_SIZE,
                            )
                    )
                }
                progress.update {
                    it.copy(loadingTypes = it.loadingTypes - key.type, isRefreshing = false, isLoginRequired = false, error = null)
                }
            }.onError { _, message ->
                partitions.update { state ->
                    val existing = state[key.toPartitionKey()] ?: PartitionData()
                    state + (key.toPartitionKey() to existing.copy(error = message))
                }
                progress.update {
                    it.copy(loadingTypes = it.loadingTypes - key.type, isRefreshing = false, error = message)
                }
            }
    }

    private suspend fun loadNextPage(
        key: RequestKey,
        profile: UserProfile?,
    ) {
        val partitionKey = key.toPartitionKey()
        val current = partitions.value[partitionKey]
        if (current == null || current.collections.isEmpty()) return
        if (!current.hasMore) return
        if (profile == null) return
        val prog = progress.value
        if (prog.loadingTypes.contains(key.type) || prog.loadingMoreTypes.contains(key.type)) return

        progress.update { it.copy(loadingMoreTypes = it.loadingMoreTypes + key.type) }
        val offset = current.collections.size
        collectionRepository
            .fetchUserCollections(
                username = usernameOf(profile),
                subjectType = key.subjectTypeId,
                type = key.type,
                limit = COLLECTIONS_PAGE_SIZE,
                offset = offset,
            ).onSuccess { data ->
                partitions.update { state ->
                    val existing = state[partitionKey] ?: return@update state
                    val knownIds = existing.collections.map { it.subjectId }.toSet()
                    val combined = existing.collections + data.filterNot { it.subjectId in knownIds }
                    state + (partitionKey to existing.copy(collections = combined, hasMore = data.size >= COLLECTIONS_PAGE_SIZE))
                }
                progress.update { it.copy(loadingMoreTypes = it.loadingMoreTypes - key.type) }
            }.onError { _, _ ->
                progress.update { it.copy(loadingMoreTypes = it.loadingMoreTypes - key.type) }
            }
    }

    private fun prunePartitions(key: RequestKey) {
        partitions.update { map ->
            map.filterKeys { it.profileId == key.profileId && it.subjectTypeId == key.subjectTypeId }
        }
    }

    private fun clearPartitionError(key: RequestKey) {
        partitions.update { state ->
            val existing = state[key.toPartitionKey()] ?: return@update state
            state + (key.toPartitionKey() to existing.copy(error = null))
        }
    }

    private fun usernameOf(profile: UserProfile): String = profile.username.ifBlank { profile.id.toString() }

    private inline fun mutatePartitionIfExists(
        type: CollectionType,
        transform: (List<UserCollection>) -> List<UserCollection>,
    ) {
        val key = currentRequestKey ?: return
        val partitionKey = key.toPartitionKey().copy(type = type)
        partitions.update { state ->
            val existing = state[partitionKey] ?: return@update state
            state + (partitionKey to existing.copy(collections = transform(existing.collections)))
        }
    }

    private fun applyOptimisticEpStatus(
        type: CollectionType,
        subjectId: Long,
        epStatus: Int,
    ) = mutatePartitionIfExists(type) { list ->
        list.map { item -> if (item.subjectId == subjectId) item.copy(epStatus = epStatus) else item }
    }

    fun incrementEpisodeProgress(collection: UserCollection) {
        val nextEp = collection.epStatus + 1
        val total =
            collection.subject?.totalEpisodes?.takeIf { it > 0 }
                ?: collection.subject?.eps?.takeIf { it > 0 }
        if (total != null && nextEp > total) return

        val subjectId = collection.subjectId
        if (progress.value.updatingSubjectIds.contains(subjectId)) return
        val type = CollectionType.fromValue(collection.type)

        scope.launch {
            progress.update { it.copy(updatingSubjectIds = it.updatingSubjectIds + subjectId) }
            applyOptimisticEpStatus(type, subjectId, nextEp)

            val result =
                if (collection.subjectType == 1) {
                    collectionRepository.updateCollectionStatus(
                        subjectId = subjectId,
                        type = type,
                        rate = collection.rate.takeIf { it > 0 },
                        comment = collection.comment.ifBlank { null },
                        epStatus = nextEp,
                    )
                } else {
                    collectionRepository.updateEpisodeStatus(
                        subjectId = subjectId,
                        episodeId = null,
                        isWatched = true,
                        epNumber = nextEp,
                    )
                }

            result
                .onSuccess {
                    _events.trySend(SharedUserCollectionsEvent.ProgressIncremented(previous = collection, newEp = nextEp))
                }.onError { _, message ->
                    applyOptimisticEpStatus(type, subjectId, collection.epStatus)
                    progress.update { it.copy(error = message) }
                    _events.trySend(
                        SharedUserCollectionsEvent.CheckinFailed(
                            serverMessage = message.ifBlank { null },
                        ),
                    )
                }

            progress.update { state ->
                state.copy(updatingSubjectIds = state.updatingSubjectIds - subjectId)
            }
        }
    }

    fun undoIncrement(previous: UserCollection) {
        scope.launch {
            val type = CollectionType.fromValue(previous.type)
            applyOptimisticEpStatus(type, previous.subjectId, previous.epStatus)

            val result =
                if (previous.subjectType == 1) {
                    collectionRepository.updateCollectionStatus(
                        subjectId = previous.subjectId,
                        type = type,
                        rate = previous.rate.takeIf { it > 0 },
                        comment = previous.comment.ifBlank { null },
                        epStatus = previous.epStatus,
                    )
                } else {
                    collectionRepository.updateEpisodeStatus(
                        subjectId = previous.subjectId,
                        episodeId = null,
                        isWatched = false,
                        epNumber = previous.epStatus + 1,
                    )
                }
            result.onError { _, message ->
                _events.trySend(
                    SharedUserCollectionsEvent.UndoFailed(
                        serverMessage = message.ifBlank { null },
                    ),
                )
            }
        }
    }

    fun updateCollection(
        collection: UserCollection,
        type: CollectionType,
        rate: Int?,
        comment: String?,
        private: Boolean,
        epStatus: Int?,
        tags: List<String>?,
    ) {
        val updated =
            collection.copy(
                type = type.value,
                rate = rate ?: 0,
                comment = comment.orEmpty(),
                epStatus = epStatus ?: collection.epStatus,
                tags = tags.orEmpty(),
            )
        val key = currentRequestKey
        if (key == null) {
            submitCollectionUpdate(collection, type, rate, comment, private, epStatus, tags) { message ->
                _events.trySend(
                    SharedUserCollectionsEvent.UpdateFailed(
                        serverMessage = message.ifBlank { null },
                    ),
                )
            }
            return
        }

        val oldType = CollectionType.fromValue(collection.type)
        val oldPartitionKey = key.toPartitionKey().copy(type = oldType)
        val newPartitionKey = key.toPartitionKey().copy(type = type)
        val previousOld = partitions.value[oldPartitionKey]
        val previousNew = partitions.value[newPartitionKey]

        partitions.update { state ->
            val oldList = state[oldPartitionKey]?.collections.orEmpty().filterNot { it.subjectId == collection.subjectId }
            val newList = state[newPartitionKey]?.collections.orEmpty().filterNot { it.subjectId == collection.subjectId } + updated
            state +
                (oldPartitionKey to (state[oldPartitionKey]?.copy(collections = oldList) ?: PartitionData(collections = oldList))) +
                (newPartitionKey to (state[newPartitionKey]?.copy(collections = newList) ?: PartitionData(collections = newList)))
        }
        progress.update { it.copy(error = null) }

        submitCollectionUpdate(collection, type, rate, comment, private, epStatus, tags) { message ->
            partitions.update { state ->
                var restored = state
                restored =
                    if (previousOld != null) restored + (oldPartitionKey to previousOld) else restored - oldPartitionKey
                restored =
                    if (previousNew != null) restored + (newPartitionKey to previousNew) else restored - newPartitionKey
                restored
            }
            progress.update { it.copy(error = message) }
            _events.trySend(
                SharedUserCollectionsEvent.UpdateFailed(
                    serverMessage = message.ifBlank { null },
                ),
            )
        }
    }

    private fun submitCollectionUpdate(
        collection: UserCollection,
        type: CollectionType,
        rate: Int?,
        comment: String?,
        private: Boolean,
        epStatus: Int?,
        tags: List<String>?,
        onError: (String) -> Unit,
    ) {
        scope.launch {
            collectionRepository
                .updateCollectionStatus(
                    subjectId = collection.subjectId,
                    type = type,
                    rate = rate,
                    comment = comment,
                    private = private,
                    epStatus = epStatus,
                    subjectType = collection.subjectType,
                    tags = tags,
                ).onSuccess {
                    _events.trySend(SharedUserCollectionsEvent.CollectionUpdated)
                }.onError { _, message ->
                    onError(message)
                }
        }
    }
}
