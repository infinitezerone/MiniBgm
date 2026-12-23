package com.infinitezerone.minibgm.shared

import com.infinitezerone.minibgm.shared.presentation.subject.SharedSubjectDetailTab
import com.infinitezerone.minibgm.shared.presentation.subject.SharedSubjectDetailViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** SwiftUI 侧轻量分集模型（无视频/播放源字段）。 */
data class IosEpisodeItem(
    val id: Long,
    val number: Int,
    val title: String,
    val airdate: String,
    val isMain: Boolean,
)

/** SwiftUI 侧轻量角色模型。 */
data class IosCharacterItem(
    val id: Long,
    val name: String,
    val roleName: String,
    val avatarUrl: String,
)

/** SwiftUI 侧轻量短评吐槽模型。 */
data class IosSubjectCommentItem(
    val id: Long,
    val author: String,
    val avatarUrl: String,
    val rate: Int,
    val comment: String,
)

/** SwiftUI 侧条目详情整体状态快照。 */
data class IosSubjectDetailUiState(
    val isLoading: Boolean,
    val errorMessage: String?,
    val detail: IosSubjectDetail?,
    val episodes: List<IosEpisodeItem>,
    val characters: List<IosCharacterItem>,
    val isDetailsLoading: Boolean,
    val comments: List<IosSubjectCommentItem>,
    val isCommunityLoading: Boolean,
    val isLoadingMoreComments: Boolean,
    val hasMoreComments: Boolean,
)

/**
 * Swift Export 薄适配器：100% 委托给 `:shared-presentation` 的 [SharedSubjectDetailViewModel]，
 * 无视频、无种子、无播放源字段；仅将共享状态映射为扁平 Swift DTO。
 */
class IosSubjectDetailViewModel internal constructor(
    private val shared: SharedSubjectDetailViewModel,
) {
    val uiState: Flow<IosSubjectDetailUiState> =
        shared.uiState.map { state ->
            val detail =
                state.subject?.let { subject ->
                    IosSubjectDetail(
                        id = subject.id,
                        title = subject.nameCn.ifBlank { subject.name },
                        originalTitle = subject.name,
                        summary = subject.summary,
                        coverUrl = subject.images?.large?.ifBlank { subject.images?.common.orEmpty() }.orEmpty(),
                        airDate = subject.date.ifBlank { subject.airDate },
                        totalEpisodes = if (subject.totalEpisodes > 0) subject.totalEpisodes else subject.eps,
                        ratingScore = subject.rating?.score ?: 0.0,
                        tags = subject.tags.take(8).map { it.name },
                    )
                }
            IosSubjectDetailUiState(
                isLoading = state.isLoading,
                errorMessage = if (detail == null) state.error else null,
                detail = detail,
                episodes =
                    state.episodes.map { ep ->
                        IosEpisodeItem(
                            id = ep.id,
                            number = ep.episodeInt,
                            title = ep.nameCn.ifBlank { ep.name },
                            airdate = ep.airdate,
                            isMain = ep.isMain,
                        )
                    },
                characters =
                    state.characters.take(12).map { ch ->
                        IosCharacterItem(
                            id = ch.id,
                            name = ch.name,
                            roleName = ch.resolvedRoleName,
                            avatarUrl = ch.images?.grid?.ifBlank { ch.images?.medium.orEmpty() }.orEmpty(),
                        )
                    },
                isDetailsLoading = state.isDetailsLoading,
                comments =
                    state.subjectComments.map { c ->
                        IosSubjectCommentItem(
                            id = c.id,
                            author = c.user?.nickname?.ifBlank { c.user?.username.orEmpty() }.orEmpty(),
                            avatarUrl = c.user?.avatar?.bestAvatar.orEmpty(),
                            rate = c.rate,
                            comment = c.comment,
                        )
                    },
                isCommunityLoading = state.isCommunityLoading,
                isLoadingMoreComments = state.isLoadingMoreComments,
                hasMoreComments = state.hasMoreComments,
            )
        }

    fun loadDetailsIfNeeded() = shared.selectTab(SharedSubjectDetailTab.OVERVIEW)

    fun loadCommunityIfNeeded() = shared.selectTab(SharedSubjectDetailTab.COMMUNITY)

    fun loadMoreComments() = shared.loadMoreSubjectComments()

    fun clear() = shared.clear()
}
