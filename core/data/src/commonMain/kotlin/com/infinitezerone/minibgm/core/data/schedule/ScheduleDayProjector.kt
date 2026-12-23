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
            val mm = date.month.number.toString().padStart(2, '0')
            val dd = date.day.toString().padStart(2, '0')
            ScheduleDay(
                dateString = date.toString(),
                weekday = weekday,
                dayOffset = offset,
                shortDate = "$mm-$dd",
                isToday = offset == 0,
            )
        }

    fun currentCstDate(): LocalDate = Clock.System.now().toLocalDateTime(cstTimeZone).date

    fun projectEntriesForDate(
        rawSchedules: List<AirSchedule>,
        allAirEvents: List<AirScheduleEvent>,
        targetDay: ScheduleDay,
        nowIsoUtc: String,
        allowAdult: Boolean = false,
        currentWeekRange: IntRange = -6..6,
    ): List<ScheduleEntry> {
        val allSchedules = if (allowAdult) rawSchedules else rawSchedules.filter { !it.isAdult }
        val schedulesByBgmId = allSchedules.associateBy { it.bgmId }
        val eventsOnThisDay = allAirEvents.filter { TimeUtils.formatIsoToCstDate(it.airAtUtc) == targetDay.dateString }
        val subjectIdsWithEvents = allAirEvents.map { it.subjectId }.toSet()

        val result = mutableListOf<ScheduleEntry>()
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
                        ScheduleEntry(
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
                        ScheduleEntry(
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
                    ScheduleEntry(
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
