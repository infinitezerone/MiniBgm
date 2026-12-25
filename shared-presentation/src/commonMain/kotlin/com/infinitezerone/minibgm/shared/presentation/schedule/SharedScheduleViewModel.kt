package com.infinitezerone.minibgm.shared.presentation.schedule

import com.infinitezerone.minibgm.core.common.TimeUtils
import com.infinitezerone.minibgm.core.common.onError
import com.infinitezerone.minibgm.core.common.onSuccess
import com.infinitezerone.minibgm.core.data.repository.AuthRepository
import com.infinitezerone.minibgm.core.data.repository.CollectionRepository
import com.infinitezerone.minibgm.core.data.repository.ScheduleRepository
import com.infinitezerone.minibgm.core.data.repository.SettingsRepository
import com.infinitezerone.minibgm.core.data.schedule.ScheduleDayProjector
import com.infinitezerone.minibgm.core.data.schedule.ScheduleEntry
import com.infinitezerone.minibgm.core.model.AirSchedule
import com.infinitezerone.minibgm.core.model.CollectionType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

/** 纯数据层星期与真实日期模型（不含任何本地化文案，由 Android / iOS UI 层映射）。 */
data class WeekdayDateItem(
    val weekday: Int, // 1=周一, ..., 7=周日
    val dateLabel: String, // "9/3"
    val shortDate: String, // "09-03"
    val isToday: Boolean,
    val pageIndex: Int = 0,
    val dateString: String = "",
    val dayOffset: Int = 0,
)

/**
 * 一次性用户提示语义事件：ViewModel 不持有 Android `R.string` / `@StringRes`，
 * 仅下发语义类型（服务端原始文案经 [WatchFailed.serverMessage] 透传），由 UI 层映射为本地化文案。
 */
sealed interface ScheduleUserMessage {
    data object WatchingAdded : ScheduleUserMessage

    data object WatchingRemoved : ScheduleUserMessage

    data class WatchFailed(
        val serverMessage: String? = null,
    ) : ScheduleUserMessage
}

