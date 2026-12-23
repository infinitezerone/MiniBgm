package com.infinitezerone.minibgm.shared

import com.infinitezerone.minibgm.core.ai.di.aiModule
import com.infinitezerone.minibgm.core.common.AppResult
import com.infinitezerone.minibgm.core.data.di.dataModule
import com.infinitezerone.minibgm.core.data.di.platformDataModule
import com.infinitezerone.minibgm.core.data.repository.ScheduleRepository
import com.infinitezerone.minibgm.core.data.repository.SearchRepository
import com.infinitezerone.minibgm.core.data.repository.SubjectRepository
import com.infinitezerone.minibgm.core.database.di.databaseModule
import com.infinitezerone.minibgm.core.datastore.di.datastoreModule
import com.infinitezerone.minibgm.core.model.AirSchedule
import com.infinitezerone.minibgm.core.model.Subject
import com.infinitezerone.minibgm.core.network.di.networkModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.core.Koin
import org.koin.core.context.startKoin

/** SwiftUI 侧轻量排期条目模型（避免暴露 Kotlin 内部集合/默认值细节）。 */
data class IosScheduleItem(
    val bgmId: Long,
    val title: String,
    val coverUrl: String,
    val timeText: String,
    val nextEpisodeNumber: Int,
    val totalEpisodes: Int,
    val ratingScore: Double,
    val weekday: Int,
)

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

/**
 * MiniBgm iOS 无视频版共享业务入口（Koin + Repository Facade）。
 *
 * 所有回调统一派发回主线程，方便 SwiftUI 直接更新状态。
 */
object MiniBgmIosBridge {
    private var koin: Koin? = null
    private val scope: CoroutineScope = MainScope()

    fun start(userAgent: String = "MiniBgm-iOS/0.1.0") {
        if (koin != null) return
        val app =
            startKoin {
                modules(
                    databaseModule,
                    datastoreModule,
                    networkModule(
                        enableNetworkLogging = false,
                        userAgent = userAgent,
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

    fun refreshAndLoadSchedules(
        weekday: Int,
        onSuccess: (List<IosScheduleItem>) -> Unit,
        onError: (String) -> Unit,
    ) {
        scope.launch {
            val repo = requireKoin().get<ScheduleRepository>()
            val refreshResult = repo.refreshAllSchedules(force = false)
            if (refreshResult is AppResult.Error) {
                val cached = runCatching { repo.getSchedulesByWeekday(weekday).first() }.getOrDefault(emptyList())
                if (cached.isNotEmpty()) {
                    onSuccess(cached.map { it.toIosItem() })
                } else {
                    onError(refreshResult.message)
                }
                return@launch
            }
            runCatching { repo.getSchedulesByWeekday(weekday).first() }
                .onSuccess { list -> onSuccess(list.map { it.toIosItem() }) }
                .onFailure { err -> onError(err.message ?: "Load schedule failed") }
        }
    }

    fun loadSchedulesForWeekday(
        weekday: Int,
        onSuccess: (List<IosScheduleItem>) -> Unit,
        onError: (String) -> Unit,
    ) {
        scope.launch {
            val repo = requireKoin().get<ScheduleRepository>()
            runCatching { repo.getSchedulesByWeekday(weekday).first() }
                .onSuccess { list -> onSuccess(list.map { it.toIosItem() }) }
                .onFailure { err -> onError(err.message ?: "Load schedule failed") }
        }
    }

    fun searchSubjects(
        query: String,
        onSuccess: (List<IosSubjectSummary>) -> Unit,
        onError: (String) -> Unit,
    ) {
        scope.launch {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) {
                onSuccess(emptyList())
                return@launch
            }
            val repo = requireKoin().get<SearchRepository>()
            when (val result = repo.searchSubjects(query = trimmed, type = 2, limit = 20, offset = 0)) {
                is AppResult.Success -> onSuccess(result.data.list.map { it.toIosSummary() })
                is AppResult.Error -> onError(result.message)
                AppResult.Loading -> Unit
            }
        }
    }

    fun getSubjectDetail(
        subjectId: Long,
        onSuccess: (IosSubjectDetail) -> Unit,
        onError: (String) -> Unit,
    ) {
        scope.launch {
            val repo = requireKoin().get<SubjectRepository>()
            when (val result = repo.fetchSubjectDetail(subjectId)) {
                is AppResult.Success -> onSuccess(result.data.toIosDetail())
                is AppResult.Error -> onError(result.message)
                AppResult.Loading -> Unit
            }
        }
    }

    private fun AirSchedule.toIosItem(): IosScheduleItem =
        IosScheduleItem(
            bgmId = bgmId,
            title = displayName,
            coverUrl = coverUrl,
            timeText = timeCst.ifBlank { timeJst },
            nextEpisodeNumber = nextEpisodeNumber,
            totalEpisodes = totalEpisodes,
            ratingScore = ratingScore,
            weekday = weekday,
        )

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
}
