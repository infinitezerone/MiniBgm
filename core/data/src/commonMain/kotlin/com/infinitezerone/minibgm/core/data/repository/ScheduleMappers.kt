package com.infinitezerone.minibgm.core.data.repository

import com.infinitezerone.minibgm.core.common.TimeUtils
import com.infinitezerone.minibgm.core.common.toBgmCdnUrl
import com.infinitezerone.minibgm.core.common.unescapeHtmlEntities
import com.infinitezerone.minibgm.core.database.entity.AirScheduleEntity
import com.infinitezerone.minibgm.core.database.entity.AniListBgmMappingEntity
import com.infinitezerone.minibgm.core.model.AirEventKind
import com.infinitezerone.minibgm.core.model.AirSchedule
import com.infinitezerone.minibgm.core.model.CollectionCount
import com.infinitezerone.minibgm.core.model.Rating
import com.infinitezerone.minibgm.core.model.Subject
import com.infinitezerone.minibgm.core.model.SubjectImages
import com.infinitezerone.minibgm.core.model.Tag
import com.infinitezerone.minibgm.core.network.AniListWeeklyScheduleItem
import com.infinitezerone.minibgm.core.network.ScheduleSnapshotItemDto

/**
 * 排期相关的实体↔模型映射与快照条目转换（自 [ScheduleRepositoryImpl] 提升为顶层，
 * 均为不读类状态的纯映射逻辑）。
 *
 * 时间常量原为 ScheduleRepository.kt 的文件级私有常量，随纯辅助函数提升为 internal——
 * private companion 对外部顶层声明（如 isStalePrunableSchedule）不可见，类内与同包引用照常解析。
 */
internal const val HOUR_MILLIS = 60L * 60 * 1000
internal const val DAY_MILLIS = 24L * HOUR_MILLIS
internal const val WEEK_MILLIS = 7L * DAY_MILLIS

/** 快照条目的首播日：优先 `airDate`；缺失时用 `startYear/startMonth` 兜一个当月 1 日 */
internal fun snapshotAirDateOf(sItem: ScheduleSnapshotItemDto?): String {
    val explicit = sItem?.airDate?.ifBlank { null }
    if (explicit != null) return explicit
    val year = sItem?.startYear ?: 0
    val month = sItem?.startMonth ?: 0
    if (year <= 0 || month !in 1..12) return ""
    return "$year-${month.toString().padStart(2, '0')}-01"
}

internal fun buildBroadcastRule(
    isAdult: Boolean,
    format: String,
): String {
    val parts = mutableListOf<String>()
    if (format.isNotBlank()) parts.add("format=$format")
    if (isAdult) parts.add("adult=true")
    return parts.joinToString(";")
}

internal fun parseIsAdult(rule: String): Boolean = rule.contains("adult=true") || rule.contains("ADULT")

internal fun parseFormat(rule: String): String =
    rule
        .split(";")
        .firstOrNull { it.startsWith("format=") }
        ?.substringAfter("format=")
        .orEmpty()

internal fun AniListBgmMappingEntity.toAirScheduleEntity(
    item: AniListWeeklyScheduleItem,
    nowMillis: Long,
): AirScheduleEntity {
    val airMillis = item.airAtEpochSeconds * 1000
    val isoUtc = TimeUtils.isoUtcFromEpochMillis(airMillis)
    val cstTime = TimeUtils.formatToCstTime(isoUtc)
    val jstTime = TimeUtils.formatToJstTime(isoUtc)
    val kind = if (airMillis <= nowMillis) AirEventKind.ACTUAL else AirEventKind.SCHEDULED
    return AirScheduleEntity(
        bgmId = bgmId,
        title = title,
        titleCn = titleCn,
        coverUrl = item.coverUrl.orEmpty(),
        ratingScore = 0.0,
        airDate = beginIso.substringBefore("T"),
        beginAtUtc = beginIso.ifBlank { isoUtc },
        sortMinutes = TimeUtils.parseTimeToMinutes(cstTime),
        weekday = TimeUtils.cstWeekdayOfEpoch(airMillis),
        timeCst = cstTime,
        timeJst = jstTime,
        anilistId = anilistId,
        broadcastRule = buildBroadcastRule(item.isAdult, item.format),
        source = AirScheduleEntity.SOURCE_BGM_DATA,
        nextEpisode = item.episode,
        nextEpisodeAtUtc = isoUtc,
        nextEpisodeKind = kind,
    )
}

