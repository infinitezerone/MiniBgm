package com.infinitezerone.minibgm.shared

import com.infinitezerone.minibgm.core.ai.di.aiModule
import com.infinitezerone.minibgm.core.common.AppResult
import com.infinitezerone.minibgm.core.common.TimeUtils
import com.infinitezerone.minibgm.core.common.TokenProvider
import com.infinitezerone.minibgm.core.data.di.dataModule
import com.infinitezerone.minibgm.core.data.di.platformDataModule
import com.infinitezerone.minibgm.core.data.repository.ScheduleRepository
import com.infinitezerone.minibgm.core.data.repository.SearchRepository
import com.infinitezerone.minibgm.core.data.repository.SubjectRepository
import com.infinitezerone.minibgm.core.database.dao.UserCollectionDao
import com.infinitezerone.minibgm.core.database.di.databaseModule
import com.infinitezerone.minibgm.core.database.entity.LOCAL_GUEST_USER_ID
import com.infinitezerone.minibgm.core.database.entity.SYNC_STATE_PENDING_UPLOAD
import com.infinitezerone.minibgm.core.database.entity.UserCollectionEntity
import com.infinitezerone.minibgm.core.datastore.di.datastoreModule
import com.infinitezerone.minibgm.core.model.AirSchedule
import com.infinitezerone.minibgm.core.model.Subject
import com.infinitezerone.minibgm.core.network.di.networkModule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.koin.core.Koin
import org.koin.core.context.startKoin
import kotlin.time.Clock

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
 * MiniBgm iOS 无视频版共享业务入口（Koin + Kotlin 2.5 Swift Export 协程 API）。
 *
 * 借助 Swift Export 内置的 `KotlinCoroutineSupport`，所有 `suspend` 与 `Flow` 直接桥接为
 * Swift 原生 `async throws` 与 `AsyncSequence`。
 */
object MiniBgmIosBridge {
    private var koin: Koin? = null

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

    private suspend fun activeOrGuestUserId(): Long =
        requireKoin().get<TokenProvider>().activeUserId.first() ?: LOCAL_GUEST_USER_ID

    fun observeSchedulesForWeekday(weekday: Int): Flow<List<IosScheduleItem>> =
        requireKoin()
            .get<ScheduleRepository>()
            .getSchedulesByWeekday(weekday)
            .map { list -> list.map { it.toIosItem() } }

    suspend fun refreshAndLoadSchedules(weekday: Int): List<IosScheduleItem> {
        val repo = requireKoin().get<ScheduleRepository>()
        val refreshResult = repo.refreshAllSchedules(force = false)
        if (refreshResult is AppResult.Error) {
            val cached = runCatching { repo.getSchedulesByWeekday(weekday).first() }.getOrDefault(emptyList())
            if (cached.isNotEmpty()) {
                return cached.map { it.toIosItem() }
            }
            throw IllegalStateException(refreshResult.message, refreshResult.throwable)
        }
        return repo.getSchedulesByWeekday(weekday).first().map { it.toIosItem() }
    }

    suspend fun loadSchedulesForWeekday(weekday: Int): List<IosScheduleItem> =
        requireKoin()
            .get<ScheduleRepository>()
            .getSchedulesByWeekday(weekday)
            .first()
            .map { it.toIosItem() }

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

    // ── Local-first 免登录收藏 + Outbox（PENDING_UPLOAD） ──

    fun observeCollections(type: Int): Flow<List<IosCollectionItem>> =
        requireKoin()
            .get<UserCollectionDao>()
            .getCollectionsByType(LOCAL_GUEST_USER_ID, type)
            .map { list -> list.map { it.toIosCollectionItem() } }

    fun observeCollection(subjectId: Long): Flow<IosCollectionItem?> =
        requireKoin()
            .get<UserCollectionDao>()
            .getCollectionBySubjectId(LOCAL_GUEST_USER_ID, subjectId)
            .map { it?.toIosCollectionItem() }

    fun observePendingUploadCount(): Flow<Int> =
        requireKoin()
            .get<UserCollectionDao>()
            .observePendingUploadCollections(LOCAL_GUEST_USER_ID)
            .map { it.size }

    suspend fun saveLocalCollection(
        subjectId: Long,
        title: String,
        coverUrl: String,
        totalEpisodes: Int,
        type: Int,
        epStatus: Int,
    ) {
        val userId = activeOrGuestUserId()
        val nowMillis = Clock.System.now().toEpochMilliseconds()
        val clampedEp =
            if (totalEpisodes > 0) epStatus.coerceIn(0, totalEpisodes) else epStatus.coerceAtLeast(0)
        val entity =
            UserCollectionEntity(
                userId = userId,
                subjectId = subjectId,
                subjectType = 2,
                type = type,
                epStatus = clampedEp,
                updatedAt = TimeUtils.isoUtcFromEpochMillis(nowMillis),
                syncState = SYNC_STATE_PENDING_UPLOAD,
                localUpdatedAt = nowMillis,
                title = title,
                coverUrl = coverUrl,
                totalEpisodes = totalEpisodes,
            )
        requireKoin().get<UserCollectionDao>().insertCollection(entity)
    }

    suspend fun removeLocalCollection(subjectId: Long) {
        val userId = activeOrGuestUserId()
        requireKoin().get<UserCollectionDao>().deleteBySubjectId(userId, subjectId)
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

    private fun UserCollectionEntity.toIosCollectionItem(): IosCollectionItem =
        IosCollectionItem(
            subjectId = subjectId,
            title = title.ifBlank { "条目 #$subjectId" },
            coverUrl = coverUrl,
            totalEpisodes = totalEpisodes,
            type = type,
            epStatus = epStatus,
            isPendingUpload = syncState == SYNC_STATE_PENDING_UPLOAD,
        )
}
