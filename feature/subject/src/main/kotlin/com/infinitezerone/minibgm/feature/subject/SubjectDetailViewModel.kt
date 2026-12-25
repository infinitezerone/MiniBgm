package com.infinitezerone.minibgm.feature.subject

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.infinitezerone.minibgm.core.data.repository.AuthRepository
import com.infinitezerone.minibgm.core.data.repository.CollectionRepository
import com.infinitezerone.minibgm.core.data.repository.CommunityRepository
import com.infinitezerone.minibgm.core.data.repository.SearchRepository
import com.infinitezerone.minibgm.core.data.repository.SettingsRepository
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
import com.infinitezerone.minibgm.shared.presentation.subject.SharedSubjectDetailEvent
import com.infinitezerone.minibgm.shared.presentation.subject.SharedSubjectDetailTab
import com.infinitezerone.minibgm.shared.presentation.subject.SharedSubjectDetailUiState
import com.infinitezerone.minibgm.shared.presentation.subject.SharedSubjectDetailViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 条目详情页单次 UI 事件（Snackbar 反馈、撤销动作与状态提示） */
sealed interface SubjectDetailUiEvent {
    data class EpisodeMarked(
        val epNumber: Int,
        val episodeId: Long,
        val previousEpStatus: Int,
        val previousType: Int,
        val episodeType: Int = 0,
    ) : SubjectDetailUiEvent

    data class BatchMarked(
        val targetEpNumber: Int,
        val episodeIds: List<Long>,
        val previousEpStatus: Int,
        val previousType: Int,
    ) : SubjectDetailUiEvent

    /** 一次性提示：资源文案 + 格式化参数，UI 侧解析；服务端原始文案经 [serverMessage] 透传 */
    data class ShowMessage(
        @get:StringRes val resId: Int,
        val formatArgs: List<Any> = emptyList(),
        val serverMessage: String? = null,
    ) : SubjectDetailUiEvent
}

/** 条目详情页二级分栏按用户意图组织：概览负责判断与理解，讨论负责参考他人观点。 */
enum class SubjectDetailTab {
    OVERVIEW,
    COMMUNITY,
}

/** 条目详情页 UI 状态 */
data class SubjectDetailUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isEpisodesLoading: Boolean = true,
    val isLoggedIn: Boolean = false,
    val selectedTab: SubjectDetailTab = SubjectDetailTab.OVERVIEW,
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

/**
 * Android 端 `SubjectDetailViewModel` 组合宿主：
 * - 纯条目详情、分集分页、概览/社区懒加载、收藏与打卡/撤销已下沉至 `:shared-presentation` 的
 *   [SharedSubjectDetailViewModel]；
 * - 此处仅保留 Android 专属的开播提醒偏好写入与事件映射。
 */
