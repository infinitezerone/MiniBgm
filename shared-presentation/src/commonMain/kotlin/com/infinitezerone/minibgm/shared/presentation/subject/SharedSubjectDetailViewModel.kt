package com.infinitezerone.minibgm.shared.presentation.subject

import com.infinitezerone.minibgm.core.common.AppResult
import com.infinitezerone.minibgm.core.common.onError
import com.infinitezerone.minibgm.core.data.repository.AuthRepository
import com.infinitezerone.minibgm.core.data.repository.CollectionRepository
import com.infinitezerone.minibgm.core.data.repository.CommunityRepository
import com.infinitezerone.minibgm.core.data.repository.SearchRepository
import com.infinitezerone.minibgm.core.data.repository.SubjectRepository
import com.infinitezerone.minibgm.core.model.CharacterDetail
import com.infinitezerone.minibgm.core.model.CollectionType
import com.infinitezerone.minibgm.core.model.Episode
import com.infinitezerone.minibgm.core.model.EpisodeComment
import com.infinitezerone.minibgm.core.model.PersonDetail
import com.infinitezerone.minibgm.core.model.RelatedWork
import com.infinitezerone.minibgm.core.model.Subject
import com.infinitezerone.minibgm.core.model.SubjectCharacter
import com.infinitezerone.minibgm.core.model.SubjectComment
import com.infinitezerone.minibgm.core.model.SubjectPerson
import com.infinitezerone.minibgm.core.model.SubjectRelation
import com.infinitezerone.minibgm.core.model.SubjectTopic
import com.infinitezerone.minibgm.core.model.UserCollection
import com.infinitezerone.minibgm.core.model.aggregateBySubject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 跨端条目详情二级 Tab。 */
enum class SharedSubjectDetailTab {
    OVERVIEW,
    COMMUNITY,
}

/** 跨端条目详情单次语义事件（零 `@StringRes` / 零中文文案 / 零播放器路由）。 */
sealed interface SharedSubjectDetailEvent {
    data class EpisodeMarked(
        val epNumber: Int,
        val episodeId: Long,
        val previousEpStatus: Int,
        val previousType: Int,
        val episodeType: Int = 0,
    ) : SharedSubjectDetailEvent

    data class BatchMarked(
        val targetEpNumber: Int,
        val episodeIds: List<Long>,
        val previousEpStatus: Int,
        val previousType: Int,
    ) : SharedSubjectDetailEvent

    data class TagRemoved(
        val tag: String,
    ) : SharedSubjectDetailEvent

    data class TagAdded(
        val tag: String,
    ) : SharedSubjectDetailEvent

    data class UpdateCollectionFailed(
        val serverMessage: String? = null,
    ) : SharedSubjectDetailEvent

    data class CheckinFailed(
        val serverMessage: String? = null,
    ) : SharedSubjectDetailEvent

    data class BatchCheckinFailed(
        val serverMessage: String? = null,
    ) : SharedSubjectDetailEvent

    data class UndoFailed(
        val serverMessage: String? = null,
    ) : SharedSubjectDetailEvent
}

/** 跨端条目详情纯业务状态快照（不含播放源规则、失败归因与种子资源）。 */
data class SharedSubjectDetailUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isEpisodesLoading: Boolean = true,
    val isLoggedIn: Boolean = false,
    val selectedTab: SharedSubjectDetailTab = SharedSubjectDetailTab.OVERVIEW,
    val isEpisodeGridView: Boolean = true,
    val episodeSortDescending: Boolean = false,
    val hasMoreEpisodes: Boolean = false,
    val isLoadingMoreEpisodes: Boolean = false,
    val selectedEpisodeForDetail: Episode? = null,
    val activeCharacter: SubjectCharacter? = null,
    val activePerson: SubjectPerson? = null,
    val showCollectionSheet: Boolean = false,
    val showLoginPromptDialog: Boolean = false,
    val error: String? = null,
    val episodesError: String? = null,
    val subject: Subject? = null,
    val episodes: List<Episode> = emptyList(),
    val collection: UserCollection? = null,
    val characters: List<SubjectCharacter> = emptyList(),
    val persons: List<SubjectPerson> = emptyList(),
    val relations: List<SubjectRelation> = emptyList(),
    val isDetailsLoading: Boolean = false,
    val subjectComments: List<SubjectComment> = emptyList(),
    val subjectCommentTotal: Int = 0,
    val isLoadingMoreComments: Boolean = false,
    val hasMoreComments: Boolean = true,
    val isCommunityLoading: Boolean = false,
    val selectedCharacterDetail: CharacterDetail? = null,
    val selectedCharacterWorks: List<RelatedWork> = emptyList(),
    val selectedPersonDetail: PersonDetail? = null,
    val selectedPersonWorks: List<RelatedWork> = emptyList(),
    val isLoadingEntityDetail: Boolean = false,
    val subjectTopics: List<SubjectTopic> = emptyList(),
    val episodeComments: Map<Long, List<EpisodeComment>> = emptyMap(),
    val isEpisodeCommentsLoading: Boolean = false,
    val customFilterTags: List<String> = emptyList(),
    val totalEpisodes: Int = 0,
)

