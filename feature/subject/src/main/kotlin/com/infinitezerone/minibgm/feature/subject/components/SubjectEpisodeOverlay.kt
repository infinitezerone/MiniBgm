package com.infinitezerone.minibgm.feature.subject.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.infinitezerone.minibgm.core.designsystem.component.OverlayRequest
import com.infinitezerone.minibgm.core.designsystem.component.rememberBgmBottomSheetHandle
import com.infinitezerone.minibgm.core.model.Episode
import com.infinitezerone.minibgm.core.model.EpisodeGroup
import com.infinitezerone.minibgm.core.model.Subject
import com.infinitezerone.minibgm.core.model.SubjectType
import com.infinitezerone.minibgm.feature.subject.SubjectDetailUiState

/** 分集选择 Overlay request：只承接选集，点击分集后打开分集详情。 */
internal data class SubjectEpisodeOverlayRequest(
    val initialEpisode: Episode? = null,
) : OverlayRequest<Unit>

@Composable
internal fun SubjectEpisodeOverlay(
    request: SubjectEpisodeOverlayRequest,
    subject: Subject,
    subjectType: SubjectType,
    uiState: SubjectDetailUiState,
    totalEpisodes: Int,
    activeGroup: EpisodeGroup,
    onSelectGroup: (EpisodeGroup) -> Unit,
    onToggleGridView: () -> Unit,
    onToggleEpisodeSort: () -> Unit,
    onLoadMoreEpisodes: () -> Unit,
    onRetryEpisodes: () -> Unit,
    onToggleEpisodeWatched: (Episode, Boolean) -> Unit,
    onOpenEpisodeDetails: (Episode) -> Unit,
    onBatchMarkEpisode: (Episode) -> Unit,
    onDismissRequest: () -> Unit,
) {
    val sheetHandle = rememberBgmBottomSheetHandle(skipPartiallyExpanded = true)
    val orderedEpisodes =
        remember(uiState.episodes, uiState.episodeSortDescending) {
            if (uiState.episodeSortDescending) {
                uiState.episodes.sortedByDescending { it.sort }
            } else {
                uiState.episodes.sortedBy { it.sort }
            }
        }
    val groupedEpisodes =
        remember(orderedEpisodes) {
            orderedEpisodes.groupBy {
                EpisodeGroup.fromType(it.type)
            }
        }
    val availableGroups =
        remember(groupedEpisodes) {
            EpisodeGroup.entries.filter {
                groupedEpisodes.containsKey(it)
            }
        }

    SubjectEpisodesBottomSheet(
        subject = subject,
        subjectType = subjectType,
        uiState = uiState,
        totalEpisodes = totalEpisodes,
        currentEpisodes = groupedEpisodes[activeGroup].orEmpty(),
        availableGroups = availableGroups,
        groupedEpisodes = groupedEpisodes,
        activeGroup = activeGroup,
        onSelectGroup = onSelectGroup,
        isGridView = uiState.isEpisodeGridView,
        onToggleGridView = onToggleGridView,
        episodeSortDescending = uiState.episodeSortDescending,
        hasMoreEpisodes = uiState.hasMoreEpisodes,
        isLoadingMoreEpisodes = uiState.isLoadingMoreEpisodes,
        onToggleEpisodeSort = onToggleEpisodeSort,
        onLoadMoreEpisodes = onLoadMoreEpisodes,
        onRetryEpisodes = onRetryEpisodes,
        onToggleEpisodeWatched = onToggleEpisodeWatched,
        onSelectEpisode = { episode ->
            onDismissRequest()
            onOpenEpisodeDetails(episode)
        },
        onOpenEpisodeDetails = { episode ->
            onDismissRequest()
            onOpenEpisodeDetails(episode)
        },
        onBatchMarkEpisode = onBatchMarkEpisode,
        onDismissRequest = onDismissRequest,
        sheetHandle = sheetHandle,
    )
}