class SubjectDetailViewModel(
    subjectRepository: SubjectRepository,
    private val subjectId: Long,
    collectionRepository: CollectionRepository,
    communityRepository: CommunityRepository,
    authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository? = null,
    searchRepository: SearchRepository? = null,
) : ViewModel() {
    private val shared =
        SharedSubjectDetailViewModel(
            subjectRepository = subjectRepository,
            subjectId = subjectId,
            collectionRepository = collectionRepository,
            communityRepository = communityRepository,
            authRepository = authRepository,
            searchRepository = searchRepository,
            externalScope = viewModelScope,
        )

    private val _uiEvents = Channel<SubjectDetailUiEvent>(Channel.BUFFERED)

    val uiEvents: Flow<SubjectDetailUiEvent> = _uiEvents.receiveAsFlow()

    init {
        viewModelScope.launch {
            shared.uiEvents.collect { event ->
                _uiEvents.send(event.toAndroidEvent())
            }
        }
    }

    val uiState: StateFlow<SubjectDetailUiState> =
        shared.uiState
            .map { it.toAndroidUiState() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = shared.uiState.value.toAndroidUiState(),
            )

    fun promptLogin() = shared.promptLogin()

    fun dismissLoginPrompt() = shared.dismissLoginPrompt()

    fun enableAiringReminder() {
        viewModelScope.launch {
            settingsRepository?.setAiringReminderEnabled(true)
        }
    }

    fun nextEpisodeToWatch(): Episode? {
        val state = uiState.value
        return when (val status = computeSubjectWatchStatus(state.episodes, state.collection)) {
            is SubjectWatchStatus.ContinueWatching -> status.nextEpisode
            is SubjectWatchStatus.CaughtUp -> status.lastWatchedEpisode
            is SubjectWatchStatus.Completed -> status.firstEpisode ?: status.lastEpisode
            is SubjectWatchStatus.Upcoming -> null
            SubjectWatchStatus.None -> state.episodes.firstOrNull()
        }
    }

    fun toggleCustomFilterTag(tag: String) = shared.toggleCustomFilterTag(tag)

    fun refresh(isUserPullToRefresh: Boolean = false) = shared.refresh(isUserPullToRefresh)

    fun retryLoadEpisodes() = shared.retryLoadEpisodes()

    fun selectTab(tab: SubjectDetailTab) =
        shared.selectTab(
            when (tab) {
                SubjectDetailTab.OVERVIEW -> SharedSubjectDetailTab.OVERVIEW
                SubjectDetailTab.COMMUNITY -> SharedSubjectDetailTab.COMMUNITY
            },
        )

    fun setEpisodeGridView(isGrid: Boolean) = shared.setEpisodeGridView(isGrid)

    fun setEpisodeSortDescending(descending: Boolean) = shared.setEpisodeSortDescending(descending)

    fun loadMoreEpisodes() = shared.loadMoreEpisodes()

    fun openEpisodeDetail(episode: Episode) = shared.openEpisodeDetail(episode)

    fun dismissEpisodeDetail() = shared.dismissEpisodeDetail()

    fun setCollectionSheetVisible(visible: Boolean) = shared.setCollectionSheetVisible(visible)

    fun openCharacterDetail(characterId: Long) = shared.openCharacterDetail(characterId)

    fun openPersonDetail(personId: Long) = shared.openPersonDetail(personId)

    fun dismissEntityDetail() = shared.dismissEntityDetail()

    fun loadDetailsTabIfNeeded(force: Boolean = false) = shared.loadDetailsTabIfNeeded(force)

    fun loadCommunityTabIfNeeded(force: Boolean = false) = shared.loadCommunityTabIfNeeded(force)

    fun updateCollectionStatus(
        type: CollectionType,
        rate: Int? = null,
        comment: String? = null,
        private: Boolean = false,
        epStatus: Int? = null,
        tags: List<String>? = null,
    ) = shared.updateCollectionStatus(type, rate, comment, private, epStatus, tags)

    fun incrementWatchedEpisode() = shared.incrementWatchedEpisode()

    fun decrementWatchedEpisode() = shared.decrementWatchedEpisode()

    fun toggleWatching() = shared.toggleWatching()

    fun toggleEpisodeWatched(
        episodeId: Long,
        isWatched: Boolean,
        epNumber: Int = 1,
        episodeType: Int = 0,
    ) = shared.toggleEpisodeWatched(episodeId, isWatched, epNumber, episodeType)

    fun markWatchedUpTo(targetEpisode: Episode) = shared.markWatchedUpTo(targetEpisode)

    fun undoMarkWatchedUpTo(
        previousEpStatus: Int,
        previousType: Int,
        undoneEpisodeIds: List<Long>,
    ) = shared.undoMarkWatchedUpTo(previousEpStatus, previousType, undoneEpisodeIds)

    fun loadEpisodeComments(episodeId: Long) = shared.loadEpisodeComments(episodeId)

    fun loadMoreSubjectComments() = shared.loadMoreSubjectComments()

    fun loadCharacterDetail(characterId: Long) = shared.loadCharacterDetail(characterId)

    fun loadPersonDetail(personId: Long) = shared.loadPersonDetail(personId)

    fun clearEntityDetail() = shared.clearEntityDetail()

    private fun SharedSubjectDetailUiState.toAndroidUiState(): SubjectDetailUiState =
        SubjectDetailUiState(
            isLoading = isLoading,
            isRefreshing = isRefreshing,
            isEpisodesLoading = isEpisodesLoading,
            isLoggedIn = isLoggedIn,
            selectedTab =
                when (selectedTab) {
                    SharedSubjectDetailTab.OVERVIEW -> SubjectDetailTab.OVERVIEW
                    SharedSubjectDetailTab.COMMUNITY -> SubjectDetailTab.COMMUNITY
                },
            isEpisodeGridView = isEpisodeGridView,
            episodeSortDescending = episodeSortDescending,
            hasMoreEpisodes = hasMoreEpisodes,
            isLoadingMoreEpisodes = isLoadingMoreEpisodes,
            selectedEpisodeForDetail = selectedEpisodeForDetail,
            activeCharacter = activeCharacter,
            activePerson = activePerson,
            showCollectionSheet = showCollectionSheet,
            showLoginPromptDialog = showLoginPromptDialog,
            error = error,
            episodesError = episodesError,
            subject = subject,
            episodes = episodes,
            collection = collection,
            characters = characters,
            persons = persons,
            relations = relations,
            isDetailsLoading = isDetailsLoading,
            subjectComments = subjectComments,
            subjectCommentTotal = subjectCommentTotal,
            isLoadingMoreComments = isLoadingMoreComments,
            hasMoreComments = hasMoreComments,
            isCommunityLoading = isCommunityLoading,
            selectedCharacterDetail = selectedCharacterDetail,
            selectedCharacterWorks = selectedCharacterWorks,
            selectedPersonDetail = selectedPersonDetail,
            selectedPersonWorks = selectedPersonWorks,
            isLoadingEntityDetail = isLoadingEntityDetail,
            subjectTopics = subjectTopics,
            episodeComments = episodeComments,
            isEpisodeCommentsLoading = isEpisodeCommentsLoading,
            customFilterTags = customFilterTags,
            totalEpisodes = totalEpisodes,
        )

    private fun SharedSubjectDetailEvent.toAndroidEvent(): SubjectDetailUiEvent =
        when (this) {
            is SharedSubjectDetailEvent.EpisodeMarked ->
                SubjectDetailUiEvent.EpisodeMarked(
                    epNumber = epNumber,
                    episodeId = episodeId,
                    previousEpStatus = previousEpStatus,
                    previousType = previousType,
                    episodeType = episodeType,
                )
            is SharedSubjectDetailEvent.BatchMarked ->
                SubjectDetailUiEvent.BatchMarked(
                    targetEpNumber = targetEpNumber,
                    episodeIds = episodeIds,
                    previousEpStatus = previousEpStatus,
                    previousType = previousType,
                )
            is SharedSubjectDetailEvent.TagRemoved ->
                SubjectDetailUiEvent.ShowMessage(R.string.feature_subject_msg_tag_removed, listOf("#$tag"))
            is SharedSubjectDetailEvent.TagAdded ->
                SubjectDetailUiEvent.ShowMessage(R.string.feature_subject_msg_tag_added, listOf("#$tag"))
            is SharedSubjectDetailEvent.UpdateCollectionFailed ->
                SubjectDetailUiEvent.ShowMessage(
                    R.string.feature_subject_msg_update_collection_failed,
                    serverMessage = serverMessage,
                )
            is SharedSubjectDetailEvent.CheckinFailed ->
                SubjectDetailUiEvent.ShowMessage(
                    R.string.feature_subject_msg_checkin_failed,
                    serverMessage = serverMessage,
                )
            is SharedSubjectDetailEvent.BatchCheckinFailed ->
                SubjectDetailUiEvent.ShowMessage(
                    R.string.feature_subject_msg_batch_checkin_failed,
                    serverMessage = serverMessage,
                )
            is SharedSubjectDetailEvent.UndoFailed ->
                SubjectDetailUiEvent.ShowMessage(
                    R.string.feature_subject_msg_undo_failed,
                    serverMessage = serverMessage,
                )
        }
}
