package com.infinitezerone.minibgm.feature.user

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.infinitezerone.minibgm.core.data.repository.AuthRepository
import com.infinitezerone.minibgm.core.data.repository.CollectionRepository
import com.infinitezerone.minibgm.core.model.CollectionType
import com.infinitezerone.minibgm.core.model.UserCollection
import com.infinitezerone.minibgm.core.model.UserProfile
import com.infinitezerone.minibgm.shared.presentation.collections.SharedCollectionAirFilter
import com.infinitezerone.minibgm.shared.presentation.collections.SharedCollectionSubjectFilter
import com.infinitezerone.minibgm.shared.presentation.collections.SharedUserCollectionsEvent
import com.infinitezerone.minibgm.shared.presentation.collections.SharedUserCollectionsUiState
import com.infinitezerone.minibgm.shared.presentation.collections.SharedUserCollectionsViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** 条目类别筛选（全部、动画、书籍、游戏、音乐） */
enum class CollectionSubjectFilter(
    val typeId: Int,
    @StringRes val labelRes: Int,
) {
    ALL(0, R.string.feature_user_common_all),
    ANIME(2, R.string.feature_user_subject_type_anime),
    BOOK(1, R.string.feature_user_subject_type_book),
    GAME(4, R.string.feature_user_subject_type_game),
    MUSIC(3, R.string.feature_user_subject_type_music),
}

/** 用户收藏列表 UI 状态 */
@Immutable
data class UserCollectionsUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val isLoggedIn: Boolean = false,
    val activeProfile: UserProfile? = null,
    val selectedType: CollectionType = CollectionType.DOING,
    val selectedSubjectFilter: CollectionSubjectFilter = CollectionSubjectFilter.ALL,
    val selectedAirFilter: CollectionAirFilter = CollectionAirFilter.ALL,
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
                CollectionAirFilter.ALL -> list
                CollectionAirFilter.AIRING -> list.filter { !it.isFinished() }
                CollectionAirFilter.FINISHED -> list.filter { it.isFinished() }
                CollectionAirFilter.BINGE -> list.filter { !it.isFinished() && bingeSubjectIds.contains(it.subjectId) }
            }
        }

    val isCurrentTabLoading: Boolean
        get() = loadingTypes.contains(selectedType) || (isLoading && !collectionsByType.containsKey(selectedType))

    val isCurrentTabLoadingMore: Boolean
        get() = loadingMoreTypes.contains(selectedType)

    val currentTabHasMore: Boolean
        get() = hasMoreByType[selectedType] ?: true

    val isCurrentTabLoaded: Boolean
        get() = collectionsByType.containsKey(selectedType)

    val currentTabError: String?
        get() = errorByType[selectedType] ?: error
}

private const val LOGIN_REQUIRED_MESSAGE = "请先登录 Bangumi 账号"

/**
 * Android 端 `UserCollectionsViewModel` 生命周期宿主：
 * 全部分区缓存、换挡取消、分页加载、乐观 +1/撤销/迁分区与回滚已下沉至 `:shared-presentation` 的
 * [SharedUserCollectionsViewModel]，此处仅注入 `viewModelScope` 并向 Compose UI 映射状态快照。
 */
class UserCollectionsViewModel(
    collectionRepository: CollectionRepository,
    authRepository: AuthRepository,
) : ViewModel() {
    private val shared =
        SharedUserCollectionsViewModel(
            collectionRepository = collectionRepository,
            authRepository = authRepository,
            externalScope = viewModelScope,
        )

    /** 一次性语义事件流（UI 层映射为本地化文案）。 */
    val events: Flow<SharedUserCollectionsEvent> get() = shared.events

    val uiState: StateFlow<UserCollectionsUiState> =
        shared.uiState
            .map { it.toAndroidUiState() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = shared.uiState.value.toAndroidUiState(),
            )

    fun setInitialType(type: CollectionType) = shared.setInitialType(type)

    fun selectType(type: CollectionType) = shared.selectType(type)

    fun selectSubjectFilter(filter: CollectionSubjectFilter) =
        shared.selectSubjectFilter(SharedCollectionSubjectFilter.fromTypeId(filter.typeId))

    fun selectAirFilter(filter: CollectionAirFilter) =
        shared.selectAirFilter(
            when (filter) {
                CollectionAirFilter.ALL -> SharedCollectionAirFilter.ALL
                CollectionAirFilter.AIRING -> SharedCollectionAirFilter.AIRING
                CollectionAirFilter.FINISHED -> SharedCollectionAirFilter.FINISHED
                CollectionAirFilter.BINGE -> SharedCollectionAirFilter.BINGE
            },
        )

    fun toggleBingeSubject(subjectId: Long) = shared.toggleBingeSubject(subjectId)

    fun refresh() = shared.refresh()

    fun retry() = shared.retry()

    fun loadMore(type: CollectionType = uiState.value.selectedType) = shared.loadMore(type)

    fun incrementEpisodeProgress(collection: UserCollection) = shared.incrementEpisodeProgress(collection)

    fun undoIncrement(previous: UserCollection) = shared.undoIncrement(previous)

    fun updateCollection(
        collection: UserCollection,
        type: CollectionType,
        rate: Int?,
        comment: String?,
        private: Boolean,
        epStatus: Int?,
        tags: List<String>?,
    ) = shared.updateCollection(collection, type, rate, comment, private, epStatus, tags)

    private fun SharedUserCollectionsUiState.toAndroidUiState(): UserCollectionsUiState =
        UserCollectionsUiState(
            isLoading = isLoading,
            isRefreshing = isRefreshing,
            error = if (isLoginRequired && error == null) LOGIN_REQUIRED_MESSAGE else error,
            isLoggedIn = isLoggedIn,
            activeProfile = activeProfile,
            selectedType = selectedType,
            selectedSubjectFilter =
                CollectionSubjectFilter.entries.firstOrNull { it.typeId == selectedSubjectFilter.typeId }
                    ?: CollectionSubjectFilter.ALL,
            selectedAirFilter =
                when (selectedAirFilter) {
                    SharedCollectionAirFilter.ALL -> CollectionAirFilter.ALL
                    SharedCollectionAirFilter.AIRING -> CollectionAirFilter.AIRING
                    SharedCollectionAirFilter.FINISHED -> CollectionAirFilter.FINISHED
                    SharedCollectionAirFilter.BINGE -> CollectionAirFilter.BINGE
                },
            bingeSubjectIds = bingeSubjectIds,
            collectionsByType = collectionsByType,
            loadingTypes = loadingTypes,
            loadingMoreTypes = loadingMoreTypes,
            hasMoreByType = hasMoreByType,
            errorByType = errorByType,
            updatingSubjectIds = updatingSubjectIds,
        )
}
