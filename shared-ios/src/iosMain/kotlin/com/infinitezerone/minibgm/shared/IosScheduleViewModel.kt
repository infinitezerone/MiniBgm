package com.infinitezerone.minibgm.shared

import com.infinitezerone.minibgm.shared.presentation.schedule.SharedScheduleViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** SwiftUI 侧排期自然日模型（不含本地化文案，由 UI 层映射）。 */
data class IosScheduleDay(
    val dateString: String,
    val weekday: Int,
    val shortDate: String,
    val isToday: Boolean,
)

/** SwiftUI 侧排期条目模型（含自然日与已播/待播标记）。 */
data class IosScheduleItem(
    val bgmId: Long,
    val title: String,
    val coverUrl: String,
    val timeText: String,
    val episodeNumber: Int,
    val totalEpisodes: Int,
    val ratingScore: Double,
    val airDateString: String,
    val isAired: Boolean,
)

/** SwiftUI 侧排期页整体状态快照。 */
data class IosScheduleUiState(
    val days: List<IosScheduleDay>,
    val selectedDateString: String,
    val items: List<IosScheduleItem>,
    val isRefreshing: Boolean,
    val errorMessage: String?,
)

/**
 * Swift Export 薄适配器：100% 委托给 `:shared-presentation` 的 [SharedScheduleViewModel]，
 * 自身不持有任何业务状态、投影或刷新逻辑；仅将共享状态映射为扁平 Swift DTO。
 */
class IosScheduleViewModel internal constructor(
    private val shared: SharedScheduleViewModel,
) {
    val uiState: Flow<IosScheduleUiState> =
        shared.uiState.map { state ->
            val selectedDay = state.dateItems.getOrNull(state.selectedPageIndex)
            IosScheduleUiState(
                days =
                    state.dateItems.map { day ->
                        IosScheduleDay(
                            dateString = day.dateString,
                            weekday = day.weekday,
                            shortDate = day.shortDate,
                            isToday = day.isToday,
                        )
                    },
                selectedDateString = selectedDay?.dateString.orEmpty(),
                items =
                    state.currentDayEntries.map { entry ->
                        IosScheduleItem(
                            bgmId = entry.bgmId,
                            title = entry.title,
                            coverUrl = entry.coverUrl,
                            timeText = entry.timeText,
                            episodeNumber = entry.episodeNumber,
                            totalEpisodes = entry.totalEpisodes,
                            ratingScore = entry.ratingScore,
                            airDateString = entry.airDateString,
                            isAired = entry.isAired,
                        )
                    },
                isRefreshing = state.isRefreshing || state.isLoading,
                errorMessage = if (state.currentDayEntries.isEmpty()) state.error else null,
            )
        }

    fun selectDate(dateString: String) = shared.selectDate(dateString)

    fun refresh(force: Boolean) = shared.refresh(force)

    fun clear() = shared.clear()
}
