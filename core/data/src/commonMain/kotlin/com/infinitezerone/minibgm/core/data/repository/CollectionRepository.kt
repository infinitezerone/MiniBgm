package com.infinitezerone.minibgm.core.data.repository

import com.infinitezerone.minibgm.core.common.AppResult
import com.infinitezerone.minibgm.core.common.TimeUtils
import com.infinitezerone.minibgm.core.common.TokenProvider
import com.infinitezerone.minibgm.core.common.UserDataClearable
import com.infinitezerone.minibgm.core.common.runCatchingCancellable
import com.infinitezerone.minibgm.core.database.dao.UserCollectionDao
import com.infinitezerone.minibgm.core.database.entity.LOCAL_GUEST_USER_ID
import com.infinitezerone.minibgm.core.database.entity.SYNC_STATE_PENDING_UPLOAD
import com.infinitezerone.minibgm.core.database.entity.SYNC_STATE_SYNCED
import com.infinitezerone.minibgm.core.database.entity.UserCollectionEntity
import com.infinitezerone.minibgm.core.model.CollectionType
import com.infinitezerone.minibgm.core.model.LocalCollectionRecord
import com.infinitezerone.minibgm.core.model.UserCollection
import com.infinitezerone.minibgm.core.network.BangumiApiService
import com.infinitezerone.minibgm.core.network.BgmNetworkException
import com.infinitezerone.minibgm.core.network.toUserFriendlyMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock

interface CollectionRepository : UserDataClearable {
    /** 观察指定条目的收藏状态（响应式绑定当前活跃账号） */
    fun getCollectionStream(subjectId: Long): Flow<UserCollection?>

    /** 观察指定分类（想看/在看/看过等）的收藏列表 */
    fun getCollectionsByTypeStream(type: CollectionType): Flow<List<UserCollection>>

    /**
     * 观察追番足迹（本地「在看」聚合）：在看部数、累计追集、本月活跃部数与最近打卡时刻。
     * 响应式绑定当前活跃账号；未登录时发出 null。
     */
    fun observeTrackingFootprint(): Flow<TrackingFootprint?>

    /** 从远端拉取指定用户的收藏列表 */
    suspend fun fetchUserCollections(
        username: String,
        subjectType: Int = 2,
        type: CollectionType? = null,
        limit: Int = 30,
        offset: Int = 0,
    ): AppResult<List<UserCollection>>

    /** 从远端获取指定用户某分类的收藏总数 */
    suspend fun fetchCollectionCount(
        username: String,
        type: CollectionType,
    ): AppResult<Int>

    /**
     * 获取指定用户的全量收藏统计（五大分类汇总）。
     * [force] 为 true 时绕过内存缓存强制向远端同步。
     */
    suspend fun fetchCollectionCounts(
        username: String,
        force: Boolean = false,
    ): AppResult<Map<CollectionType, Int>>

    /** 从远端拉取指定条目的收藏详情并更新本地 Room 缓存。[force] 为 true 时绕过本地缓存直接请求网络 */
    suspend fun fetchCollection(
        subjectId: Long,
        force: Boolean = false,
    ): AppResult<UserCollection?>

    /** 更新条目收藏状态（想看/在看/看过、评分、简评等） */
    suspend fun updateCollectionStatus(
        subjectId: Long,
        type: CollectionType,
        rate: Int? = null,
        comment: String? = null,
        private: Boolean = false,
        epStatus: Int? = null,
        subjectType: Int = 0,
        tags: List<String>? = null,
    ): AppResult<Unit>

    /**
     * 更新单集观看进度（看过了 / 撤销）。
     * [episodeId] 为 null 时（如时间表待补清单仅有话数、无单集 ID），
     * 按话数从远端单集列表解析真实 ID 后打卡。
     */
    suspend fun updateEpisodeStatus(
        subjectId: Long,
        episodeId: Long?,
        isWatched: Boolean,
        epNumber: Int = 1,
    ): AppResult<Unit>

    /**
     * 批量更新单集观看进度至目标话数（看到此集）。
     * 将小于等于目标话数的单集批量标记为已看过（status = 2）。
     * [episodeIds] 为要更新的单集 ID 列表；若为空，内部尝试从远端单集列表解析。
     */
    suspend fun markEpisodesWatchedUpTo(
        subjectId: Long,
        epNumber: Int,
        episodeIds: List<Long> = emptyList(),
    ): AppResult<Unit>

