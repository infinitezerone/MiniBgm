package com.infinitezerone.minibgm.core.data.schedule

import com.infinitezerone.minibgm.core.common.AppResult
import com.infinitezerone.minibgm.core.common.BgmDispatchers
import com.infinitezerone.minibgm.core.common.TimeUtils
import com.infinitezerone.minibgm.core.data.repository.ScheduleRepository
import com.infinitezerone.minibgm.core.model.AirSchedule
import com.infinitezerone.minibgm.core.model.AirScheduleEvent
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
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/** 排期自然日标签（以今天为锚点，前 6 天 + 今天 + 后 6 天，共 13 天）。 */
data class ScheduleDayTab(
    val dateString: String,
    val weekday: Int,
    val dayOffset: Int,
    val shortDate: String,
    val weekdayLabel: String,
    val isToday: Boolean,
)

/** 经真实自然日与 `air_events` 精准对齐后的单条排期展示模型。 */
data class SharedScheduleEntry(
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

/** 跨端共享的排期页 UI 状态投影。 */
data class SharedScheduleUiState(
    val days: List<ScheduleDayTab> = emptyList(),
    val selectedDateString: String = "",
    val items: List<SharedScheduleEntry> = emptyList(),
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * 纯 Kotlin 的排期自然日聚合器（与 Android `ScheduleViewModel` 语义一致）：
 *
 * - 命中 `air_events` 的条目严格按事件真实 CST 自然日归类（例如上周四 12-17 已播完的第 12 话
 *   只会出现在 `2026-12-17`，不会混进本周四 `2026-12-24`）；
 * - 无 `air_events` 的兜底条目按 `nextEpisodeAtUtc` 自然日归类，或仅在当周按 `weekday` 兜底。
 */
object ScheduleDayProjector {
    private val cstTimeZone = TimeZone.of("Asia/Shanghai")
    private val weekdayLabels = listOf("一", "二", "三", "四", "五", "六", "日")

    fun buildDayTabs(
        today: LocalDate,
        rangeStartOffset: Int = -6,
        rangeEndOffset: Int = 6,
    ): List<ScheduleDayTab> =
        (rangeStartOffset..rangeEndOffset).map { offset ->
            val date = today.plus(DatePeriod(days = offset))
            val weekday = date.dayOfWeek.isoDayNumber // 1=Mon .. 7=Sun
            val mm = date.month.number.toString().padStart(2, '0')
            val dd = date.day.toString().padStart(2, '0')
            ScheduleDayTab(
                dateString = date.toString(),
                weekday = weekday,
                dayOffset = offset,
                shortDate = "$mm-$dd",
                weekdayLabel = weekdayLabels.getOrElse(weekday - 1) { "" },
                isToday = offset == 0,
            )
        }

    fun currentCstDate(): LocalDate = Clock.System.now().toLocalDateTime(cstTimeZone).date

    fun projectEntriesForDate(
        rawSchedules: List<AirSchedule>,
        allAirEvents: List<AirScheduleEvent>,
        targetDay: ScheduleDayTab,
        nowIsoUtc: String,
        allowAdult: Boolean = false,
        currentWeekRange: IntRange = -6..6,
    ): List<SharedScheduleEntry> {
        val allSchedules = if (allowAdult) rawSchedules else rawSchedules.filter { !it.isAdult }
        val schedulesByBgmId = allSchedules.associateBy { it.bgmId }
        val eventsOnThisDay = allAirEvents.filter { TimeUtils.formatIsoToCstDate(it.airAtUtc) == targetDay.dateString }
        val subjectIdsWithEvents = allAirEvents.map { it.subjectId }.toSet()

        val result = mutableListOf<SharedScheduleEntry>()
        val seenOnThisDay = mutableSetOf<Long>()

        eventsOnThisDay.groupBy { it.subjectId }.forEach { (subId, events) ->
            val schedule = schedulesByBgmId[subId] ?: return@forEach
            seenOnThisDay.add(subId)
            events
                .distinctBy { it.episode }
                .sortedBy { it.episode }
                .forEach { event ->
                    val timeText = TimeUtils.formatToCstTime(event.airAtUtc).ifBlank { schedule.timeCst.ifBlank { schedule.timeJst } }
                    result.add(
                        SharedScheduleEntry(
                            bgmId = schedule.bgmId,
                            title = schedule.displayName,
                            coverUrl = schedule.coverUrl,
                            timeText = timeText,
                            episodeNumber = event.episode,
                            totalEpisodes = schedule.totalEpisodes,
                            ratingScore = schedule.ratingScore,
                            airDateString = targetDay.dateString,
                            isAired = event.airAtUtc.isNotBlank() && event.airAtUtc <= nowIsoUtc,
                        ),
                    )
                }
        }

        allSchedules.forEach { schedule ->
            if (schedule.bgmId in seenOnThisDay) return@forEach
            if (schedule.bgmId in subjectIdsWithEvents) return@forEach

            if (schedule.nextEpisodeAtUtc.isNotBlank()) {
                if (TimeUtils.formatIsoToCstDate(schedule.nextEpisodeAtUtc) == targetDay.dateString) {
                    result.add(
                        SharedScheduleEntry(
                            bgmId = schedule.bgmId,
                            title = schedule.displayName,
                            coverUrl = schedule.coverUrl,
                            timeText = schedule.timeCst.ifBlank { schedule.timeJst },
                            episodeNumber = schedule.nextEpisodeNumber,
                            totalEpisodes = schedule.totalEpisodes,
                            ratingScore = schedule.ratingScore,
                            airDateString = targetDay.dateString,
                            isAired = schedule.nextEpisodeAtUtc <= nowIsoUtc,
                        ),
                    )
                }
            } else if (schedule.weekday == targetDay.weekday && targetDay.dayOffset in currentWeekRange) {
                result.add(
                    SharedScheduleEntry(
                        bgmId = schedule.bgmId,
                        title = schedule.displayName,
                        coverUrl = schedule.coverUrl,
                        timeText = schedule.timeCst.ifBlank { schedule.timeJst },
                        episodeNumber = schedule.nextEpisodeNumber,
                        totalEpisodes = schedule.totalEpisodes,
                        ratingScore = schedule.ratingScore,
                        airDateString = targetDay.dateString,
                        isAired = targetDay.dayOffset < 0,
                    ),
                )
            }
        }

        return result.sortedWith(compareBy({ it.timeText.ifBlank { "99:99" } }, { it.bgmId }))
    }
}

/**
 * 跨端共享排期状态持有者（可同时供 Android ViewModel 与 iOS SwiftUI 复用）。
 *
 * 在 iOS 端由 Swift `@Observable` 包装器的 `deinit` 调用 [clear] 释放协程作用域。
 */
class ScheduleStateHolder(
    private val scheduleRepository: ScheduleRepository,
    private val dispatchers: BgmDispatchers = BgmDispatchers(),
    private val allowAdult: Boolean = false,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.main)
    private val initialToday = ScheduleDayProjector.currentCstDate()
    private val dayTabs = ScheduleDayProjector.buildDayTabs(initialToday)
    private val selectedDate = MutableStateFlow(initialToday.toString())
    private val isRefreshing = MutableStateFlow(false)
    private val errorMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SharedScheduleUiState> =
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
            SharedScheduleUiState(
                days = tabs,
                selectedDateString = targetTab.dateString,
                items = entries,
                isRefreshing = refreshing,
                errorMessage = if (entries.isEmpty()) error else null,
            )
        }.flowOn(dispatchers.default)
            .stateIn(
                scope = scope,
                started = SharingStarted.Eagerly,
                initialValue =
                    SharedScheduleUiState(
                        days = dayTabs,
                        selectedDateString = initialToday.toString(),
                    ),
            )

    fun selectDate(dateString: String) {
        if (selectedDate.value != dateString) {
            selectedDate.value = dateString
        }
    }

    fun refresh(force: Boolean = false) {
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
}