/** 「放送」Tab 的单一不可变 UI 状态（Android Compose / iOS SwiftUI 共用）。 */
data class ScheduleUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val selectedPageIndex: Int = SharedScheduleViewModel.TODAY_PAGE_INDEX,
    val selectedWeekday: Int = SharedScheduleViewModel.currentLocalDate().dayOfWeek.isoDayNumber,
    val todayWeekday: Int = SharedScheduleViewModel.currentLocalDate().dayOfWeek.isoDayNumber,
    val todayPageIndex: Int = SharedScheduleViewModel.TODAY_PAGE_INDEX,
    /** 当前年份（CST 口径），供时间线卡片关键词做「本季新番」判定 */
    val todayYear: Int = SharedScheduleViewModel.currentLocalDate().year,
    val dateItems: List<WeekdayDateItem> = emptyList(),
    val daySchedules: Map<Int, List<AirSchedule>> = emptyMap(),
    val weeklySchedules: Map<Int, List<AirSchedule>> = emptyMap(),
    /** 当前选中页经自然日对齐、排序与已播/待播判定后的轻量条目（供 iOS 等跨端视图直接消费）。 */
    val currentDayEntries: List<ScheduleEntry> = emptyList(),
    val watchingSubjectIds: Set<Long> = emptySet(),
    val onlyWatching: Boolean = false,
    val showLoginPromptDialog: Boolean = false,
    val isLoggedIn: Boolean = false,
) {
    /** 兼容旧接口：当前所选星期的原始番剧列表 */
    val schedules: List<AirSchedule>
        get() = daySchedules[selectedPageIndex] ?: weeklySchedules[selectedWeekday].orEmpty()

    /** 本地是否已有时刻表数据（用于本地优先策略，有数据时绝不展示全屏骨架图） */
    val hasSchedules: Boolean
        get() = daySchedules.values.any { it.isNotEmpty() } || weeklySchedules.values.any { it.isNotEmpty() }

    /** 是否处于离线缓存展示状态：有网络错误发生但本地有缓存数据 */
    val isOfflineCache: Boolean
        get() = error != null && hasSchedules

    /** 当前选中天经过筛选与时间线排序后的条目 */
    val currentDaySchedules: List<AirSchedule>
        get() = getSortedSchedulesForPage(selectedPageIndex, onlyWatching)

    /** 获取指定天（pageIndex）过滤并排序后的条目 */
    fun getSortedSchedulesForPage(
        pageIndex: Int,
        onlyWatchingFilter: Boolean = onlyWatching,
    ): List<AirSchedule> {
        val raw =
            daySchedules[pageIndex] ?: run {
                val weekday = dateItems.getOrNull(pageIndex)?.weekday ?: selectedWeekday
                weeklySchedules[weekday].orEmpty()
            }
        val list =
            if (onlyWatchingFilter) {
                raw.filter { watchingSubjectIds.contains(it.bgmId) }
            } else {
                raw
            }
        return list.sortedWith(
            compareBy<AirSchedule> {
                val time = it.timeCst.ifBlank { it.timeJst }
                if (time.isNotBlank()) 0 else 1
            }.thenBy {
                it.timeCst.ifBlank { it.timeJst }
            },
        )
    }

    fun getTimedSchedulesForPage(pageIndex: Int): List<AirSchedule> =
        getSortedSchedulesForPage(pageIndex).filter {
            (it.timeCst.ifBlank { it.timeJst }).isNotBlank()
        }

    fun getTimeGroupedSchedulesForPage(pageIndex: Int): Map<String, List<AirSchedule>> {
        val timed = getTimedSchedulesForPage(pageIndex)
        val linkedMap = linkedMapOf<String, MutableList<AirSchedule>>()
        for (item in timed) {
            val timeKey = item.timeCst.ifBlank { item.timeJst }
            linkedMap.getOrPut(timeKey) { mutableListOf() }.add(item)
        }
        return linkedMap
    }

    fun getAllDaySchedulesForPage(pageIndex: Int): List<AirSchedule> =
        getSortedSchedulesForPage(pageIndex).filter {
            (it.timeCst.ifBlank { it.timeJst }).isBlank()
        }

    fun getWatchingCountForPage(pageIndex: Int): Int {
        val list =
            daySchedules[pageIndex] ?: run {
                val weekday = dateItems.getOrNull(pageIndex)?.weekday ?: 1
                weeklySchedules[weekday].orEmpty()
            }
        return list.distinctBy { it.bgmId }.count { watchingSubjectIds.contains(it.bgmId) }
    }

    fun getTotalCountForPage(pageIndex: Int): Int {
        val list =
            daySchedules[pageIndex] ?: run {
                val weekday = dateItems.getOrNull(pageIndex)?.weekday ?: 1
                weeklySchedules[weekday].orEmpty()
            }
        return list.distinctBy { it.bgmId }.size
    }

    /** 兼容旧接口：获取指定星期过滤并排序后的条目 */
    fun getSortedSchedulesForWeekday(
        weekday: Int,
        onlyWatchingFilter: Boolean = onlyWatching,
    ): List<AirSchedule> = getSortedSchedulesForPage(findPageIndexForWeekday(weekday), onlyWatchingFilter)

    fun getTimedSchedulesForWeekday(weekday: Int): List<AirSchedule> = getTimedSchedulesForPage(findPageIndexForWeekday(weekday))

    fun getTimeGroupedSchedulesForWeekday(weekday: Int): Map<String, List<AirSchedule>> =
        getTimeGroupedSchedulesForPage(findPageIndexForWeekday(weekday))

    fun getAllDaySchedulesForWeekday(weekday: Int): List<AirSchedule> = getAllDaySchedulesForPage(findPageIndexForWeekday(weekday))

    fun getWatchingCountForWeekday(weekday: Int): Int = getWatchingCountForPage(findPageIndexForWeekday(weekday))

    fun getTotalCountForWeekday(weekday: Int): Int = getTotalCountForPage(findPageIndexForWeekday(weekday))

    private fun findPageIndexForWeekday(weekday: Int): Int {
        val currentWeekRange = (-todayWeekday + 1)..(7 - todayWeekday)
        return dateItems
            .indexOfFirst { it.weekday == weekday && it.dayOffset in currentWeekRange }
            .takeIf { it >= 0 }
            ?: dateItems
                .indexOfFirst { it.weekday == weekday }
                .takeIf { it >= 0 }
            ?: (weekday - 1).coerceIn(0, (dateItems.size - 1).coerceAtLeast(0))
    }
}