/** 将时刻表实体转换为 AniList 与 Bangumi 的本地映射缓存实体。 */
internal fun AirScheduleEntity.toAniListBgmMapping(
    anilistId: Long,
    nowMillis: Long,
): AniListBgmMappingEntity =
    AniListBgmMappingEntity(
        anilistId = anilistId,
        bgmId = bgmId,
        title = title,
        titleCn = titleCn,
        beginIso = beginUtc,
        endIso = "",
        monthKey = "",
        updatedAt = nowMillis,
    )

internal fun AirScheduleEntity.toModel(): AirSchedule {
    val calculatedEp = nextEpisode.takeIf { it > 0 } ?: 0

    return AirSchedule(
        bgmId = bgmId,
        title = title.unescapeHtmlEntities(),
        titleCn = titleCn.unescapeHtmlEntities(),
        coverUrl = coverUrl.toBgmCdnUrl(),
        ratingScore = ratingScore,
        airDate = airDate,
        beginAtUtc = beginAtUtc,
        beginUtc = beginUtc,
        weekday = weekday,
        timeCst = timeCst,
        timeJst = timeJst,
        nextEpisodeNumber = calculatedEp,
        totalEpisodes = totalEpisodes,
        nextEpisodeAtUtc = nextEpisodeAtUtc,
        nextEpisodeKind = nextEpisodeKind,
        isAdult = parseIsAdult(broadcastRule),
        format = parseFormat(broadcastRule),
    )
}

internal fun extractSubjectTags(
    genres: List<String>,
    tags: List<String>,
    isAdult: Boolean,
): List<Tag> {
    val rawTags = (genres + tags).distinct().toMutableList()
    if (isAdult && rawTags.none { it.equals("Hentai", ignoreCase = true) || it == "里番" }) {
        rawTags.add("Hentai")
    }
    return rawTags.map { Tag(name = it, count = 1) }
}

internal fun toSubjectImages(coverUrl: String?): SubjectImages? {
    if (coverUrl.isNullOrBlank()) return null
    return SubjectImages(
        large = coverUrl,
        common = coverUrl,
        medium = coverUrl,
        small = coverUrl,
        grid = coverUrl,
    )
}

internal fun ScheduleSnapshotItemDto.toSubject(): Subject? {
    val validBgmId = bgmId?.takeIf { it > 0 } ?: return null
    val effectiveFormat = format.ifBlank { "TV" }
    val effectiveOrigin =
        when (countryOfOrigin.uppercase()) {
            "CN" -> "中国"
            "JP" -> "日本"
            else -> null
        }
    val effectiveAirDate = airDate ?: snapshotAirDateOf(this)
    val effectiveEps = if (totalEpisodes > 0) totalEpisodes else episodes.size
    return Subject(
        id = validBgmId,
        type = 2,
        name = title,
        nameCn = titleCn.orEmpty(),
        images = toSubjectImages(coverUrl),
        rating = if (ratingScore > 0.0) Rating(score = ratingScore) else null,
        collection = if (popularity > 0) CollectionCount(doing = popularity) else null,
        airDate = effectiveAirDate,
        date = effectiveAirDate,
        eps = effectiveEps,
        genres = genres,
        tags = extractSubjectTags(genres, tags, isAdult),
        countryOfOrigin = countryOfOrigin.ifBlank { "JP" },
        metaTags = listOfNotNull(effectiveFormat, effectiveOrigin),
        platform = effectiveFormat,
    )
}
