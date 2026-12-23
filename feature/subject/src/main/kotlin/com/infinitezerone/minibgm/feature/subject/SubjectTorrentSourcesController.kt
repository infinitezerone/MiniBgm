package com.infinitezerone.minibgm.feature.subject

import com.infinitezerone.minibgm.core.data.repository.TorrentFeedRepository
import com.infinitezerone.minibgm.core.model.Episode
import com.infinitezerone.minibgm.core.model.PlaybackRuleKind
import com.infinitezerone.minibgm.core.model.PlaybackSourceRule
import com.infinitezerone.minibgm.core.model.Subject
import com.infinitezerone.minibgm.core.model.TorrentMediaResource
import com.infinitezerone.minibgm.core.model.mergeAndDeduplicate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Android 专属种子资源状态快照（隔离于跨端 `:shared-presentation` 之外）。 */
data class SubjectTorrentSourcesState(
    val torrentResources: List<TorrentMediaResource> = emptyList(),
    val isTorrentLoading: Boolean = false,
    val isTorrentEpisodeFilterIgnored: Boolean = false,
)

/**
 * Android 专属 P2P 种子与磁力链接检索控制器：
 * 从 [SubjectDetailViewModel] 剥离视频/种子关注点，确保纯条目详情核心可无视频包袱下沉至 KMP。
 */
internal class SubjectTorrentSourcesController(
    private val subjectId: Long,
    private val torrentFeedRepository: TorrentFeedRepository?,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(SubjectTorrentSourcesState())
    val state: StateFlow<SubjectTorrentSourcesState> = _state.asStateFlow()

    private var torrentJob: Job? = null
    private var lastLoadedTorrentSubjectId: Long? = null
    private var lastLoadedTorrentEpisodeId: Long? = null
    private val subjectTorrentPool = mutableListOf<TorrentMediaResource>()

    fun load(
        subject: Subject?,
        playbackRules: List<PlaybackSourceRule>,
        episode: Episode? = null,
        forceRefresh: Boolean = false,
        ignoreEpisodeFilter: Boolean = false,
    ) {
        subject ?: return
        val currentState = _state.value
        val activeTorrentRules = playbackRules.filter { it.isEnabled && it.kind == PlaybackRuleKind.TORRENT }
        if (activeTorrentRules.isEmpty()) {
            torrentJob?.cancel()
            subjectTorrentPool.clear()
            _state.update {
                it.copy(
                    torrentResources = emptyList(),
                    isTorrentLoading = false,
                    isTorrentEpisodeFilterIgnored = ignoreEpisodeFilter,
                )
            }
            return
        }

        if (lastLoadedTorrentSubjectId != subjectId) {
            subjectTorrentPool.clear()
            lastLoadedTorrentSubjectId = subjectId
        }

        val targetEpisodeId = if (ignoreEpisodeFilter) -999L else (episode?.id ?: -1L)
        if (!forceRefresh &&
            lastLoadedTorrentEpisodeId == targetEpisodeId &&
            currentState.torrentResources.isNotEmpty() &&
            currentState.isTorrentEpisodeFilterIgnored == ignoreEpisodeFilter
        ) {
            return
        }

        val primaryEpSort = if (ignoreEpisodeFilter) null else episode?.episodeNumber
        val candidateSorts =
            if (ignoreEpisodeFilter) {
                emptyList()
            } else {
                listOfNotNull(
                    episode?.ep?.takeIf { it > 0f },
                    episode?.sort?.takeIf { it > 0f && it != episode.ep },
                ).distinct().ifEmpty { listOfNotNull(primaryEpSort) }
            }

        if (!forceRefresh && subjectTorrentPool.isNotEmpty()) {
            val instantMatches =
                if (ignoreEpisodeFilter) {
                    subjectTorrentPool
                } else {
                    TorrentFeedRepository.filterAndSort(subjectTorrentPool, candidateSorts)
                }
            if (instantMatches.isNotEmpty()) {
                torrentJob?.cancel()
                lastLoadedTorrentEpisodeId = targetEpisodeId
                _state.update {
                    it.copy(
                        torrentResources = instantMatches,
                        isTorrentLoading = false,
                        isTorrentEpisodeFilterIgnored = ignoreEpisodeFilter,
                    )
                }
                return
            }
        }

        val title = subject.displayName
        val altTitles =
            (
                listOfNotNull(
                    subject.name.takeIf { it.isNotBlank() && it != title },
                    subject.nameCn.takeIf { it.isNotBlank() && it != title },
                ) + subject.titleAliases
            ).distinct()

        torrentJob?.cancel()
        val hasExisting = currentState.torrentResources.isNotEmpty()
        _state.update {
            it.copy(
                torrentResources = if (hasExisting && lastLoadedTorrentEpisodeId == targetEpisodeId) it.torrentResources else emptyList(),
                isTorrentLoading = true,
                isTorrentEpisodeFilterIgnored = ignoreEpisodeFilter,
            )
        }
        lastLoadedTorrentEpisodeId = targetEpisodeId

        torrentJob =
            scope.launch {
                val feedRepo = torrentFeedRepository
                if (feedRepo == null) {
                    _state.update { it.copy(isTorrentLoading = false) }
                    return@launch
                }

                if (subjectTorrentPool.isEmpty() || forceRefresh) {
                    val fullSubjectResources =
                        coroutineScope {
                            activeTorrentRules
                                .map { rule ->
                                    async {
                                        feedRepo.getSubjectTorrentResources(
                                            title = title,
                                            alternativeTitles = altTitles,
                                            subjectId = subjectId,
                                            rule = rule,
                                            forceRefresh = forceRefresh,
                                        )
                                    }
                                }.awaitAll()
                                .flatten()
                        }
                    val fullDeduplicated = fullSubjectResources.mergeAndDeduplicate().distinctBy { it.dedupeKey }
                    subjectTorrentPool.clear()
                    subjectTorrentPool.addAll(fullDeduplicated)
                }

                val matched =
                    if (ignoreEpisodeFilter) {
                        subjectTorrentPool
                    } else {
                        TorrentFeedRepository.filterAndSort(subjectTorrentPool, candidateSorts)
                    }

                val finalResources =
                    if (matched.isEmpty() && candidateSorts.isNotEmpty()) {
                        val targetedResources =
                            coroutineScope {
                                activeTorrentRules
                                    .map { rule ->
                                        async {
                                            feedRepo.getTorrentResources(
                                                title = title,
                                                episodeSort = primaryEpSort,
                                                alternativeTitles = altTitles,
                                                subjectId = subjectId,
                                                rule = rule,
                                                forceRefresh = forceRefresh,
                                                candidateEpisodeSorts = candidateSorts,
                                            )
                                        }
                                    }.awaitAll()
                                    .flatten()
                            }
                        val targetedDeduplicated = targetedResources.mergeAndDeduplicate().distinctBy { it.dedupeKey }
                        val existingKeys = subjectTorrentPool.map { it.dedupeKey }.toSet()
                        subjectTorrentPool.addAll(targetedDeduplicated.filterNot { it.dedupeKey in existingKeys })
                        targetedDeduplicated
                    } else {
                        matched
                    }

                _state.update {
                    it.copy(
                        torrentResources = finalResources,
                        isTorrentLoading = false,
                        isTorrentEpisodeFilterIgnored = ignoreEpisodeFilter,
                    )
                }
            }
    }
}