    /**
     * 撤销/回退单集观看进度至指定状态。
     * 将受影响的单集状态置为 0（未看），并将条目的 epStatus 与 type 恢复为原状态。
     */
    suspend fun revertEpisodesWatched(
        subjectId: Long,
        targetEpStatus: Int,
        targetType: CollectionType?,
        undoneEpisodeIds: List<Long> = emptyList(),
    ): AppResult<Unit>

    /**
     * 登录会话建立后，把云端「在看」（动画类）收藏全量分页同步进本地 Room。
     * 时刻表「我追的」、待补更新、桌面小组件与开播提醒均消费本地收藏流，
     * 本地无数据即表现为「没有在追的番」，故会话建立时必须先执行本同步。
     */
    suspend fun syncWatchingCollections(force: Boolean = false): AppResult<Unit>

    /** 观察当前标记为囤番（待全剧终开刷）的条目 ID 集合 */
    fun getBingeSubjectIdsStream(): Flow<Set<Long>>

    /** 切换条目的囤番状态 */
    suspend fun toggleBingeSubject(subjectId: Long)

    // ── Local-first 免登录收藏 + Outbox（PENDING_UPLOAD） ──

    /** 观察本地追番/收藏列表（未登录时读取访客区，登录后读取活跃账号区） */
    fun observeLocalCollections(type: CollectionType): Flow<List<LocalCollectionRecord>> = flowOf(emptyList())

    /** 观察单条本地追番/收藏记录 */
    fun observeLocalCollection(subjectId: Long): Flow<LocalCollectionRecord?> = flowOf(null)

    /** 观察待上传（PENDING_UPLOAD）条目总数 */
    fun observePendingUploadCount(): Flow<Int> = flowOf(0)

    /** 写入或更新本地追番/收藏记录（标记 PENDING_UPLOAD，支持免登录与离线打卡） */
    suspend fun saveLocalCollection(
        subjectId: Long,
        title: String,
        coverUrl: String,
        totalEpisodes: Int,
        type: CollectionType,
        epStatus: Int,
    ) = Unit

    /** 删除指定条目的本地追番/收藏记录 */
    suspend fun removeLocalCollection(subjectId: Long) = Unit

    /**
     * 将访客区（`LOCAL_GUEST_USER_ID`）的待上传记录迁移至当前登录账号，
     * 并按 `localUpdatedAt` 顺序将所有 `PENDING_UPLOAD` 条目推送至远端：
     * - 成功：置回 `SYNC_STATE_SYNCED`；
     * - 失败：保留 `SYNC_STATE_PENDING_UPLOAD` 等待下次重试；
     * - 冲突：若登录账号侧已有更新的 `PENDING_UPLOAD` 记录，保留登录账号侧改动。
     */
    suspend fun flushPendingUploads(): AppResult<OutboxFlushResult> = AppResult.Success(OutboxFlushResult())
}

/** Outbox 批量上传结果摘要。 */
data class OutboxFlushResult(
    val migratedCount: Int = 0,
    val uploadedCount: Int = 0,
    val failedCount: Int = 0,
)

/**
 * 追番足迹：基于本地「在看」收藏的轻量聚合统计。
 * 本地表仅同步在看状态，统计口径均为「在看中」的数据；评分与长短评不在本地，不做分布统计。
 */
