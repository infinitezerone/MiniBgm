package com.infinitezerone.minibgm.shared

import com.infinitezerone.minibgm.core.ai.di.aiModule
import com.infinitezerone.minibgm.core.common.AppResult
import com.infinitezerone.minibgm.core.data.di.dataModule
import com.infinitezerone.minibgm.core.data.di.platformDataModule
import com.infinitezerone.minibgm.core.data.repository.CollectionRepository
import com.infinitezerone.minibgm.core.data.repository.ScheduleRepository
import com.infinitezerone.minibgm.core.data.repository.SearchRepository
import com.infinitezerone.minibgm.core.data.repository.SubjectRepository
import com.infinitezerone.minibgm.core.data.schedule.ScheduleDayTab
import com.infinitezerone.minibgm.core.data.schedule.ScheduleStateHolder
import com.infinitezerone.minibgm.core.data.schedule.SharedScheduleEntry
import com.infinitezerone.minibgm.core.database.di.databaseModule
import com.infinitezerone.minibgm.core.datastore.di.datastoreModule
import com.infinitezerone.minibgm.core.model.AirSchedule
import com.infinitezerone.minibgm.core.model.CollectionType
import com.infinitezerone.minibgm.core.model.LocalCollectionRecord
import com.infinitezerone.minibgm.core.model.Subject
import com.infinitezerone.minibgm.core.network.BgmAuthConfig
import com.infinitezerone.minibgm.core.network.di.networkModule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.koin.core.Koin
import org.koin.core.context.startKoin

/** SwiftUI 侧轻量排期自然日标签模型。 */
data class IosScheduleDay(
    val dateString: String,
    val weekday: Int,
    val shortDate: String,
    val weekdayLabel: String,
    val isToday: Boolean,
)

/** SwiftUI 侧轻量排期条目模型（含自然日与已播/待播标记）。 */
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

/** SwiftUI 侧轻量排期页整体状态快照。 */
data class IosScheduleUiState(
    val days: List<IosScheduleDay>,
    val selectedDateString: String,
    val items: List<IosScheduleItem>,
    val isRefreshing: Boolean,
    val errorMessage: String?,
)

/**
 * 共享 [ScheduleStateHolder] 的 Swift 导出薄壳：
 * iOS 在 `@Observable` 包装器的 `deinit` 中调用 [clear] 释放协程作用域。
 */