/**
 * 跨端共享的放送时刻表 ViewModel（Android Compose & iOS SwiftUI 唯一状态真源）：
 * - 纯 Kotlin KMP 实现，零 Android / `java.time` / 文案资源依赖；
 * - Android 由 `:feature:schedule` 的 `ScheduleViewModel : ViewModel()` 注入 `viewModelScope` 宿主；
 * - iOS 由 `:shared-ios` 持有并在 `@Observable` 包装器的 `deinit` 中调用 [clear] 释放协程。
 */
class SharedScheduleViewModel(
    private val scheduleRepository: ScheduleRepository,
    private val collectionRepository: CollectionRepository,
    private val settingsRepository: SettingsRepository,
    private val authRepository: AuthRepository,
    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    externalScope: CoroutineScope? = null,
    mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    private val ownsScope = externalScope == null
    private val scope: CoroutineScope = externalScope ?: CoroutineScope(SupervisorJob() + mainDispatcher)

    /**
     * 今天（严格按 CST 口径计算，与排期时间坐标同源）。
     */
    private fun today(): LocalDate = Instant.fromEpochMilliseconds(clock()).toLocalDateTime(CST_TIME_ZONE).date

    // ---- 用户意图流 ----

    private val selectedPageIndex = MutableStateFlow(TODAY_PAGE_INDEX)
    private val onlyWatching = MutableStateFlow(false)
    private val showLoginPromptDialog = MutableStateFlow(false)

    private val refreshRequests =
        MutableSharedFlow<Boolean>(
            replay = 1,
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    private val refreshState = MutableStateFlow(RefreshState())

    private val isLoggedIn =
        authRepository.isLoggedIn
            .stateIn(scope, SharingStarted.Eagerly, false)

    private val _userMessage = Channel<ScheduleUserMessage>(Channel.BUFFERED)
    val userMessage: Flow<ScheduleUserMessage> = _userMessage.receiveAsFlow()

    // 监听全量放送流与播出事件，统一经 ScheduleDayProjector 生成 13 天时刻表
    private val scheduleDataFlow: Flow<Pair<Map<Int, List<AirSchedule>>, Map<Int, List<AirSchedule>>>> =
        combine(
            scheduleRepository.getAllSchedulesStream(),
            scheduleRepository.getAllAirEventsStream(),
            settingsRepository.settings,
        ) { rawSchedules, allAirEvents, userSettings ->
            val allSchedules = if (userSettings.showRestrictedContent) rawSchedules else rawSchedules.filter { !it.isAdult }
            val currentToday = today()
            val scheduleDays = ScheduleDayProjector.buildDayTabs(currentToday)
            val todayWeekday = currentToday.dayOfWeek.isoDayNumber
            val currentWeekRange = (-todayWeekday + 1)..(7 - todayWeekday)

            val dayMap =
                scheduleDays
                    .mapIndexed { pageIndex, targetDay ->
                        pageIndex to
                            ScheduleDayProjector.projectSchedulesForDay(
                                rawSchedules = rawSchedules,
                                allAirEvents = allAirEvents,
                                targetDay = targetDay,
                                allowAdult = userSettings.showRestrictedContent,
                                currentWeekRange = currentWeekRange,
                            )
                    }.toMap()

            // 保持对 1..7 周视图的向下兼容
            val weeklyMap = (1..7).associateWith { mutableListOf<AirSchedule>() }
            allSchedules.forEach { schedule ->
                weeklyMap[schedule.weekday]?.add(schedule)
            }

            dayMap to weeklyMap
        }.flowOn(computationDispatcher)

    private val userCollectionsFlow =
        combine(
            collectionRepository.getCollectionsByTypeStream(CollectionType.DOING),
            collectionRepository.getCollectionsByTypeStream(CollectionType.WISH),
        ) { doing, wish ->
            (doing + wish).distinctBy { it.subjectId }
        }.distinctUntilChanged()

    private val collectionsStateFlow =
        userCollectionsFlow
            .map { userCollections ->
                userCollections.map { it.subjectId }.toSet()
            }.distinctUntilChanged()

    private val filterFlow =
        combine(selectedPageIndex, onlyWatching) { pageIndex, onlyWatch ->
            pageIndex to onlyWatch
        }

    private data class ExtraScheduleState(
        val showLogin: Boolean,
        val loggedIn: Boolean,
    )

    private val extraStateFlow =
        combine(
            showLoginPromptDialog,
            isLoggedIn,
        ) { showLogin, loggedIn ->
            ExtraScheduleState(showLogin, loggedIn)
        }

    val uiState: StateFlow<ScheduleUiState> =
        combine(
            scheduleDataFlow,
            collectionsStateFlow,
            filterFlow,
            refreshState,
            extraStateFlow,
        ) {
            (daySchedules, weeklySchedules),
            watchingIds,
            (pageIndex, onlyWatch),
            (refreshing, syncing, error),
            extra,
            ->
            val (showLogin, loggedIn) = extra
            val currentToday = today()
            val currentWeekday = currentToday.dayOfWeek.isoDayNumber
            val currentDateItems = calculateDateItems(currentToday)
            val safePageIndex = pageIndex.coerceIn(0, (currentDateItems.size - 1).coerceAtLeast(0))
            val selectedDay = currentDateItems.getOrNull(safePageIndex)
            val selectedWeekday = selectedDay?.weekday ?: currentWeekday
            val nowIsoUtc = TimeUtils.isoUtcFromEpochMillis(clock())
            val selectedRaw = daySchedules[safePageIndex].orEmpty()
            val filteredEntries =
                if (onlyWatch) {
                    selectedRaw.filter { watchingIds.contains(it.bgmId) }
                } else {
                    selectedRaw
                }
            val currentDayEntries =
                filteredEntries
                    .map { schedule ->
                        val timeText = schedule.timeCst.ifBlank { schedule.timeJst }
                        val isAired =
                            if (schedule.nextEpisodeAtUtc.isNotBlank()) {
                                schedule.nextEpisodeAtUtc <= nowIsoUtc
                            } else {
                                (selectedDay?.dayOffset ?: 0) < 0
                            }
                        ScheduleEntry(
                            bgmId = schedule.bgmId,
                            title = schedule.displayName,
                            coverUrl = schedule.coverUrl,
                            timeText = timeText,
                            episodeNumber = schedule.nextEpisodeNumber,
                            totalEpisodes = schedule.totalEpisodes,
                            ratingScore = schedule.ratingScore,
                            airDateString = selectedDay?.dateString.orEmpty(),
                            isAired = isAired,
                        )
                    }.sortedWith(compareBy({ it.timeText.ifBlank { "99:99" } }, { it.bgmId }))

            ScheduleUiState(
                isLoading =
                    (syncing || refreshing) && daySchedules.values.all { it.isEmpty() } && weeklySchedules.values.all { it.isEmpty() },
                isRefreshing = refreshing,
                error = error,
                selectedPageIndex = safePageIndex,
                selectedWeekday = selectedWeekday,
                todayWeekday = currentWeekday,
                todayYear = currentToday.year,
                todayPageIndex = TODAY_PAGE_INDEX,
                dateItems = currentDateItems,
                daySchedules = daySchedules,
                weeklySchedules = weeklySchedules,
                currentDayEntries = currentDayEntries,
                watchingSubjectIds = watchingIds,
                onlyWatching = onlyWatch,
                showLoginPromptDialog = showLogin,
                isLoggedIn = loggedIn,
            )
        }.stateIn(
            scope = scope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue =
                run {
                    val initialToday = today()
                    val initialWeekday = initialToday.dayOfWeek.isoDayNumber
                    ScheduleUiState(
                        isLoading = false,
                        isRefreshing = false,
                        selectedPageIndex = TODAY_PAGE_INDEX,
                        selectedWeekday = initialWeekday,
                        todayWeekday = initialWeekday,
                        todayYear = initialToday.year,
                        todayPageIndex = TODAY_PAGE_INDEX,
                        dateItems = calculateDateItems(initialToday),
                        isLoggedIn = false,
                    )
                },
        )

    init {
        scope.launch {
            refreshRequests.collect { force ->
                runCatching { performRefresh(force) }
            }
        }
        scope.launch {
            if (scheduleRepository.getScheduleDefaultOnlyWatching()) {
                onlyWatching.value = true
            }
        }
        refresh()
    }

    fun selectPage(pageIndex: Int) {
        selectedPageIndex.value = pageIndex.coerceIn(0, TOTAL_SCHEDULE_DAYS - 1)
    }

    fun selectDate(dateString: String) {
        val index = calculateDateItems(today()).indexOfFirst { it.dateString == dateString }
        if (index >= 0) {
            selectedPageIndex.value = index
        }
    }

    /** 对外保持星期语义；内部换算成 13 天长卷的页索引写入单一选日意图流 */
    fun selectWeekday(weekday: Int) {
        val currentToday = today()
        val dateItems = calculateDateItems(currentToday)
        val currentWeekday = currentToday.dayOfWeek.isoDayNumber
        val currentWeekRange = (-currentWeekday + 1)..(7 - currentWeekday)
        val targetIndex =
            dateItems
                .indexOfFirst { it.weekday == weekday && it.dayOffset in currentWeekRange }
                .takeIf { it >= 0 }
                ?: dateItems
                    .indexOfFirst { it.weekday == weekday }
                    .takeIf { it >= 0 }
                ?: TODAY_PAGE_INDEX
        selectedPageIndex.value = targetIndex
    }

    fun toggleOnlyWatching() {
        if (!isLoggedIn.value && !onlyWatching.value) {
            showLoginPromptDialog.value = true
            return
        }
        val next = !onlyWatching.value
        onlyWatching.value = next
        scope.launch {
            scheduleRepository.setScheduleDefaultOnlyWatching(next)
        }
    }

    fun toggleWatching(subjectId: Long) {
        if (!isLoggedIn.value) {
            showLoginPromptDialog.value = true
            return
        }

        val isWatching = uiState.value.watchingSubjectIds.contains(subjectId)
        val targetType = if (isWatching) CollectionType.DROPPED else CollectionType.DOING

        scope.launch {
            collectionRepository
                .updateCollectionStatus(subjectId, targetType)
                .onSuccess {
                    val msg =
                        if (targetType == CollectionType.DOING) {
                            ScheduleUserMessage.WatchingAdded
                        } else {
                            ScheduleUserMessage.WatchingRemoved
                        }
                    _userMessage.send(msg)
                }.onError { _, message ->
                    _userMessage.send(
                        ScheduleUserMessage.WatchFailed(
                            serverMessage = message.ifBlank { null },
                        ),
                    )
                }
        }
    }

    fun dismissLoginPrompt() {
        showLoginPromptDialog.value = false
    }

    /** [force] = 下拉刷新等用户显式动作；页面重建触发的静默刷新走仓库层 12 小时节流 */
    fun refresh(force: Boolean = false) {
        refreshRequests.tryEmit(force)
    }

    /** 释放内部协程作用域（仅在未传入 `externalScope` 时生效，如 iOS `deinit`）。 */
    fun clear() {
        if (ownsScope) {
            scope.cancel()
        }
    }

    private suspend fun performRefresh(force: Boolean) {
        if (force) {
            refreshState.update { it.copy(isRefreshing = true) }
        }
        refreshState.update { it.copy(isSyncing = true) }
        try {
            if (isLoggedIn.value) {
                scope.launch {
                    collectionRepository.syncWatchingCollections(force = force)
                }
            }
            scheduleRepository
                .refreshAllSchedules(force = force)
                .onSuccess { refreshState.update { state -> state.copy(error = null) } }
                .onError { _, message -> refreshState.update { state -> state.copy(error = message) } }
        } finally {
            refreshState.update { it.copy(isSyncing = false, isRefreshing = false) }
        }
    }

    companion object {
        const val TODAY_PAGE_INDEX = 6
        const val TOTAL_SCHEDULE_DAYS = 13
        val CST_TIME_ZONE: TimeZone = TimeZone.of("Asia/Shanghai")

        fun currentLocalDate(): LocalDate =
            Clock.System
                .now()
                .toLocalDateTime(CST_TIME_ZONE)
                .date

        fun calculateDateItems(today: LocalDate): List<WeekdayDateItem> =
            ScheduleDayProjector
                .buildDayTabs(today)
                .mapIndexed { index, day ->
                    val date = today.plus(DatePeriod(days = day.dayOffset))
                    WeekdayDateItem(
                        weekday = day.weekday,
                        dateLabel = "${date.month.number}/${date.day}",
                        shortDate = day.shortDate,
                        isToday = day.isToday,
                        pageIndex = index,
                        dateString = day.dateString,
                        dayOffset = day.dayOffset,
                    )
                }
    }

    private data class RefreshState(
        val isRefreshing: Boolean = false,
        val isSyncing: Boolean = true,
        val error: String? = null,
    )
}