data class TrackingFootprint(
    val watchingCount: Int,
    val episodesWatched: Int,
    val monthActiveCount: Int,
    val lastActiveAtIso: String?,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal class CollectionRepositoryImpl(
    private val apiService: BangumiApiService,
    private val userCollectionDao: UserCollectionDao,
    private val tokenProvider: TokenProvider,
    private val userPreferences: com.infinitezerone.minibgm.core.datastore.UserPreferencesDataSource? = null,
) : CollectionRepository {
    private val syncWatchingMutex = Mutex()
    private var inMemoryLastSync: Long = 0L

    // 活跃用户由凭据库派生（token 存在才有会话）：偏好文件不参与登录判定，
    // 避免云备份恢复出的陈旧标记让未登录设备渲染「在追/待补」内容
    private val activeUserIdFlow: Flow<Long?> =
        tokenProvider.activeUserId.distinctUntilChanged()

    override fun getCollectionStream(subjectId: Long): Flow<UserCollection?> =
        activeUserIdFlow
            .flatMapLatest { userId ->
                if (userId == null) {
                    flowOf(null)
                } else {
                    userCollectionDao
                        .getCollectionBySubjectId(userId, subjectId)
                        .map { entity -> entity?.asExternalModel() }
                }
            }.distinctUntilChanged()

    override fun getCollectionsByTypeStream(type: CollectionType): Flow<List<UserCollection>> =
        activeUserIdFlow
            .flatMapLatest { userId ->
                if (userId == null) {
                    flowOf(emptyList())
                } else {
                    userCollectionDao
                        .getCollectionsByType(userId, type.value)
                        .map { list -> list.map { it.asExternalModel() } }
                }
            }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override fun observeTrackingFootprint(): Flow<TrackingFootprint?> =
        activeUserIdFlow
            .flatMapLatest { userId ->
                if (userId == null) {
                    flowOf(null)
                } else {
                    userCollectionDao
                        // 月份前缀在流构建时取值：跨月后随下次订阅/账号切换自然刷新
                        .observeWatchingFootprint(userId, TimeUtils.currentCstMonthPrefix())
                        .map { projection ->
                            TrackingFootprint(
                                watchingCount = projection.watchingCount,
                                episodesWatched = projection.episodesWatched,
                                monthActiveCount = projection.monthActiveCount,
                                lastActiveAtIso = projection.lastActiveAt,
                            )
                        }
                }
            }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override suspend fun fetchUserCollections(
        username: String,
        subjectType: Int,
        type: CollectionType?,
        limit: Int,
        offset: Int,
    ): AppResult<List<UserCollection>> =
        withContext(Dispatchers.Default) {
            try {
                val response =
                    apiService.getUserCollections(
                        username = username,
                        subjectType = subjectType,
                        type = type?.value,
                        limit = limit,
                        offset = offset,
                    )
                AppResult.Success(response.data)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppResult.Error(e, e.toUserFriendlyMessage("获取用户收藏"))
            }
        }

    override suspend fun fetchCollectionCount(
        username: String,
        type: CollectionType,
    ): AppResult<Int> =
        withContext(Dispatchers.Default) {
            try {
                val response =
                    apiService.getUserCollections(
                        username = username,
                        subjectType = 0,
                        type = type.value,
                        limit = 1,
                        offset = 0,
                    )
                AppResult.Success(response.total)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppResult.Error(e, e.toUserFriendlyMessage("获取收藏总数"))
            }
        }

    private val countsMutex = Mutex()
    private val collectionCountsCache = mutableMapOf<String, CachedCounts>()

    private suspend fun clearCountsCache() {
        countsMutex.withLock { collectionCountsCache.clear() }
    }

    private data class CachedCounts(
        val counts: Map<CollectionType, Int>,
        val timestamp: Long,
    )

    override suspend fun fetchCollectionCounts(
        username: String,
        force: Boolean,
    ): AppResult<Map<CollectionType, Int>> =
        withContext(Dispatchers.Default) {
            try {
                val now = TimeUtils.nowEpochMillis()
                val cached = countsMutex.withLock { collectionCountsCache[username] }
                if (!force && cached != null && (now - cached.timestamp) < CACHE_TTL_MILLIS) {
                    AppResult.Success(cached.counts)
                } else {
                    val stats = apiService.getUserCollectionStats(username)
                    val counts = mutableMapOf<CollectionType, Int>()
                    for (group in stats) {
                        for (entry in group.collects) {
                            val type = CollectionType.fromValue(entry.status.id)
                            counts[type] = (counts[type] ?: 0) + entry.count
                        }
                    }
                    // 确保五大分类键值完整存在（无条目的分类置 0）
                    CollectionType.entries.forEach { type ->
                        if (type !in counts) counts[type] = 0
                    }
                    val resultMap = counts.toMap()
                    countsMutex.withLock {
                        collectionCountsCache[username] = CachedCounts(resultMap, now)
                    }
                    AppResult.Success(resultMap)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppResult.Error(e, e.toUserFriendlyMessage("获取收藏统计"))
            }
        }

    override suspend fun fetchCollection(
        subjectId: Long,
        force: Boolean,
    ): AppResult<UserCollection?> {
        val activeUid = tokenProvider.activeUserId.first() ?: return AppResult.Success(null)
        if (!force) {
            val local = userCollectionDao.getCollectionBySubjectId(activeUid, subjectId).firstOrNull()
            if (local != null) {
                return AppResult.Success(local.asExternalModel())
            }
        }
        return try {
            val collection = apiService.getCollection(activeUid.toString(), subjectId)
            if (collection != null) {
                userCollectionDao.insertCollection(collection.asEntity(activeUid))
            }
            AppResult.Success(collection)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            val fallback = userCollectionDao.getCollectionBySubjectId(activeUid, subjectId).firstOrNull()
            if (fallback != null) {
                AppResult.Success(fallback.asExternalModel())
            } else {
                AppResult.Error(e, e.toUserFriendlyMessage("获取收藏状态"))
            }
        }
    }

    override suspend fun updateCollectionStatus(
        subjectId: Long,
        type: CollectionType,
        rate: Int?,
        comment: String?,
        private: Boolean,
        epStatus: Int?,
        subjectType: Int,
        tags: List<String>?,
    ): AppResult<Unit> =
        withContext(NonCancellable) {
            val activeUid = tokenProvider.activeUserId.first()
            if (activeUid == null) return@withContext AppResult.Error(IllegalStateException("未登录账号，无法更新收藏"))

            // 1. 本地历史快照（绑定不可变的当前 activeUid）
            val localPrevious = userCollectionDao.getCollectionBySubjectId(activeUid, subjectId).firstOrNull()
            val resolvedSubjectType = if (subjectType > 0) subjectType else (localPrevious?.subjectType ?: 2)

            // 2. 本地优先：立即乐观写入 Room，全应用零延迟响应
            val optimisticEntity =
                UserCollectionEntity(
                    userId = activeUid,
                    subjectId = subjectId,
                    subjectType = resolvedSubjectType,
                    type = type.value,
                    epStatus = epStatus ?: (localPrevious?.epStatus ?: 0),
                    updatedAt = TimeUtils.isoUtcFromEpochMillis(TimeUtils.nowEpochMillis()),
                )
            userCollectionDao.insertCollection(optimisticEntity)

            // 3. 远端同步与失败回滚
            try {
                apiService.updateCollection(
                    subjectId = subjectId,
                    type = type.value,
                    rate = rate,
                    comment = comment,
                    private = private,
                    epStatus = epStatus,
                    tags = tags,
                )
                clearCountsCache()
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                rollbackRoom(activeUid, subjectId, localPrevious)
                throw e
            } catch (e: Throwable) {
                rollbackRoom(activeUid, subjectId, localPrevious)
                AppResult.Error(e, e.toUserFriendlyMessage("更新收藏状态"))
            }
        }

    override suspend fun updateEpisodeStatus(
        subjectId: Long,
        episodeId: Long?,
        isWatched: Boolean,
        epNumber: Int,
    ): AppResult<Unit> =
        withContext(NonCancellable) {
            val activeUid = tokenProvider.activeUserId.first()
            if (activeUid == null) return@withContext AppResult.Error(IllegalStateException("请先在「我的」页面登录 Bangumi 账号"))

            // 1. 本地历史快照（绑定不可变的当前 activeUid；若本地尚未缓存则降级查远端一次，防止覆盖历史进度）
            val localPrevious = getOrFetchPreviousCollection(activeUid, subjectId)

            // 2. 本地优先：计算乐观状态并立即写入 Room，全应用零延迟响应
            val optimisticType = computeTargetType(localPrevious?.type ?: 0, isWatched)
            val optimisticEpStatus = computeTargetEpStatus(localPrevious?.epStatus ?: 0, epNumber, isWatched)
            val subjectType = localPrevious?.subjectType ?: 2

            saveOptimisticCollection(activeUid, subjectId, subjectType, optimisticType, optimisticEpStatus)

            try {
                // 3. 远端单集 ID 解析（若入参缺失）
                val resolvedEpisodeId =
                    if (episodeId == null || episodeId <= 0L) {
                        resolveEpisodeId(subjectId, epNumber) ?: run {
                            rollbackRoom(activeUid, subjectId, localPrevious)
                            return@withContext AppResult.Error(
                                IllegalStateException("未找到第 $epNumber 话的单集，无法打卡"),
                            )
                        }
                    } else {
                        episodeId
                    }

                // 4. 远端打卡（消除多余 GET，支持 404 自愈）
                val previousType = localPrevious?.type ?: 0
                val isInCollection = previousType > 0 && (!isWatched || previousType != CollectionType.WISH.value)
                checkInWithSelfHealing(
                    subjectId = subjectId,
                    episodeId = resolvedEpisodeId,
                    isWatched = isWatched,
                    targetType = optimisticType,
                    isInCollection = isInCollection,
                )

                // 5. 远端打卡成功后，写入最终对齐状态
                saveOptimisticCollection(activeUid, subjectId, subjectType, optimisticType, optimisticEpStatus)
                clearCountsCache()
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                rollbackRoom(activeUid, subjectId, localPrevious)
                throw e
            } catch (e: Throwable) {
                rollbackRoom(activeUid, subjectId, localPrevious)
                AppResult.Error(e, e.toUserFriendlyMessage("打卡"))
            }
        }

    override suspend fun markEpisodesWatchedUpTo(
        subjectId: Long,
        epNumber: Int,
        episodeIds: List<Long>,
    ): AppResult<Unit> =
        withContext(NonCancellable) {
            val activeUid = tokenProvider.activeUserId.first()
            if (activeUid == null) return@withContext AppResult.Error(IllegalStateException("请先在「我的」页面登录 Bangumi 账号"))

            // 1. 本地历史快照（绑定不可变的当前 activeUid；若本地尚未缓存则降级查远端一次，防止覆盖历史进度）
            val localPrevious = getOrFetchPreviousCollection(activeUid, subjectId)

            // 2. 本地优先：计算乐观状态并立即写入 Room，全应用零延迟响应
            val optimisticType = computeTargetType(localPrevious?.type ?: 0, isWatched = true)
            val optimisticEpStatus = maxOf(localPrevious?.epStatus ?: 0, epNumber)
            val subjectType = localPrevious?.subjectType ?: 2

            saveOptimisticCollection(activeUid, subjectId, subjectType, optimisticType, optimisticEpStatus)

            try {
                // 3. 解析需要打卡的单集 ID 列表
                val targetEpisodeIds = resolveBatchEpisodeIds(subjectId, epNumber, episodeIds)

                // 4. 远端批量打卡（支持自愈：条目未收录时先加入在看）
                executeBatchCheckIn(subjectId, targetEpisodeIds, optimisticType, localPrevious?.type ?: 0)

                // 5. 远端打卡成功后，写入最终对齐状态
                saveOptimisticCollection(activeUid, subjectId, subjectType, optimisticType, optimisticEpStatus)
                clearCountsCache()
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                rollbackRoom(activeUid, subjectId, localPrevious)
                throw e
            } catch (e: Throwable) {
                rollbackRoom(activeUid, subjectId, localPrevious)
                AppResult.Error(e, e.toUserFriendlyMessage("批量打卡"))
            }
        }

    override suspend fun revertEpisodesWatched(
        subjectId: Long,
        targetEpStatus: Int,
        targetType: CollectionType?,
        undoneEpisodeIds: List<Long>,
    ): AppResult<Unit> =
        withContext(NonCancellable) {
            val activeUid = tokenProvider.activeUserId.first()
            if (activeUid == null) return@withContext AppResult.Error(IllegalStateException("请先在「我的」页面登录 Bangumi 账号"))

            val localPrevious = getOrFetchPreviousCollection(activeUid, subjectId)
            val subjectType = localPrevious?.subjectType ?: 2

            if (targetType == null) {
                userCollectionDao.deleteBySubjectId(activeUid, subjectId)
            } else {
                saveOptimisticCollection(activeUid, subjectId, subjectType, targetType.value, targetEpStatus)
            }

            try {
                if (undoneEpisodeIds.isNotEmpty()) {
                    apiService.updateEpisodesStatus(
                        subjectId = subjectId,
                        episodeIds = undoneEpisodeIds,
                        type = 0,
                    )
                }
                if (targetType != null) {
                    apiService.updateCollection(
                        subjectId = subjectId,
                        type = targetType.value,
                        epStatus = targetEpStatus,
                    )
                }
                clearCountsCache()
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                rollbackRoom(activeUid, subjectId, localPrevious)
                throw e
            } catch (e: Throwable) {
                rollbackRoom(activeUid, subjectId, localPrevious)
                AppResult.Error(e, e.toUserFriendlyMessage("撤销打卡"))
            }
        }

    private suspend fun getOrFetchPreviousCollection(
        userId: Long,
        subjectId: Long,
    ): UserCollectionEntity? {
        var local = userCollectionDao.getCollectionBySubjectId(userId, subjectId).firstOrNull()
        if (local == null) {
            val remote = runCatching { apiService.getCollection(userId.toString(), subjectId) }.getOrNull()
            if (remote != null) {
                val entity = remote.asEntity(userId)
                userCollectionDao.insertCollection(entity)
                local = entity
            }
        }
        return local
    }

    private suspend fun saveOptimisticCollection(
        userId: Long,
        subjectId: Long,
        subjectType: Int,
        type: Int,
        epStatus: Int,
    ) {
        userCollectionDao.insertCollection(
            UserCollectionEntity(
                userId = userId,
                subjectId = subjectId,
                subjectType = subjectType,
                type = type,
                epStatus = epStatus,
                updatedAt = TimeUtils.isoUtcFromEpochMillis(TimeUtils.nowEpochMillis()),
            ),
        )
    }

    private suspend fun resolveBatchEpisodeIds(
        subjectId: Long,
        epNumber: Int,
        providedIds: List<Long>,
    ): List<Long> {
        if (providedIds.isNotEmpty()) return providedIds
        val episodes = apiService.getEpisodes(subjectId).data
        return episodes
            .filter { it.type == 0 && ((it.ep.toInt() in 1..epNumber) || (it.sort.toInt() in 1..epNumber)) }
            .map { it.id }
    }

    private suspend fun executeBatchCheckIn(
        subjectId: Long,
        targetEpisodeIds: List<Long>,
        optimisticType: Int,
        previousType: Int,
    ) {
        val isInCollection = previousType > 0 && previousType != CollectionType.WISH.value
        if (!isInCollection) {
            try {
                apiService.updateCollection(subjectId, optimisticType)
            } catch (_: Exception) {
                // 忽略创建在看失败，后续单集打卡如报 404 将在 catch 中触发自愈
            }
        }

        if (targetEpisodeIds.isNotEmpty()) {
            try {
                apiService.updateEpisodesStatus(
                    subjectId = subjectId,
                    episodeIds = targetEpisodeIds,
                    type = 2,
                )
            } catch (e: BgmNetworkException.NotFound) {
                apiService.updateCollection(subjectId, optimisticType)
                apiService.updateEpisodesStatus(
                    subjectId = subjectId,
                    episodeIds = targetEpisodeIds,
                    type = 2,
                )
            }
        }
    }

    private fun computeTargetType(
        existingType: Int,
        isWatched: Boolean,
    ): Int =
        if (isWatched && (existingType == 0 || existingType == CollectionType.WISH.value)) {
            CollectionType.DOING.value
        } else if (existingType > 0) {
            existingType
        } else {
            CollectionType.DOING.value
        }

    private fun computeTargetEpStatus(
        currentEpStatus: Int,
        epNumber: Int,
        isWatched: Boolean,
    ): Int =
        if (isWatched) {
            maxOf(currentEpStatus, epNumber)
        } else {
            if (epNumber >= currentEpStatus) maxOf(0, epNumber - 1) else currentEpStatus
        }

    private suspend fun rollbackRoom(
        userId: Long,
        subjectId: Long,
        snapshot: UserCollectionEntity?,
    ) {
        if (snapshot != null) {
            userCollectionDao.insertCollection(snapshot)
        } else {
            userCollectionDao.deleteBySubjectId(userId, subjectId)
        }
    }

    private suspend fun resolveEpisodeId(
        subjectId: Long,
        epNumber: Int,
    ): Long? {
        val episodes = apiService.getEpisodes(subjectId).data
        return episodes.firstOrNull { it.ep.toInt() == epNumber }?.id
            ?: episodes.firstOrNull { it.sort.toInt() == epNumber }?.id
    }

    /**
     * 执行远端打卡：
     * 若条目已在收藏中，直接发送单集打卡；若遇云端 404（多端删除或未同步），自动触发自愈先加入在看再重试打卡。
     * 若条目未在收藏中或仅为想看，先确保远端创建在看收藏，再执行打卡。
     */
    private suspend fun checkInWithSelfHealing(
        subjectId: Long,
        episodeId: Long,
        isWatched: Boolean,
        targetType: Int,
        isInCollection: Boolean,
    ) {
        val checkInType = if (isWatched) 2 else 0
        if (isInCollection) {
            try {
                apiService.updateEpisodeStatus(subjectId, episodeId, checkInType)
            } catch (e: BgmNetworkException.NotFound) {
                // 自愈：条目在云端未收录，先加入在看再重试打卡
                apiService.updateCollection(subjectId, targetType)
                apiService.updateEpisodeStatus(subjectId, episodeId, checkInType)
            }
        } else {
            // 本地无记录或原本仅为想看：先确保远端创建在看收藏，再执行单集打卡
            apiService.updateCollection(subjectId, targetType)
            apiService.updateEpisodeStatus(subjectId, episodeId, checkInType)
        }
    }

    override suspend fun syncWatchingCollections(force: Boolean): AppResult<Unit> =
        syncWatchingMutex.withLock {
            try {
                val activeUid =
                    tokenProvider.activeUserId.first()
                        ?: return AppResult.Error(IllegalStateException("未登录账号，无法同步收藏"))

                if (!force) {
                    val lastSync =
                        userPreferences?.userPreferences?.firstOrNull()?.collectionsLastSyncTimestamp
                            ?: inMemoryLastSync
                    val now = TimeUtils.nowEpochMillis()
                    // 1. 冷却期保护：短时间内（5分钟）刚刚尝试过同步，避免网络波动引发死循环重试风暴
                    if (inMemoryLastSync > 0 && (now - inMemoryLastSync < RETRY_COOL_DOWN_MILLIS)) {
                        return AppResult.Success(Unit)
                    }
                    // 2. 正常 6 小时节流：若存在有效历史同步记录且在 6 小时内，直接命中节流。
                    //    但本地收藏表为空时（清库/清缓存后 DataStore 时间戳还在）必须放行，
                    //    否则界面会一直停在空收藏。
                    val hasLocalCollections =
                        runCatchingCancellable { userCollectionDao.countCollections() > 0 }.getOrDefault(false)
                    if (hasLocalCollections && lastSync > 0 && (now - lastSync < COLLECTIONS_SYNC_THROTTLE_MILLIS)) {
                        return AppResult.Success(Unit)
                    }
                }

                val pageSize = 50
                // 防御服务端 total 异常：最多 20 页（1000 条）封顶
                val maxPages = 20
                var offset = 0
                var total = Int.MAX_VALUE
                var pages = 0
                val allDoingCollections = mutableListOf<UserCollectionEntity>()
                while (offset < total && pages < maxPages) {
                    val page =
                        apiService.getUserCollections(
                            username = activeUid.toString(),
                            // 时刻表/待补/提醒的消费面只有动画条目，无需同步全类型
                            subjectType = 2,
                            type = CollectionType.DOING.value,
                            limit = pageSize,
                            offset = offset,
                        )
                    total = page.total
                    allDoingCollections.addAll(page.data.map { it.asEntity(activeUid) })
                    offset += pageSize
                    pages++
                }
                // 全部页面拉取成功后，单事务整体替换本地 DOING 列表，彻底消除已弃番/已看过的陈旧脏数据
                userCollectionDao.replaceCollectionsByType(
                    userId = activeUid,
                    type = CollectionType.DOING.value,
                    collections = allDoingCollections,
                )
                val now = TimeUtils.nowEpochMillis()
                inMemoryLastSync = now
                userPreferences?.setCollectionsLastSyncTimestamp(now)
                AppResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                inMemoryLastSync = TimeUtils.nowEpochMillis()
                AppResult.Error(e, e.toUserFriendlyMessage("同步在看收藏"))
            }
        }

    override suspend fun clearUserData(userId: Long) =
        withContext(NonCancellable) {
            clearCountsCache()
            userCollectionDao.clearByUserId(userId)
        }

    override suspend fun clearAllUserData() =
        withContext(NonCancellable) {
            clearCountsCache()
            userCollectionDao.clearAll()
        }

    override fun getBingeSubjectIdsStream(): Flow<Set<Long>> =
        userPreferences?.userPreferences?.map { it.bingeSubjectIds } ?: flowOf(emptySet())

    override suspend fun toggleBingeSubject(subjectId: Long) {
        userPreferences?.toggleBingeSubject(subjectId)
    }

    override fun observeLocalCollections(type: CollectionType): Flow<List<LocalCollectionRecord>> =
        activeUserIdFlow
            .flatMapLatest { userId ->
                val targetUserId = userId ?: LOCAL_GUEST_USER_ID
                userCollectionDao
                    .getCollectionsByType(targetUserId, type.value)
                    .map { list -> list.map { it.asLocalRecord() } }
            }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override fun observeLocalCollection(subjectId: Long): Flow<LocalCollectionRecord?> =
        activeUserIdFlow
            .flatMapLatest { userId ->
                val targetUserId = userId ?: LOCAL_GUEST_USER_ID
                userCollectionDao
                    .getCollectionBySubjectId(targetUserId, subjectId)
                    .map { it?.asLocalRecord() }
            }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override fun observePendingUploadCount(): Flow<Int> =
        activeUserIdFlow
            .flatMapLatest { userId ->
                val targetUserId = userId ?: LOCAL_GUEST_USER_ID
                userCollectionDao
                    .observePendingUploadCollections(targetUserId)
                    .map { it.size }
            }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override suspend fun saveLocalCollection(
        subjectId: Long,
        title: String,
        coverUrl: String,
        totalEpisodes: Int,
        type: CollectionType,
        epStatus: Int,
    ) {
        val targetUserId = activeUserIdFlow.first() ?: LOCAL_GUEST_USER_ID
        val nowMillis = Clock.System.now().toEpochMilliseconds()
        val clampedEp =
            if (totalEpisodes > 0) epStatus.coerceIn(0, totalEpisodes) else epStatus.coerceAtLeast(0)
        val entity =
            UserCollectionEntity(
                userId = targetUserId,
                subjectId = subjectId,
                subjectType = 2,
                type = type.value,
                epStatus = clampedEp,
                updatedAt = TimeUtils.isoUtcFromEpochMillis(nowMillis),
                syncState = SYNC_STATE_PENDING_UPLOAD,
                localUpdatedAt = nowMillis,
                title = title,
                coverUrl = coverUrl,
                totalEpisodes = totalEpisodes,
            )
        userCollectionDao.insertCollection(entity)
    }

    override suspend fun removeLocalCollection(subjectId: Long) {
        val targetUserId = activeUserIdFlow.first() ?: LOCAL_GUEST_USER_ID
        userCollectionDao.deleteBySubjectId(targetUserId, subjectId)
    }

    override suspend fun flushPendingUploads(): AppResult<OutboxFlushResult> =
        withContext(NonCancellable) {
            val activeUid =
                tokenProvider.activeUserId.first()
                    ?: return@withContext AppResult.Error(IllegalStateException("请先登录 Bangumi 账号"))

            var migratedCount = 0
            val guestPending = userCollectionDao.observePendingUploadCollections(LOCAL_GUEST_USER_ID).first()
            for (guestItem in guestPending) {
                val existing = userCollectionDao.getCollectionBySubjectId(activeUid, guestItem.subjectId).first()
                val shouldOverwrite =
                    existing == null ||
                        existing.syncState != SYNC_STATE_PENDING_UPLOAD ||
                        guestItem.localUpdatedAt >= existing.localUpdatedAt
                if (shouldOverwrite) {
                    userCollectionDao.insertCollection(
                        guestItem.copy(
                            userId = activeUid,
                            syncState = SYNC_STATE_PENDING_UPLOAD,
                        ),
                    )
                }
                userCollectionDao.deleteBySubjectId(LOCAL_GUEST_USER_ID, guestItem.subjectId)
                migratedCount++
            }

            var uploadedCount = 0
            var failedCount = 0
            val pending = userCollectionDao.observePendingUploadCollections(activeUid).first()
            for (item in pending) {
                try {
                    apiService.updateCollection(
                        subjectId = item.subjectId,
                        type = item.type,
                        epStatus = item.epStatus,
                    )
                    userCollectionDao.insertCollection(item.copy(syncState = SYNC_STATE_SYNCED))
                    uploadedCount++
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    failedCount++
                }
            }

            if (uploadedCount > 0) {
                clearCountsCache()
            }

            AppResult.Success(
                OutboxFlushResult(
                    migratedCount = migratedCount,
                    uploadedCount = uploadedCount,
                    failedCount = failedCount,
                ),
            )
        }

    private companion object {
        const val COLLECTIONS_SYNC_THROTTLE_MILLIS = 6L * 60L * 60L * 1000L // 6 小时节流
        const val RETRY_COOL_DOWN_MILLIS = 5L * 60L * 1000L // 5 分钟重试冷却期
        const val CACHE_TTL_MILLIS = 10 * 60 * 1000L // 10 分钟缓存有效期
    }
}

fun UserCollectionEntity.asExternalModel(): UserCollection =
    UserCollection(
        userId = userId,
        subjectId = subjectId,
        subjectType = subjectType,
        rate = 0,
        type = type,
        comment = "",
        epStatus = epStatus,
        volStatus = 0,
        updatedAt = updatedAt,
    )

fun UserCollection.asEntity(userId: Long): UserCollectionEntity =
    UserCollectionEntity(
        userId = userId,
        subjectId = subjectId,
        subjectType = subjectType,
        type = type,
        epStatus = epStatus,
        updatedAt = updatedAt,
    )

fun UserCollectionEntity.asLocalRecord(): LocalCollectionRecord =
    LocalCollectionRecord(
        subjectId = subjectId,
        title = title.ifBlank { "条目 #$subjectId" },
        coverUrl = coverUrl,
        totalEpisodes = totalEpisodes,
        type = CollectionType.fromValue(type),
        epStatus = epStatus,
        isPendingUpload = syncState == SYNC_STATE_PENDING_UPLOAD,
        localUpdatedAt = localUpdatedAt,
    )
