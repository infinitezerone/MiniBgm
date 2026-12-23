package com.infinitezerone.minibgm.core.database.entity

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

@Entity(
    tableName = "air_schedules",
    indices = [
        Index(value = ["weekday", "sortMinutes", "ratingScore"]),
    ],
)
/**
 * 时刻表条目持久化实体，与 [com.infinitezerone.minibgm.core.model.AirSchedule] 一一对应，同样承载三重语义：
 * 1. **时刻表条目**：封面 / 中日双标题 / 评分 / 排序键（[weekday]、[sortMinutes]、[timeCst]、[timeJst]）等展示信息；
 * 2. **下一话仲裁结果**：[nextEpisode]、[nextEpisodeAtUtc]、[nextEpisodeKind] 三元组——
 *    由多来源播出事件仲裁回写（可信度 actual / scheduled / predicted），是"下一话"的唯一真值；
 * 3. **来源与占位**：[source] 区分 official / bgm_data / anilist_unmapped，其中 anilist_unmapped
 *    为未映射到 bgmId 的占位条目（仅时刻表展示，不可进详情/追番/播放）。
 */
data class AirScheduleEntity(
    @PrimaryKey val bgmId: Long,
    val title: String,
    val titleCn: String,
    val coverUrl: String,
    val ratingScore: Double,
    val airDate: String = "",
    val beginAtUtc: String? = null,
    val sortMinutes: Int = UNKNOWN_SORT_MINUTES,
    val weekday: Int,
    val timeCst: String,
    val timeJst: String,
    val sitesJson: String,
    /** bangumi-data sites 映射出的 AniList 条目 ID（逐话播出事件来源） */
    val anilistId: Long? = null,
    /** bangumi-data 的周期播出规则（ISO 8601 重复区间），用于推算预计事件 */
    val broadcastRule: String = "",
    /** 官方话数（用于封顶预计集数） */
    val totalEpisodes: Int = 0,
    /** 条目来源：official（官方日历）/ bgm_data（网播番合并插入），官方刷新只清理 official 来源 */
    val source: String = SOURCE_OFFICIAL,
    /** 仲裁后的下一话集数（0 表示未知） */
    val nextEpisode: Int = 0,
    /** 下一话播出时刻（UTC ISO-8601），空串表示未知 */
    val nextEpisodeAtUtc: String = "",
    /** 下一话时刻可信度（actual / scheduled / predicted），空串表示未知 */
    val nextEpisodeKind: String = "",
) {
    /** 向后兼容属性：若有带具体时间的 UTC 则优先返回，否则退化为裸日期 */
    val beginUtc: String
        get() = beginAtUtc ?: airDate

    companion object {
        const val SOURCE_OFFICIAL = "official"
        const val SOURCE_BGM_DATA = "bgm_data"

        /** AniList 已发现但未能映射到 bgmId 的占位条目（仅时刻表展示） */
        const val SOURCE_ANILIST_UNMAPPED = "anilist_unmapped"
        const val UNKNOWN_SORT_MINUTES = 9999
    }
}

/**
 * 逐话播出事件流：时刻表排期的第一手事实。
 * 主键为 (subjectId, episode, source)，同一来源在同一话只保留最新一条事件记录。
 */
@Entity(
    tableName = "air_events",
    primaryKeys = ["subjectId", "episode", "source"],
    indices = [
        Index(value = ["kind", "airAtUtc"]),
        Index(value = ["airAtUtc"]),
    ],
)
data class AirEventEntity(
    val subjectId: Long,
    val episode: Int,
    /** UTC ISO-8601 时刻 */
    val airAtUtc: String,
    val kind: String,
    val source: String,
)

/**
 * 用户追番状态与进度索引表：
 * 仅用于时刻表「我追的」过滤、桌面小组件、开播提醒以及打卡时的本地秒级响应。
 * 个人评分与长短评属于展示层数据，由远端实时下发，不在此表持久化。
 */
const val LOCAL_GUEST_USER_ID: Long = 0L
const val SYNC_STATE_SYNCED: String = "SYNCED"
const val SYNC_STATE_PENDING_UPLOAD: String = "PENDING_UPLOAD"

@Entity(
    tableName = "user_collections",
    primaryKeys = ["userId", "subjectId"],
    indices = [
        Index(value = ["userId", "type", "updatedAt"]),
    ],
)
data class UserCollectionEntity(
    val userId: Long,
    val subjectId: Long,
    val subjectType: Int,
    val type: Int,
    val epStatus: Int,
    val updatedAt: String,
    /** Outbox 同步状态：SYNCED（已与远端一致）/ PENDING_UPLOAD（本地新增或修改，待登录后上传） */
    val syncState: String = SYNC_STATE_SYNCED,
    /** 本地最后修改时间戳（epoch 毫秒），供首次登录冲突合并比新旧 */
    val localUpdatedAt: Long = 0L,
    /** 离线列表展示缓存：条目标题（可选） */
    val title: String = "",
    /** 离线列表展示缓存：封面地址（可选） */
    val coverUrl: String = "",
    /** 离线列表展示缓存：总话数（可选） */
    val totalEpisodes: Int = 0,
)

/**
 * AI 追番助手本地会话历史表：
 * 持久化保存用户的历史提问、智能体回复、HITL 操作提案与找源播放清单。
 */
