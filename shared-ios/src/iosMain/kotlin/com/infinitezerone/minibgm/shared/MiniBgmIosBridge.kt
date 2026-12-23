package com.infinitezerone.minibgm.shared

import com.infinitezerone.minibgm.core.ai.di.aiModule
import com.infinitezerone.minibgm.core.common.AppResult
import com.infinitezerone.minibgm.core.data.di.dataModule
import com.infinitezerone.minibgm.core.data.di.platformDataModule
import com.infinitezerone.minibgm.core.data.repository.AuthRepository
import com.infinitezerone.minibgm.core.data.repository.CollectionRepository
import com.infinitezerone.minibgm.core.data.repository.CommunityRepository
import com.infinitezerone.minibgm.core.data.repository.ScheduleRepository
import com.infinitezerone.minibgm.core.data.repository.SearchRepository
import com.infinitezerone.minibgm.core.data.repository.SettingsRepository
import com.infinitezerone.minibgm.core.data.repository.SubjectRepository
import com.infinitezerone.minibgm.shared.presentation.schedule.SharedScheduleViewModel
import com.infinitezerone.minibgm.shared.presentation.search.SharedSearchViewModel
import com.infinitezerone.minibgm.shared.presentation.subject.SharedSubjectDetailViewModel
import com.infinitezerone.minibgm.core.database.di.databaseModule
import com.infinitezerone.minibgm.core.datastore.di.datastoreModule
import com.infinitezerone.minibgm.core.model.CollectionType
import com.infinitezerone.minibgm.core.model.LocalCollectionRecord
import com.infinitezerone.minibgm.core.model.Subject
import com.infinitezerone.minibgm.core.network.BgmAuthConfig
import com.infinitezerone.minibgm.core.network.di.networkModule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import org.koin.core.Koin
import org.koin.core.context.startKoin

/** SwiftUI 侧登录态与当前账号信息模型。 */
data class IosAuthState(
    val isLoggedIn: Boolean,
    val userId: Long,
    val username: String,
    val nickname: String,
    val avatarUrl: String,
)

/** SwiftUI 侧 Outbox 同步结果摘要。 */
data class IosOutboxFlushResult(
    val migratedCount: Int,
    val uploadedCount: Int,
    val failedCount: Int,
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
 * MiniBgm iOS 无视频版共享业务入口（Koin 装配 + 纯 Repository Facade）。
 *
 * 所有业务读写均通过 `:core:data` Repository 完成（不直连 DAO）；
 * 借助 Kotlin 2.5 Swift Export 内置的 `KotlinCoroutineSupport`，所有 `suspend` 与 `Flow`
 * 直接桥接为 Swift 原生 `async throws` 与 `AsyncSequence`。
 */
object MiniBgmIosBridge {
    private var koin: Koin? = null
    private var configuredOAuthProxyUrl: String = ""

    fun start(
        userAgent: String = "MiniBgm-iOS/0.1.0",
        oauthProxyUrl: String = "",
    ) {
        if (koin != null) return
        val trimmedProxy = oauthProxyUrl.trim()
        configuredOAuthProxyUrl = trimmedProxy
        val app =
            startKoin {
                modules(
                    databaseModule,
                    datastoreModule,
                    networkModule(
                        enableNetworkLogging = false,
                        userAgent = userAgent,
                        authConfig = BgmAuthConfig(tokenProxyUrl = trimmedProxy),
                    ),
                    dataModule(),
                    platformDataModule,
                    aiModule(userAgent = userAgent),
                )
            }
        koin = app.koin
    }

    fun isOAuthConfigured(): Boolean = configuredOAuthProxyUrl.isNotBlank()

    private fun requireKoin(): Koin =
        koin ?: run {
            start()
            checkNotNull(koin) { "MiniBgmIosBridge Koin failed to initialize" }
        }

    fun createScheduleViewModel(): IosScheduleViewModel {
        val k = requireKoin()
        return IosScheduleViewModel(
            shared =
                SharedScheduleViewModel(
                    scheduleRepository = k.get<ScheduleRepository>(),
                    collectionRepository = k.get<CollectionRepository>(),
                    settingsRepository = k.get<SettingsRepository>(),
                    authRepository = k.get<AuthRepository>(),
                ),
        )
    }

    fun createSearchViewModel(): IosSearchViewModel {
        val k = requireKoin()
        return IosSearchViewModel(
            shared =
                SharedSearchViewModel(
                    searchRepository = k.get<SearchRepository>(),
                    collectionRepository = k.get<CollectionRepository>(),
                    authRepository = k.get<AuthRepository>(),
                    scheduleRepository = k.get<ScheduleRepository>(),
                ),
        )
    }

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

    fun createSubjectDetailViewModel(subjectId: Long): IosSubjectDetailViewModel {
        val k = requireKoin()
        return IosSubjectDetailViewModel(
            shared =
                SharedSubjectDetailViewModel(
                    subjectRepository = k.get<SubjectRepository>(),
                    subjectId = subjectId,
                    collectionRepository = k.get<CollectionRepository>(),
                    communityRepository = k.get<CommunityRepository>(),
                    authRepository = k.get<AuthRepository>(),
                    searchRepository = k.get<SearchRepository>(),
                ),
        )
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

    suspend fun flushPendingUploads(): IosOutboxFlushResult =
        when (val result = requireKoin().get<CollectionRepository>().flushPendingUploads()) {
            is AppResult.Success ->
                IosOutboxFlushResult(
                    migratedCount = result.data.migratedCount,
                    uploadedCount = result.data.uploadedCount,
                    failedCount = result.data.failedCount,
                )
            is AppResult.Error -> throw IllegalStateException(result.message, result.throwable)
            AppResult.Loading -> IosOutboxFlushResult(0, 0, 0)
        }

    // ── Bangumi 登录与账号管理（统一经 AuthRepository + Keychain） ──

    fun observeAuthState(): Flow<IosAuthState> {
        val auth = requireKoin().get<AuthRepository>()
        return combine(auth.isLoggedIn, auth.activeProfile) { loggedIn, profile ->
            IosAuthState(
                isLoggedIn = loggedIn,
                userId = profile?.id ?: 0L,
                username = profile?.username.orEmpty(),
                nickname = profile?.displayName.orEmpty(),
                avatarUrl = profile?.avatar?.bestAvatar.orEmpty(),
            )
        }
    }

    suspend fun beginOAuthLogin(): String =
        requireKoin().get<AuthRepository>().beginLogin()

    suspend fun completeOAuthLogin(
        code: String?,
        state: String?,
    ) {
        when (val result = requireKoin().get<AuthRepository>().completeLogin(code = code, state = state)) {
            is AppResult.Success -> Unit
            is AppResult.Error -> throw IllegalStateException(result.message, result.throwable)
            AppResult.Loading -> Unit
        }
    }

    suspend fun loginWithToken(token: String) {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) throw IllegalArgumentException("请输入个人访问令牌")
        when (val result = requireKoin().get<AuthRepository>().loginWithPersonalAccessToken(trimmed)) {
            is AppResult.Success -> Unit
            is AppResult.Error -> throw IllegalStateException(result.message, result.throwable)
            AppResult.Loading -> Unit
        }
    }

    suspend fun logout() {
        requireKoin().get<AuthRepository>().logout()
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