class IosScheduleViewModel internal constructor(
    private val holder: ScheduleStateHolder,
) {
    val uiState: Flow<IosScheduleUiState> =
        holder.uiState.map { state ->
            IosScheduleUiState(
                days =
                    state.days.map { day ->
                        IosScheduleDay(
                            dateString = day.dateString,
                            weekday = day.weekday,
                            shortDate = day.shortDate,
                            weekdayLabel = day.weekdayLabel,
                            isToday = day.isToday,
                        )
                    },
                selectedDateString = state.selectedDateString,
                items =
                    state.items.map { entry ->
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
                isRefreshing = state.isRefreshing,
                errorMessage = state.errorMessage,
            )
        }

    fun selectDate(dateString: String) = holder.selectDate(dateString)

    fun refresh(force: Boolean) = holder.refresh(force = force)

    fun clear() = holder.clear()
}

/** SwiftUI 侧轻量搜索结果模型。 */
data class IosSubjectSummary(
    val id: Long,
    val title: String,
    val subtitle: String,
    val coverUrl: String,
    val ratingScore: Double,
    val airDate: String,
)

/** SwiftUI 侧轻量条目详情模型。 */
data class IosSubjectDetail(
    val id: Long,
    val title: String,
    val originalTitle: String,
    val summary: String,
    val coverUrl: String,
    val airDate: String,
    val totalEpisodes: Int,
    val ratingScore: Double,
    val tags: List<String>,
)

/** SwiftUI 侧轻量本地收藏/追番模型（含 Outbox 同步状态）。 */
data class IosCollectionItem(
    val subjectId: Long,
    val title: String,
    val coverUrl: String,
    val totalEpisodes: Int,
    val type: Int,
    val epStatus: Int,
    val isPendingUpload: Boolean,
)

/**
 * MiniBgm iOS 无视频版共享业务入口（Koin 装配 + 纯 Repository Facade）。
 *
 * 所有业务读写均通过 `:core:data` Repository 完成（不直连 DAO）；
 * 借助 Kotlin 2.5 Swift Export 内置的 `KotlinCoroutineSupport`，所有 `suspend` 与 `Flow`
 * 直接桥接为 Swift 原生 `async throws` 与 `AsyncSequence`。
 */
object MiniBgmIosBridge {
    private var koin: Koin? = null

    fun start(
        userAgent: String = "MiniBgm-iOS/0.1.0",
        oauthProxyUrl: String = "",
    ) {
        if (koin != null) return
        val app =
            startKoin {
                modules(
                    databaseModule,
                    datastoreModule,
                    networkModule(
                        enableNetworkLogging = false,
                        userAgent = userAgent,
                        authConfig = BgmAuthConfig(tokenProxyUrl = oauthProxyUrl.trim()),
                    ),
                    dataModule(),
                    platformDataModule,
                    aiModule(userAgent = userAgent),
                )
            }
        koin = app.koin
    }

    private fun requireKoin(): Koin =
        koin ?: run {
            start()
            checkNotNull(koin) { "MiniBgmIosBridge Koin failed to initialize" }
        }

    fun createScheduleViewModel(): IosScheduleViewModel =
        IosScheduleViewModel(
            ScheduleStateHolder(
                scheduleRepository = requireKoin().get<ScheduleRepository>(),
            ),
        )

    suspend fun searchSubjects(query: String): List<IosSubjectSummary> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val repo = requireKoin().get<SearchRepository>()
        return when (val result = repo.searchSubjects(query = trimmed, type = 2, limit = 20, offset = 0)) {
            is AppResult.Success -> result.data.list.map { it.toIosSummary() }
            is AppResult.Error -> throw IllegalStateException(result.message, result.throwable)
            AppResult.Loading -> emptyList()
        }
    }

    suspend fun getSubjectDetail(subjectId: Long): IosSubjectDetail {
        val repo = requireKoin().get<SubjectRepository>()
        return when (val result = repo.fetchSubjectDetail(subjectId)) {
            is AppResult.Success -> result.data.toIosDetail()
            is AppResult.Error -> throw IllegalStateException(result.message, result.throwable)
            AppResult.Loading -> throw IllegalStateException("Subject detail is still loading")
        }
    }

    // ── Local-first 免登录收藏 + Outbox（统一经 CollectionRepository） ──

    fun observeCollections(type: Int): Flow<List<IosCollectionItem>> =
        requireKoin()
            .get<CollectionRepository>()
            .observeLocalCollections(CollectionType.fromValue(type))
            .map { list -> list.map { it.toIosCollectionItem() } }

    fun observeCollection(subjectId: Long): Flow<IosCollectionItem?> =
        requireKoin()
            .get<CollectionRepository>()
            .observeLocalCollection(subjectId)
            .map { it?.toIosCollectionItem() }

    fun observePendingUploadCount(): Flow<Int> =
        requireKoin()
            .get<CollectionRepository>()
            .observePendingUploadCount()

    suspend fun saveLocalCollection(
        subjectId: Long,
        title: String,
        coverUrl: String,
        totalEpisodes: Int,
        type: Int,
        epStatus: Int,
    ) {
        requireKoin()
            .get<CollectionRepository>()
            .saveLocalCollection(
                subjectId = subjectId,
                title = title,
                coverUrl = coverUrl,
                totalEpisodes = totalEpisodes,
                type = CollectionType.fromValue(type),
                epStatus = epStatus,
            )
    }

    suspend fun removeLocalCollection(subjectId: Long) {
        requireKoin()
            .get<CollectionRepository>()
            .removeLocalCollection(subjectId)
    }

    private fun Subject.toIosSummary(): IosSubjectSummary =
        IosSubjectSummary(
            id = id,
            title = nameCn.ifBlank { name },
            subtitle = if (nameCn.isNotBlank() && name != nameCn) name else "",
            coverUrl = images?.common?.ifBlank { images?.large.orEmpty() }.orEmpty(),
            ratingScore = rating?.score ?: 0.0,
            airDate = date.ifBlank { airDate },
        )

    private fun Subject.toIosDetail(): IosSubjectDetail =
        IosSubjectDetail(
            id = id,
            title = nameCn.ifBlank { name },
            originalTitle = name,
            summary = summary,
            coverUrl = images?.large?.ifBlank { images?.common.orEmpty() }.orEmpty(),
            airDate = date.ifBlank { airDate },
            totalEpisodes = if (totalEpisodes > 0) totalEpisodes else eps,
            ratingScore = rating?.score ?: 0.0,
            tags = tags.take(8).map { it.name },
        )

    private fun LocalCollectionRecord.toIosCollectionItem(): IosCollectionItem =
        IosCollectionItem(
            subjectId = subjectId,
            title = title,
            coverUrl = coverUrl,
            totalEpisodes = totalEpisodes,
            type = type.value,
            epStatus = epStatus,
            isPendingUpload = isPendingUpload,
        )
}
