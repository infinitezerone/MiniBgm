package com.infinitezerone.minibgm.core.data.schedule

import com.infinitezerone.minibgm.core.common.TimeUtils
import com.infinitezerone.minibgm.core.model.AirSchedule
import com.infinitezerone.minibgm.core.model.AirScheduleEvent
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/**
 * 纯数据层的排期自然日模型（不含任何展示文案或 UI 状态）。
 */
data class ScheduleDay(
    val dateString: String,
    val weekday: Int,
    val dayOffset: Int,
    val shortDate: String,
    val isToday: Boolean,
)

/**
 * 经真实 CST 自然日与 `air_events` 精准对齐后的单条排期数据模型。
 */
data class ScheduleEntry(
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

/**
 * 纯 Kotlin 的排期自然日数据投影器（无 `CoroutineScope`、无 `Dispatchers.Main`、无 UI 文案）：
 *
 * - 命中 `air_events` 的条目严格按事件真实 CST 自然日归类（例如上周四 12-17 已播完的第 12 话
 *   只会出现在 `2026-12-17`，不会混进本周四 `2026-12-24`）；
 * - 无 `air_events` 的兜底条目按 `nextEpisodeAtUtc` 自然日归类，或仅在当周按 `weekday` 兜底。
 */
object ScheduleDayProjector {
    private val cstTimeZone = TimeZone.of("Asia/Shanghai")

    fun buildDayTabs(
        today: LocalDate,
        rangeStartOffset: Int = -6,
        rangeEndOffset: Int = 6,
    ): List<ScheduleDay> =
        (rangeStartOffset..rangeEndOffset).map { offset ->
            val date = today.plus(DatePeriod(days = offset))
            val weekday = date.dayOfWeek.isoDayNumber // 1=Mon .. 7=Sun
            val mm =
                date.month.number
                    .toString()
                    .padStart(2, '0')
            val dd = date.day.toString().padStart(2, '0')
            ScheduleDay(
                dateString = date.toString(),
                weekday = weekday,
                dayOffset = offset,
                shortDate = "$mm-$dd",
                isToday = offset == 0,
            )
        }

    fun currentCstDate(): LocalDate =
        Clock.System
            .now()
            .toLocalDateTime(cstTimeZone)
            .date

    /**
     * 按真实 CST 自然日投影出完整的 [AirSchedule] 列表（保留全部字段供 Android / iOS 共用）。
     *
     * 命中 `air_events` 的条目严格按事件自然日归类；无 `air_events` 的兜底条目按
     * `nextEpisodeAtUtc` 自然日归类，或仅在当周按 `weekday` 兜底。
     */
    fun projectSchedulesForDay(
        rawSchedules: List<AirSchedule>,
        allAirEvents: List<AirScheduleEvent>,
        targetDay: ScheduleDay,
        allowAdult: Boolean = false,
        currentWeekRange: IntRange = -6..6,
    ): List<AirSchedule> {
        val allSchedules = if (allowAdult) rawSchedules else rawSchedules.filter { !it.isAdult }
        val schedulesByBgmId = allSchedules.associateBy { it.bgmId }
        val eventsByDate = allAirEvents.groupBy { TimeUtils.formatIsoToCstDate(it.airAtUtc) }
        val subjectIdsWithEvents = allAirEvents.map { it.subjectId }.toSet()

        val result = mutableListOf<AirSchedule>()
        val seenOnThisDay = mutableSetOf<Long>()

        eventsByDate[targetDay.dateString]
            .orEmpty()
            .groupBy { it.subjectId }
            .forEach { (subId, events) ->
                val schedule = schedulesByBgmId[subId] ?: return@forEach
                seenOnThisDay.add(subId)
                events
                    .distinctBy { it.episode }
                    .sortedBy { it.episode }
                    .forEach { event ->
                        result.add(
                            schedule.copy(
                                weekday = targetDay.weekday,
                                nextEpisodeNumber = event.episode,
                                nextEpisodeAtUtc = event.airAtUtc,
                                timeCst = TimeUtils.formatToCstTime(event.airAtUtc).ifBlank { schedule.timeCst },
                                timeJst = TimeUtils.formatToJstTime(event.airAtUtc).ifBlank { schedule.timeJst },
                            ),
                        )
                    }
            }

        allSchedules.forEach { schedule ->
            if (schedule.bgmId in seenOnThisDay) return@forEach
            if (schedule.bgmId in subjectIdsWithEvents) return@forEach

            if (schedule.nextEpisodeAtUtc.isNotBlank()) {
                if (TimeUtils.formatIsoToCstDate(schedule.nextEpisodeAtUtc) == targetDay.dateString) {
                    result.add(schedule.copy(weekday = targetDay.weekday))
                }
            } else if (schedule.weekday == targetDay.weekday && targetDay.dayOffset in currentWeekRange) {
                result.add(schedule)
            }
        }

        return result
    }

    fun projectEntriesForDate(
        rawSchedules: List<AirSchedule>,
        allAirEvents: List<AirScheduleEvent>,
        targetDay: ScheduleDay,
        nowIsoUtc: String,
        allowAdult: Boolean = false,
        currentWeekRange: IntRange = -6..6,
    ): List<ScheduleEntry> =
        projectSchedulesForDay(
            rawSchedules = rawSchedules,
            allAirEvents = allAirEvents,
            targetDay = targetDay,
            allowAdult = allowAdult,
            currentWeekRange = currentWeekRange,
        ).map { schedule ->
            val timeText = schedule.timeCst.ifBlank { schedule.timeJst }
            val isAired =
                if (schedule.nextEpisodeAtUtc.isNotBlank()) {
                    schedule.nextEpisodeAtUtc <= nowIsoUtc
                } else {
                    targetDay.dayOffset < 0
                }
            ScheduleEntry(
                bgmId = schedule.bgmId,
                title = schedule.displayName,
                coverUrl = schedule.coverUrl,
                timeText = timeText,
                episodeNumber = schedule.nextEpisodeNumber,
                totalEpisodes = schedule.totalEpisodes,
                ratingScore = schedule.ratingScore,
                airDateString = targetDay.dateString,
                isAired = isAired,
            )
        }.sortedWith(compareBy({ it.timeText.ifBlank { "99:99" } }, { it.bgmId }))
}
