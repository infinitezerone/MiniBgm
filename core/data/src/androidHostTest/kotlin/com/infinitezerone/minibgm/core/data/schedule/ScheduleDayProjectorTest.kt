package com.infinitezerone.minibgm.core.data.schedule

import com.infinitezerone.minibgm.core.model.AirSchedule
import com.infinitezerone.minibgm.core.model.AirScheduleEvent
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScheduleDayProjectorTest {
    @Test
    fun fxFighterEp12_appearsOn20261217_andNotOn20261224() {
        val schedule =
            AirSchedule(
                bgmId = 622288L,
                title = "FX戦士くるみちゃん",
                titleCn = "FX战士久留美",
                weekday = 4,
                timeCst = "20:30",
                timeJst = "21:30",
                nextEpisodeNumber = 12,
                nextEpisodeAtUtc = "2026-12-17T12:30:00Z",
                nextEpisodeKind = "actual",
            )
        val events =
            listOf(
                AirScheduleEvent(subjectId = 622288L, episode = 11, airAtUtc = "2026-12-10T12:30:00Z"),
                AirScheduleEvent(subjectId = 622288L, episode = 12, airAtUtc = "2026-12-17T12:30:00Z"),
            )

        val tabs = ScheduleDayProjector.buildDayTabs(today = LocalDate(2026, 12, 23))
        val lastThursday = tabs.first { it.dateString == "2026-12-17" }
        val tomorrowThursday = tabs.first { it.dateString == "2026-12-24" }
        val nowIso = "2026-12-23T05:45:00Z"

        val lastThuItems = ScheduleDayProjector.projectEntriesForDate(listOf(schedule), events, lastThursday, nowIso)
        val tomorrowItems = ScheduleDayProjector.projectEntriesForDate(listOf(schedule), events, tomorrowThursday, nowIso)

        assertEquals(1, lastThuItems.size)
        assertEquals(12, lastThuItems.single().episodeNumber)
        assertTrue(lastThuItems.single().isAired)
        assertTrue(tomorrowItems.isEmpty(), "已于 12-17 完结的条目绝不能出现在 12-24")
    }
}