private data class SubjectCoreData(
    val subject: Subject?,
    val episodes: List<Episode>,
    val collection: UserCollection?,
)

private data class RepoSnapshot(
    val core: SubjectCoreData,
    val hasMoreEpisodes: Boolean,
    val totalEpisodes: Int,
    val isLoggedIn: Boolean,
    val customFilterTags: List<String>,
)

/**
 * 跨端共享条目详情 ViewModel（无视频纯净版，Android & iOS 可共用）：
 * - 涵盖条目/分集分页与排序、概览/社区懒加载、角色与人物详情、收藏状态与单集/批量打卡及撤销；
 * - 播放源规则、失败归因、种子池、播放器路由与 AI 找源留在 Android `:feature:subject` 宿主层。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SharedSubjectDetailViewModel(
    private val subjectRepository: SubjectRepository,
    private val subjectId: Long,
    private val collectionRepository: CollectionRepository,
    private val communityRepository: CommunityRepository,
    private val authRepository: AuthRepository,
    private val searchRepository: SearchRepository? = null,
    externalScope: CoroutineScope? = null,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    private val ownsScope = externalScope == null
    private val scope: CoroutineScope = externalScope ?: CoroutineScope(SupervisorJob() + mainDispatcher)

    private val _uiState = MutableStateFlow(SharedSubjectDetailUiState())
    val uiState: StateFlow<SharedSubjectDetailUiState> = _uiState.asStateFlow()

    private val _uiEvents = Channel<SharedSubjectDetailEvent>(Channel.BUFFERED)
    val uiEvents: Flow<SharedSubjectDetailEvent> = _uiEvents.receiveAsFlow()

    private val isLoggedIn =
        authRepository.isLoggedIn
            .stateIn(scope, SharingStarted.Eagerly, false)

    private val detailsIntents =
        MutableSharedFlow<Boolean>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val communityIntents =
        MutableSharedFlow<Boolean>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private var detailsInFlight = false
    private var communityInFlight = false
    private var detailsLoaded = false
    private var communityLoaded = false
    private var refreshJob: Job? = null

    init {
        scope.launch {
            combine(
                combine(
                    subjectRepository.getSubjectStream(subjectId),
                    subjectRepository.getEpisodesStream(subjectId),
                    collectionRepository.getCollectionStream(subjectId),
                ) { subject, episodes, localCollection ->
                    SubjectCoreData(subject, episodes, localCollection)
                },
                combine(
                    subjectRepository.hasMoreEpisodesStream(subjectId),
                    subjectRepository.getTotalEpisodesStream(subjectId),
                ) { hasMore, totalEpisodes ->
                    hasMore to totalEpisodes
                },
                isLoggedIn,
                searchRepository?.getCustomFilterTags() ?: flowOf(emptyList()),
            ) { core, (hasMore, totalEpisodes), loggedIn, customTags ->
                RepoSnapshot(core, hasMore, totalEpisodes, loggedIn, customTags)
            }.collect { snapshot ->
                _uiState.update { state ->
                    val streamCollection = snapshot.core.collection
                    val mergedCollection =
                        if (streamCollection == null) {
                            null
                        } else {
                            state.collection?.copy(
                                type = streamCollection.type,
                                epStatus = streamCollection.epStatus,
                            ) ?: streamCollection
                        }
                    val effectiveTotalEpisodes =
                        maxOf(
                            snapshot.totalEpisodes,
                            snapshot.core.subject?.eps ?: 0,
                            snapshot.core.subject?.totalEpisodes ?: 0,
                            snapshot.core.episodes.size,
                        )
                    state.copy(
                        subject = snapshot.core.subject ?: state.subject,
                        episodes = snapshot.core.episodes,
                        totalEpisodes = effectiveTotalEpisodes,
                        collection = mergedCollection,
                        isLoggedIn = snapshot.isLoggedIn,
                        hasMoreEpisodes = snapshot.hasMoreEpisodes,
                        customFilterTags = snapshot.customFilterTags,
                        isLoading = if (snapshot.core.subject != null || state.subject != null) false else state.isLoading,
                        isEpisodesLoading = if (snapshot.core.episodes.isNotEmpty()) false else state.isEpisodesLoading,
                        episodesError = if (snapshot.core.episodes.isNotEmpty()) null else state.episodesError,
                    )
                }
            }
        }
        detailsIntents
            .flatMapLatest { detailsSession() }
            .launchIn(scope)
        communityIntents
            .flatMapLatest { communitySession() }
            .launchIn(scope)
        refresh(isUserPullToRefresh = false)
    }

    fun promptLogin() {
        _uiState.update { it.copy(showLoginPromptDialog = true) }
    }

    fun dismissLoginPrompt() {
        _uiState.update { it.copy(showLoginPromptDialog = false) }
    }

    fun toggleCustomFilterTag(tag: String) {
        scope.launch {
            val current = _uiState.value.customFilterTags
            if (tag in current) {
                searchRepository?.removeCustomFilterTag(tag)
                _uiEvents.send(SharedSubjectDetailEvent.TagRemoved(tag))
            } else {
                searchRepository?.addCustomFilterTag(tag)
                _uiEvents.send(SharedSubjectDetailEvent.TagAdded(tag))
            }
        }
    }

    fun refresh(isUserPullToRefresh: Boolean = false) {
        refreshJob?.cancel()
        detailsLoaded = false
        communityLoaded = false
        refreshJob =
            scope.launch {
                _uiState.update { current ->
                    current.copy(
                        isLoading = isUserPullToRefresh || current.subject == null,
                        isRefreshing = isUserPullToRefresh,
                        isEpisodesLoading = current.episodes.isEmpty(),
                        episodesError = null,
                        error = null,
                    )
                }

                try {
                    val subjectResult = subjectRepository.fetchSubjectDetail(subjectId)
                    subjectResult.onError { _, message ->
                        if (_uiState.value.subject == null) {
                            _uiState.update { it.copy(error = message) }
                        }
                    }
                    _uiState.update { current ->
                        current.copy(
                            isLoading = false,
                            subject = (subjectResult as? AppResult.Success)?.data ?: current.subject,
                        )
                    }

                    val hasCachedEpisodes = !subjectRepository.getCachedEpisodes(subjectId).isNullOrEmpty()
                    val episodesResult =
                        if (isUserPullToRefresh || !hasCachedEpisodes) {
                            subjectRepository.loadEpisodes(subjectId, _uiState.value.episodeSortDescending)
                        } else {
                            subjectRepository.fetchEpisodes(subjectId)
                        }
                    episodesResult.onError { _, message ->
                        if (_uiState.value.episodes.isEmpty()) {
                            _uiState.update { it.copy(episodesError = message) }
                        }
                        if (_uiState.value.subject == null && _uiState.value.episodes.isEmpty()) {
                            _uiState.update { it.copy(error = message) }
                        }
                    }
                    _uiState.update { current ->
                        current.copy(
                            isEpisodesLoading = false,
                            episodesError =
                                if (episodesResult is AppResult.Success || current.episodes.isNotEmpty()) {
                                    null
                                } else {
                                    current.episodesError
                                },
                        )
                    }

                    val collectionResult = collectionRepository.fetchCollection(subjectId, force = isUserPullToRefresh)
                    collectionResult.onError { _, message ->
                        if (_uiState.value.subject == null && _uiState.value.collection == null) {
                            _uiState.update { it.copy(error = message) }
                        }
                    }
                    _uiState.update { current ->
                        current.copy(
                            collection =
                                if (collectionResult is AppResult.Success) {
                                    collectionResult.data ?: current.collection
                                } else {
                                    current.collection
                                },
                        )
                    }
                } finally {
                    _uiState.update { current ->
                        current.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isEpisodesLoading = false,
                        )
                    }
                }
            }
    }

    fun retryLoadEpisodes() {
        scope.launch {
            _uiState.update { it.copy(isEpisodesLoading = true, episodesError = null) }
            val result = subjectRepository.loadEpisodes(subjectId, _uiState.value.episodeSortDescending)
            result.onError { _, message ->
                if (_uiState.value.episodes.isEmpty()) {
                    _uiState.update { it.copy(episodesError = message, isEpisodesLoading = false) }
                } else {
                    _uiState.update { it.copy(isEpisodesLoading = false) }
                }
            }
            if (result is AppResult.Success) {
                _uiState.update { it.copy(episodesError = null, isEpisodesLoading = false) }
            }
        }
    }

    fun selectTab(tab: SharedSubjectDetailTab) {
        _uiState.update { it.copy(selectedTab = tab) }
        when (tab) {
            SharedSubjectDetailTab.OVERVIEW -> loadDetailsTabIfNeeded()
            SharedSubjectDetailTab.COMMUNITY -> loadCommunityTabIfNeeded()
        }
    }

    fun setEpisodeGridView(isGrid: Boolean) {
        _uiState.update { it.copy(isEpisodeGridView = isGrid) }
    }

    fun setEpisodeSortDescending(descending: Boolean) {
        if (_uiState.value.episodeSortDescending == descending) return
        _uiState.update { it.copy(episodeSortDescending = descending, isEpisodesLoading = true, episodesError = null) }
        scope.launch {
            val result = subjectRepository.loadEpisodes(subjectId, descending)
            result.onError { _, message ->
                if (_uiState.value.episodes.isEmpty()) {
                    _uiState.update { it.copy(episodesError = message, isEpisodesLoading = false) }
                } else {
                    _uiState.update { it.copy(isEpisodesLoading = false) }
                }
            }
            if (result is AppResult.Success) {
                _uiState.update { it.copy(episodesError = null, isEpisodesLoading = false) }
            }
        }
    }

    fun loadMoreEpisodes() {
        val state = _uiState.value
        if (!state.hasMoreEpisodes || state.isLoadingMoreEpisodes) return
        _uiState.update { it.copy(isLoadingMoreEpisodes = true) }
        scope.launch {
            subjectRepository.loadMoreEpisodes(subjectId, state.episodeSortDescending)
            _uiState.update { it.copy(isLoadingMoreEpisodes = false) }
        }
    }

    fun openEpisodeDetail(episode: Episode) {
        _uiState.update { it.copy(selectedEpisodeForDetail = episode) }
    }

    fun dismissEpisodeDetail() {
        _uiState.update { it.copy(selectedEpisodeForDetail = null) }
    }

    fun setCollectionSheetVisible(visible: Boolean) {
        if (visible && !isLoggedIn.value) {
            promptLogin()
            return
        }
        _uiState.update { it.copy(showCollectionSheet = visible) }
    }

    fun openCharacterDetail(characterId: Long) {
        val character =
            _uiState.value.characters.firstOrNull { it.id == characterId }
                ?: SubjectCharacter(id = characterId, name = "")
        _uiState.update {
            it.copy(
                activeCharacter = character,
                activePerson = null,
                selectedEpisodeForDetail = null,
            )
        }
        loadCharacterDetail(characterId)
    }

    fun openPersonDetail(personId: Long) {
        val person =
            _uiState.value.persons.firstOrNull { it.id == personId }
                ?: SubjectPerson(id = personId, name = "")
        _uiState.update {
            it.copy(
                activePerson = person,
                activeCharacter = null,
                selectedEpisodeForDetail = null,
            )
        }
        loadPersonDetail(personId)
    }

    fun dismissEntityDetail() {
        _uiState.update {
            it.copy(
                activeCharacter = null,
                activePerson = null,
                selectedCharacterDetail = null,
                selectedCharacterWorks = emptyList(),
                selectedPersonDetail = null,
                selectedPersonWorks = emptyList(),
                isLoadingEntityDetail = false,
            )
        }
    }

    fun loadDetailsTabIfNeeded(force: Boolean = false) {
        if (!force && (detailsLoaded || detailsInFlight)) return
        detailsInFlight = true
        _uiState.update { it.copy(isDetailsLoading = true) }
        detailsIntents.tryEmit(force)
    }

    private fun detailsSession(): Flow<Unit> =
        flow {
            try {
                _uiState.update { it.copy(isDetailsLoading = true) }
                val charactersResult = subjectRepository.fetchCharacters(subjectId)
                val personsResult = subjectRepository.fetchPersons(subjectId)
                val relationsResult = subjectRepository.fetchRelations(subjectId)

                val hasAnySuccess =
                    charactersResult is AppResult.Success ||
                        personsResult is AppResult.Success ||
                        relationsResult is AppResult.Success

                _uiState.update { current ->
                    current.copy(
                        isDetailsLoading = false,
                        characters = (charactersResult as? AppResult.Success)?.data ?: current.characters,
                        persons = (personsResult as? AppResult.Success)?.data ?: current.persons,
                        relations = (relationsResult as? AppResult.Success)?.data ?: current.relations,
                    )
                }
                if (hasAnySuccess) detailsLoaded = true
            } finally {
                detailsInFlight = false
            }
            emit(Unit)
        }

    fun loadCommunityTabIfNeeded(force: Boolean = false) {
        if (!force && (communityLoaded || communityInFlight)) return
        communityInFlight = true
        _uiState.update { it.copy(isCommunityLoading = true) }
        communityIntents.tryEmit(force)
    }

    private fun communitySession(): Flow<Unit> =
        flow {
            try {
                _uiState.update { it.copy(isCommunityLoading = true) }
                val subjectCommentsResult = communityRepository.getSubjectComments(subjectId, limit = 15)
                val subjectTopicsResult = communityRepository.getSubjectTopics(subjectId, limit = 5)

                val commentsSuccess = subjectCommentsResult is AppResult.Success
                val topicsSuccess = subjectTopicsResult is AppResult.Success

                val commentsPage = (subjectCommentsResult as? AppResult.Success)?.data
                val topics = (subjectTopicsResult as? AppResult.Success)?.data.orEmpty()

                _uiState.update { current ->
                    current.copy(
                        isCommunityLoading = false,
                        subjectComments = commentsPage?.data ?: current.subjectComments,
                        subjectCommentTotal = commentsPage?.total ?: current.subjectCommentTotal,
                        hasMoreComments = (commentsPage?.data?.size ?: 0) < (commentsPage?.total ?: 0),
                        subjectTopics = if (topics.isNotEmpty()) topics else current.subjectTopics,
                    )
                }
                if (commentsSuccess || topicsSuccess) communityLoaded = true
            } finally {
                communityInFlight = false
            }
            emit(Unit)
        }

    fun updateCollectionStatus(
        type: CollectionType,
        rate: Int? = null,
        comment: String? = null,
        private: Boolean = false,
        epStatus: Int? = null,
        tags: List<String>? = null,
    ) {
        if (!isLoggedIn.value) {
            _uiState.update { it.copy(showCollectionSheet = false) }
            promptLogin()
            return
        }

        val previousCollection = _uiState.value.collection
        val resolvedSubjectType = _uiState.value.subject?.type ?: previousCollection?.subjectType ?: 2
        val targetEpStatus = epStatus ?: previousCollection?.epStatus ?: 0
        val targetTags = tags ?: previousCollection?.tags.orEmpty()
        val optimisticCollection =
            previousCollection?.copy(
                type = type.value,
                rate = rate ?: previousCollection.rate,
                comment = comment ?: previousCollection.comment,
                epStatus = targetEpStatus,
                tags = targetTags,
                subjectType = resolvedSubjectType,
            ) ?: UserCollection(
                userId = 0L,
                subjectId = subjectId,
                subjectType = resolvedSubjectType,
                rate = rate ?: 0,
                type = type.value,
                comment = comment.orEmpty(),
                tags = targetTags,
                epStatus = targetEpStatus,
                volStatus = 0,
                updatedAt = "",
            )
        _uiState.update { it.copy(collection = optimisticCollection, error = null) }

        scope.launch {
            val result =
                collectionRepository.updateCollectionStatus(
                    subjectId = subjectId,
                    type = type,
                    rate = rate,
                    comment = comment,
                    private = private,
                    epStatus = epStatus,
                    tags = tags,
                    subjectType = resolvedSubjectType,
                )
            result.onError { _, message ->
                _uiState.update { it.copy(collection = previousCollection, error = message) }
                _uiEvents.send(
                    SharedSubjectDetailEvent.UpdateCollectionFailed(
                        serverMessage = message.ifBlank { null },
                    ),
                )
            }
        }
    }

    fun incrementWatchedEpisode() {
        if (!isLoggedIn.value) {
            promptLogin()
            return
        }
        val currentEp = _uiState.value.collection?.epStatus ?: 0
        val nextEpNum = currentEp + 1
        val nextEpisode =
            _uiState.value.episodes.firstOrNull {
                it.isMain && it.episodeInt == nextEpNum
            }
        if (nextEpisode != null) {
            toggleEpisodeWatched(
                episodeId = nextEpisode.id,
                isWatched = true,
                epNumber = nextEpNum,
                episodeType = 0,
            )
        } else {
            markWatchedUpTo(
                Episode(
                    id = 0L,
                    sort = nextEpNum.toFloat(),
                    ep = nextEpNum.toFloat(),
                    type = 0,
                    name = "",
                ),
            )
        }
    }

    fun decrementWatchedEpisode() {
        if (!isLoggedIn.value) {
            promptLogin()
            return
        }
        val currentEp = _uiState.value.collection?.epStatus ?: 0
        if (currentEp <= 0) return
        val currentEpisode =
            _uiState.value.episodes.firstOrNull {
                it.isMain && it.episodeInt == currentEp
            }
        if (currentEpisode != null) {
            toggleEpisodeWatched(
                episodeId = currentEpisode.id,
                isWatched = false,
                epNumber = currentEp,
                episodeType = 0,
            )
        } else {
            val targetEp = currentEp - 1
            markWatchedUpTo(
                Episode(
                    id = 0L,
                    sort = targetEp.toFloat(),
                    ep = targetEp.toFloat(),
                    type = 0,
                    name = "",
                ),
            )
        }
    }

    fun toggleWatching() {
        if (!isLoggedIn.value) {
            promptLogin()
            return
        }
        val current = _uiState.value.collection
        val nextType = if (current?.type == CollectionType.DOING.value) CollectionType.DROPPED else CollectionType.DOING
        updateCollectionStatus(nextType)
    }

    fun toggleEpisodeWatched(
        episodeId: Long,
        isWatched: Boolean,
        epNumber: Int = 1,
        episodeType: Int = 0,
    ) {
        if (!isLoggedIn.value) {
            promptLogin()
            return
        }

        val previousCollection = _uiState.value.collection
        val previousEpStatus = previousCollection?.epStatus ?: 0
        val previousType = previousCollection?.type ?: 0
        val currentEp = previousEpStatus
        val isMainEpisode = episodeType == 0
        val newEpStatus =
            if (!isMainEpisode) {
                currentEp
            } else if (isWatched) {
                maxOf(currentEp, epNumber)
            } else {
                if (epNumber >= currentEp) maxOf(0, epNumber - 1) else currentEp
            }
        val targetType =
            if (isWatched &&
                (previousCollection == null || previousCollection.type == 0 || previousCollection.type == CollectionType.WISH.value)
            ) {
                CollectionType.DOING.value
            } else {
                previousCollection?.type ?: CollectionType.DOING.value
            }
        _uiState.update { state ->
            val updatedCollection =
                state.collection?.copy(
                    epStatus = newEpStatus,
                    type = targetType,
                ) ?: UserCollection(
                    userId = 0L,
                    subjectId = subjectId,
                    subjectType = _uiState.value.subject?.type ?: 2,
                    rate = 0,
                    type = targetType,
                    comment = "",
                    epStatus = newEpStatus,
                    volStatus = 0,
                    updatedAt = "",
                )
            state.copy(collection = updatedCollection, error = null)
        }

        if (isWatched) {
            scope.launch {
                _uiEvents.send(
                    SharedSubjectDetailEvent.EpisodeMarked(
                        epNumber = epNumber,
                        episodeId = episodeId,
                        previousEpStatus = previousEpStatus,
                        previousType = previousType,
                        episodeType = episodeType,
                    ),
                )
            }
        }

        scope.launch {
            val result =
                collectionRepository.updateEpisodeStatus(
                    subjectId = subjectId,
                    episodeId = episodeId,
                    isWatched = isWatched,
                    epNumber = if (isMainEpisode) epNumber else 0,
                )
            result.onError { _, message ->
                _uiState.update { it.copy(collection = previousCollection, error = message) }
                _uiEvents.send(
                    SharedSubjectDetailEvent.CheckinFailed(
                        serverMessage = message.ifBlank { null },
                    ),
                )
            }
        }
    }

    fun markWatchedUpTo(targetEpisode: Episode) {
        if (!isLoggedIn.value) {
            promptLogin()
            return
        }
        val targetEpNumber = targetEpisode.episodeInt
        val previousCollection = _uiState.value.collection
        val previousEpStatus = previousCollection?.epStatus ?: 0
        val previousType = previousCollection?.type ?: 0
        val newEpStatus = maxOf(previousEpStatus, targetEpNumber)

        val targetType =
            if (previousCollection == null || previousCollection.type == 0 || previousCollection.type == CollectionType.WISH.value) {
                CollectionType.DOING.value
            } else {
                previousCollection.type
            }

        val optimisticCollection =
            previousCollection?.copy(
                epStatus = newEpStatus,
                type = targetType,
            ) ?: UserCollection(
                userId = 0L,
                subjectId = subjectId,
                subjectType = _uiState.value.subject?.type ?: 2,
                rate = 0,
                type = targetType,
                comment = "",
                epStatus = newEpStatus,
                volStatus = 0,
                updatedAt = "",
            )
        _uiState.update { it.copy(collection = optimisticCollection, error = null) }

        val targetEpisodeIds =
            _uiState.value.episodes
                .filter { ep -> ep.isMain && ep.episodeInt in 1..targetEpNumber }
                .map { it.id }

        val newlyMarkedIds =
            _uiState.value.episodes
                .filter { ep -> ep.isMain && ep.episodeInt in (previousEpStatus + 1)..targetEpNumber }
                .map { it.id }

        scope.launch {
            _uiEvents.send(
                SharedSubjectDetailEvent.BatchMarked(
                    targetEpNumber = targetEpNumber,
                    episodeIds = newlyMarkedIds,
                    previousEpStatus = previousEpStatus,
                    previousType = previousType,
                ),
            )
        }

        scope.launch {
            val result =
                collectionRepository.markEpisodesWatchedUpTo(
                    subjectId = subjectId,
                    epNumber = targetEpNumber,
                    episodeIds = targetEpisodeIds,
                )
            result.onError { _, message ->
                _uiState.update { it.copy(collection = previousCollection, error = message) }
                _uiEvents.send(
                    SharedSubjectDetailEvent.BatchCheckinFailed(
                        serverMessage = message.ifBlank { null },
                    ),
                )
            }
        }
    }

    fun undoMarkWatchedUpTo(
        previousEpStatus: Int,
        previousType: Int,
        undoneEpisodeIds: List<Long>,
    ) {
        if (!isLoggedIn.value) {
            promptLogin()
            return
        }
        val currentCollection = _uiState.value.collection
        val revertedCollection =
            if (previousType <= 0 && previousEpStatus <= 0) {
                null
            } else {
                currentCollection?.copy(
                    epStatus = previousEpStatus,
                    type = if (previousType > 0) previousType else currentCollection.type,
                )
            }
        _uiState.update { it.copy(collection = revertedCollection) }

        val previousState = currentCollection
        scope.launch {
            val targetType = if (previousType > 0) CollectionType.fromValue(previousType) else null
            val result =
                collectionRepository.revertEpisodesWatched(
                    subjectId = subjectId,
                    targetEpStatus = previousEpStatus,
                    targetType = targetType,
                    undoneEpisodeIds = undoneEpisodeIds,
                )
            result.onError { _, message ->
                _uiState.update { it.copy(collection = previousState) }
                _uiEvents.send(
                    SharedSubjectDetailEvent.UndoFailed(
                        serverMessage = message.ifBlank { null },
                    ),
                )
            }
        }
    }

    fun loadEpisodeComments(episodeId: Long) {
        if (_uiState.value.episodeComments.containsKey(episodeId)) return
        scope.launch {
            _uiState.update { it.copy(isEpisodeCommentsLoading = true) }
            val result = communityRepository.getEpisodeComments(episodeId)
            _uiState.update { state ->
                when (result) {
                    is AppResult.Success -> {
                        state.copy(
                            isEpisodeCommentsLoading = false,
                            episodeComments = state.episodeComments + (episodeId to result.data),
                        )
                    }
                    is AppResult.Error -> state.copy(isEpisodeCommentsLoading = false)
                    is AppResult.Loading -> state
                }
            }
        }
    }

    fun loadMoreSubjectComments() {
        val currentState = _uiState.value
        if (currentState.isLoadingMoreComments || !currentState.hasMoreComments) return

        scope.launch {
            _uiState.update { it.copy(isLoadingMoreComments = true) }
            val offset = currentState.subjectComments.size
            val result = communityRepository.getSubjectComments(subjectId = subjectId, limit = 20, offset = offset)
            _uiState.update { state ->
                when (result) {
                    is AppResult.Success -> {
                        val newPage = result.data
                        val existingIds = state.subjectComments.map { c -> c.id }.toSet()
                        val uniqueNew = newPage.data.filter { c -> c.id !in existingIds }
                        val updatedList = state.subjectComments + uniqueNew
                        val total = if (newPage.total > 0) newPage.total else state.subjectCommentTotal
                        state.copy(
                            isLoadingMoreComments = false,
                            subjectComments = updatedList,
                            subjectCommentTotal = total,
                            hasMoreComments = updatedList.size < total && newPage.data.isNotEmpty(),
                        )
                    }
                    is AppResult.Error -> state.copy(isLoadingMoreComments = false)
                    is AppResult.Loading -> state
                }
            }
        }
    }

    fun loadCharacterDetail(characterId: Long) {
        scope.launch {
            _uiState.update {
                it.copy(
                    isLoadingEntityDetail = true,
                    selectedCharacterDetail = null,
                    selectedCharacterWorks = emptyList(),
                    selectedPersonDetail = null,
                    selectedPersonWorks = emptyList(),
                )
            }
            val detailResult = subjectRepository.fetchCharacterDetail(characterId)
            val worksResult = subjectRepository.fetchCharacterSubjects(characterId)

            _uiState.update { state ->
                state.copy(
                    isLoadingEntityDetail = false,
                    selectedCharacterDetail = (detailResult as? AppResult.Success)?.data,
                    selectedCharacterWorks = (worksResult as? AppResult.Success)?.data?.aggregateBySubject().orEmpty(),
                )
            }
        }
    }

    fun loadPersonDetail(personId: Long) {
        scope.launch {
            _uiState.update {
                it.copy(
                    isLoadingEntityDetail = true,
                    selectedCharacterDetail = null,
                    selectedCharacterWorks = emptyList(),
                    selectedPersonDetail = null,
                    selectedPersonWorks = emptyList(),
                )
            }
            val detailResult = subjectRepository.fetchPersonDetail(personId)
            val worksResult = subjectRepository.fetchPersonSubjects(personId)

            _uiState.update { state ->
                state.copy(
                    isLoadingEntityDetail = false,
                    selectedPersonDetail = (detailResult as? AppResult.Success)?.data,
                    selectedPersonWorks = (worksResult as? AppResult.Success)?.data?.aggregateBySubject().orEmpty(),
                )
            }
        }
    }

    fun clearEntityDetail() = dismissEntityDetail()

    fun clear() {
        if (ownsScope) {
            scope.cancel()
        }
    }
}
