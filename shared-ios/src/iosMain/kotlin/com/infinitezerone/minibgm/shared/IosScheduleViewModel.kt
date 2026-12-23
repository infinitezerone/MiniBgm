package com.infinitezerone.minibgm.shared

import com.infinitezerone.minibgm.core.common.AppResult
import com.infinitezerone.minibgm.core.common.BgmDispatchers
import com.infinitezerone.minibgm.core.common.TimeUtils
import com.infinitezerone.minibgm.core.data.repository.ScheduleRepository
import com.infinitezerone.minibgm.core.data.schedule.ScheduleDayProjector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.isoDayNumber
import kotlin.time.Clock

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
 * 表现层排期状态持有者（归属于 `:shared-ios`，不污染 `:core:data`）。
 *
 * iOS 在 `@Observable` 包装器的 `deinit` 中调用 [clear] 释放协程作用域。
 */
class IosScheduleViewModel internal constructor(
    private val scheduleRepository: ScheduleRepository,
    private val dispatchers: BgmDispatchers = BgmDispatchers(),
    private val allowAdult: Boolean = false,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
    private val initialToday = ScheduleDayProjector.currentCstDate()
    private val initialDays = ScheduleDayProjector.buildDayTabs(initialToday).map { it.toIosDay() }
    private val selectedDate = MutableStateFlow(initialToday.toString())
    private val isRefreshing = MutableStateFlow(false)
    private val errorMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<IosScheduleUiState> =
        combine(
            scheduleRepository.getAllSchedulesStream(),
            scheduleRepository.getAllAirEventsStream(),
            selectedDate,
            isRefreshing,
            errorMessage,
        ) { rawSchedules, allAirEvents, currentDateStr, refreshing, error ->
            val currentToday = ScheduleDayProjector.currentCstDate()
            val tabs = ScheduleDayProjector.buildDayTabs(currentToday)
            val targetTab = tabs.firstOrNull { it.dateString == currentDateStr } ?: tabs.first { it.isToday }
            val todayWeekday = currentToday.dayOfWeek.isoDayNumber
            val currentWeekRange = (-todayWeekday + 1)..(7 - todayWeekday)
            val nowIsoUtc = TimeUtils.isoUtcFromEpochMillis(Clock.System.now().toEpochMilliseconds())
            val entries =
                ScheduleDayProjector.projectEntriesForDate(
                    rawSchedules = rawSchedules,
                    allAirEvents = allAirEvents,
                    targetDay = targetTab,
                    nowIsoUtc = nowIsoUtc,
                    allowAdult = allowAdult,
                    currentWeekRange = currentWeekRange,
                )
            IosScheduleUiState(
                days = tabs.map { it.toIosDay() },
                selectedDateString = targetTab.dateString,
                items =
                    entries.map { entry ->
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
                isRefreshing = refreshing,
                errorMessage = if (entries.isEmpty()) error else null,
            )
        }.flowOn(dispatchers.default)
            .stateIn(
                scope = scope,
                started = SharingStarted.Eagerly,
                initialValue =
                    IosScheduleUiState(
                        days = initialDays,
                        selectedDateString = initialToday.toString(),
                        items = emptyList(),
                        isRefreshing = false,
                        errorMessage = null,
                    ),
            )

    fun selectDate(dateString: String) {
        if (selectedDate.value != dateString) {
            selectedDate.value = dateString
        }
    }

    fun refresh(force: Boolean) {
        if (isRefreshing.value) return
        scope.launch {
            isRefreshing.value = true
            errorMessage.value = null
            try {
                when (val result = scheduleRepository.refreshAllSchedules(force = force)) {
                    is AppResult.Success -> errorMessage.value = null
                    is AppResult.Error -> errorMessage.value = result.message
                    AppResult.Loading -> Unit
                }
            } finally {
                isRefreshing.value = false
            }
        }
    }

    fun clear() {
        scope.cancel()
    }

    private fun com.infinitezerone.minibgm.core.data.schedule.ScheduleDay.toIosDay(): IosScheduleDay =
        IosScheduleDay(
            dateString = dateString,
            weekday = weekday,
            shortDate = shortDate,
            isToday = isToday,
        )
}
