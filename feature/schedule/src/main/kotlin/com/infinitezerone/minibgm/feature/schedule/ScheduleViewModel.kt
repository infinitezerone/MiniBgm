package com.infinitezerone.minibgm.feature.schedule

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.infinitezerone.minibgm.core.data.repository.AuthRepository
import com.infinitezerone.minibgm.core.data.repository.CollectionRepository
import com.infinitezerone.minibgm.core.data.repository.ScheduleRepository
import com.infinitezerone.minibgm.core.data.repository.SettingsRepository
import com.infinitezerone.minibgm.shared.presentation.schedule.ScheduleUserMessage
import com.infinitezerone.minibgm.shared.presentation.schedule.SharedScheduleViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate
import java.time.ZoneId
import com.infinitezerone.minibgm.shared.presentation.schedule.ScheduleUiState as SharedScheduleUiState
import com.infinitezerone.minibgm.shared.presentation.schedule.WeekdayDateItem as SharedWeekdayDateItem

typealias WeekdayDateItem = SharedWeekdayDateItem
typealias ScheduleUiState = SharedScheduleUiState

/**
 * Android 端 `ScheduleViewModel` 生命周期宿主：
 * 全部状态机、排期投影、筛选与语义事件已下沉至 `:shared-presentation` 的 [SharedScheduleViewModel]，
 * 此处仅负责注入 `viewModelScope` 并向 Compose UI 转发接口。
 */
class ScheduleViewModel(
    scheduleRepository: ScheduleRepository,
    collectionRepository: CollectionRepository,
    settingsRepository: SettingsRepository,
    authRepository: AuthRepository,
    clock: () -> Long = { System.currentTimeMillis() },
    computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    private val shared =
        SharedScheduleViewModel(
            scheduleRepository = scheduleRepository,
            collectionRepository = collectionRepository,
            settingsRepository = settingsRepository,
            authRepository = authRepository,
            clock = clock,
            computationDispatcher = computationDispatcher,
            externalScope = viewModelScope,
        )

    val uiState: StateFlow<ScheduleUiState> get() = shared.uiState
    val userMessage: Flow<ScheduleUserMessage> get() = shared.userMessage

    fun selectPage(pageIndex: Int) = shared.selectPage(pageIndex)

    fun selectWeekday(weekday: Int) = shared.selectWeekday(weekday)

    fun toggleOnlyWatching() = shared.toggleOnlyWatching()

    fun toggleWatching(subjectId: Long) = shared.toggleWatching(subjectId)

    fun dismissLoginPrompt() = shared.dismissLoginPrompt()

    fun refresh(force: Boolean = false) = shared.refresh(force)

    companion object {
        const val TODAY_PAGE_INDEX = SharedScheduleViewModel.TODAY_PAGE_INDEX
        const val TOTAL_SCHEDULE_DAYS = SharedScheduleViewModel.TOTAL_SCHEDULE_DAYS
        val CST_ZONE_ID: ZoneId = ZoneId.of("Asia/Shanghai")

        fun currentLocalDate(): LocalDate = LocalDate.now(CST_ZONE_ID)

        fun calculateDateItems(today: LocalDate): List<WeekdayDateItem> =
            SharedScheduleViewModel.calculateDateItems(
                kotlinx.datetime.LocalDate(today.year, today.monthValue, today.dayOfMonth),
            )
    }
}