@Entity(
    tableName = "assistant_messages",
    indices = [
        Index(value = ["timestamp"]),
    ],
)
data class AssistantMessageEntity(
    @PrimaryKey val id: String,
    val role: String,
    val content: String,
    val timestamp: Long,
    val pendingActionsJson: String? = null,
    val playableSourcesJson: String? = null,
    val isError: Boolean = false,
    /** 所属会话；多会话引入前的历史消息随破坏性升级整体丢弃 */
    val sessionId: String = "default",
)

/**
 * AniList ↔ bangumi.tv 条目映射缓存。
 *
 * 映射来源只有两条：bangumi-data 月切片里的 `sites` 桥，或 bgm.tv 实时搜索。
 * 一旦解析就持久化——既避免重复网络解析，也让映射在排期行被裁剪后依旧留存。
 * 一个 bgmId 可对应多个 anilistId（拆季/多条目），故以 anilistId 为主键。
 */
@Entity(tableName = "anilist_bgm_mapping")
data class AniListBgmMappingEntity(
    @PrimaryKey val anilistId: Long,
    val bgmId: Long,
    /** 映射到的 bangumi-data sites（已解析成 SiteLink JSON），可直接作为排期的可播来源 */
    val sitesJson: String,
    val title: String,
    val titleCn: String,
    val beginIso: String,
    val endIso: String,
    /** 该映射来自哪个月切片（`YYYY-MM`）；来自实时搜索时为空串 */
    val monthKey: String,
    val updatedAt: Long,
)

/** bangumi-data 月份切片的 ETag 缓存：条件请求命中即 0 字节，未命中才重新解析。 */
@Entity(tableName = "bangumi_data_month_etag")
data class BangumiDataMonthEtagEntity(
    /** `YYYY-MM` */
    @PrimaryKey val monthKey: String,
    val etag: String,
    val updatedAt: Long,
)

/** 追番助手会话：多会话管理的元数据行；消息正文在 assistant_messages 表按 sessionId 归组 */
@Entity(tableName = "assistant_sessions")
data class AssistantSessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * 弹幕分集的用户纠正覆盖表。
 *
 * dandanplay 标题搜索匹配存在同名番/剧场版/季度混排的残余错误率，
 * 用户在播放器里手动挑选正确分集后在此落库——覆盖是真值最高来源，
 * 后续取弹幕时优先命中，避免同一分集反复纠错。
 * 主键为 bangumi 分集 id（bgm.tv 分集全局唯一），天然锚定 subject+episode 语义。
 */
@Entity(tableName = "danmaku_episode_override")
data class DanmakuEpisodeOverrideEntity(
    /** bangumi.tv 分集 id */
    @PrimaryKey val episodeId: Long,
    val subjectId: Long,
    /** dandanplay 的番剧条目 id */
    val dandanAnimeId: Long,
    /** dandanplay 的分集 id（/api/v2/comment/{episodeId} 的取数键） */
    val dandanEpisodeId: Long,
    val dandanAnimeTitle: String,
    val dandanEpisodeTitle: String,
    val updatedAt: Long,
)

/**
 * 磁力/BT 下载任务本地持久化实体。
 *
 * 替代旧有的 tasks_manifest.json 裸文本全量覆写反模式，
 * 提供 ACID 事务级原子持久化保证，与 Repository 内部 StateFlow 协同维护下载状态。
 */
@Entity(
    tableName = "torrent_tasks",
    indices = [
        Index(value = ["status"]),
        Index(value = ["subjectId"]),
        Index(value = ["createdTimestamp"]),
    ],
)
data class TorrentTaskEntity(
    @PrimaryKey val id: String,
    val title: String,
    val magnetUrl: String,
    val torrentUrl: String? = null,
    val torrentFilePath: String? = null,
    val status: String,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val downloadSpeedBytesPerSec: Long = 0L,
    val uploadSpeedBytesPerSec: Long = 0L,
    val connectedPeers: Int = 0,
    val connectedSeeds: Int = 0,
    val savePath: String = "",
    val streamUrl: String = "",
    val errorMessage: String? = null,
    val createdTimestamp: Long = 0L,
    val completionTimestamp: Long? = null,
    val subjectId: Long = 0L,
    val subjectName: String = "",
    val subjectCoverUrl: String = "",
    val episodeId: Long = 0L,
    val episodeSort: Float = 0f,
    val episodeName: String = "",
)

/**
 * 观看记录持久化实体。
 *
 * 以分集为粒度，记录播放断点、总时长及番剧展示元数据。
 */
@Entity(
    tableName = "playback_history",
    indices = [
        Index(value = ["subjectId"]),
        Index(value = ["updatedAt"]),
    ],
)
data class PlaybackHistoryEntity(
    @PrimaryKey val episodeId: Long,
    val subjectId: Long,
    val subjectName: String,
    val episodeName: String,
    val episodeSort: Float = 0f,
    val coverUrl: String = "",
    val streamUrl: String = "",
    /** 产生该直链的播放源标识；"direct" 表示伪源（历史直链/本地/BT），空表示旧数据 */
    val sourceId: String = "",
    /** 播放源展示名（规则名）；伪源为空，界面回退到「默认直链」 */
    val sourceName: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAt: Long = 0L,
)
