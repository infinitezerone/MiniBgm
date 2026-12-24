package com.infinitezerone.minibgm.core.common

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

object TimeUtils {
    private val timeZoneCst = TimeZone.of("Asia/Shanghai")
    private val timeZoneJst = TimeZone.of("Asia/Tokyo")

    fun formatToCstTime(isoUtcString: String): String =
        try {
            val instant = Instant.parse(isoUtcString)
            val local = instant.toLocalDateTime(timeZoneCst)
            val hourStr = local.hour.toString().padStart(2, '0')
            val minStr = local.minute.toString().padStart(2, '0')
            "$hourStr:$minStr"
        } catch (_: Exception) {
            ""
        }

    fun formatToJstTime(isoUtcString: String): String =
        try {
            val instant = Instant.parse(isoUtcString)
            val local = instant.toLocalDateTime(timeZoneJst)
            val hourStr = local.hour.toString().padStart(2, '0')
            val minStr = local.minute.toString().padStart(2, '0')
            "$hourStr:$minStr"
        } catch (_: Exception) {
            ""
        }

    /** ISO-8601 UTC 字符串 → 中国时区日期字符串 (yyyy-MM-dd) */
    fun formatIsoToCstDate(isoUtcString: String): String =
        try {
            val instant = Instant.parse(isoUtcString)
            instant.toLocalDateTime(timeZoneCst).date.toString()
        } catch (_: Exception) {
            isoUtcString.substringBefore("T").trim()
        }

    /** epoch 毫秒 → 中国时区短日期时间（"MM-dd HH:mm"）；解析失败返回空串 */
    fun formatShortDateTimeEpochMillis(millis: Long): String =
        try {
            val local = Instant.fromEpochMilliseconds(millis).toLocalDateTime(timeZoneCst)
            val mm =
                local.month.number
                    .toString()
                    .padStart(2, '0')
            val dd = local.day.toString().padStart(2, '0')
            val hh = local.hour.toString().padStart(2, '0')
            val min = local.minute.toString().padStart(2, '0')
            "$mm-$dd $hh:$min"
        } catch (_: Exception) {
            ""
        }

    /** 星期数字 → 中文标签（1..7 → "周一".."周日"）；越界返回空串 */
    fun weekdayCnLabel(dayOfWeek: Int): String =
        when (dayOfWeek) {
            1 -> "周一"
            2 -> "周二"
            3 -> "周三"
            4 -> "周四"
            5 -> "周五"
            6 -> "周六"
            7 -> "周日"
            else -> ""
        }

    /** epoch 毫秒 → 中国时区的星期（1=周一 … 7=周日）；越界异常值回退为当前时刻的星期 */
    fun cstWeekdayOfEpoch(millis: Long): Int = weekdayOfEpoch(millis, timeZoneCst)

    /** 获取包含指定 epoch 毫秒的本周周一 00:00:00 CST 的 epoch 毫秒 */
    fun cstWeekStartEpochMillis(nowMillis: Long = nowEpochMillis()): Long {
        val instant = Instant.fromEpochMilliseconds(nowMillis)
        val localDate = instant.toLocalDateTime(timeZoneCst).date
        val dayOfWeekOrdinal = localDate.dayOfWeek.ordinal // 0=Monday ... 6=Sunday
        val mondayDate = LocalDate.fromEpochDays(localDate.toEpochDays() - dayOfWeekOrdinal)
        return mondayDate.atStartOfDayIn(timeZoneCst).toEpochMilliseconds()
    }

    /** 获取包含指定 epoch 毫秒的本周周日 23:59:59.999 CST 的 epoch 毫秒 */
    fun cstWeekEndEpochMillis(nowMillis: Long = nowEpochMillis()): Long = cstWeekStartEpochMillis(nowMillis) + 7 * 24 * 60 * 60 * 1000L - 1

    private fun weekdayOfEpoch(
        millis: Long,
        timeZone: TimeZone,
    ): Int {
        val instant =
            try {
                Instant.fromEpochMilliseconds(millis)
            } catch (_: Exception) {
                // 回退到当前时刻而非固定值，避免解析失败被误读为"周一"
                Instant.fromEpochMilliseconds(nowEpochMillis())
            }
        return instant.toLocalDateTime(timeZone).dayOfWeek.ordinal + 1
    }

    /** epoch 毫秒 → UTC ISO-8601 字符串 */
    fun isoUtcFromEpochMillis(millis: Long): String = Instant.fromEpochMilliseconds(millis).toString()

    /** 解析 UTC ISO-8601 字符串或 yyyy-MM-dd 日期为 epoch 毫秒，失败返回 null */
    fun epochMillisOfIso(isoUtcString: String): Long? =
        try {
            Instant.parse(isoUtcString).toEpochMilliseconds()
        } catch (_: Exception) {
            try {
                val dateStr = isoUtcString.substringBefore("T").trim()
                LocalDate.parse(dateStr).atStartOfDayIn(timeZoneCst).toEpochMilliseconds()
            } catch (_: Exception) {
                null
            }
        }

    fun nowEpochMillis(): Long =
        Clock.System
            .now()
            .toEpochMilliseconds()

    /**
     * 根据开播日期（如 "2026-07-02" 或 "2026-07-02T15:00:00.000Z"）计算当前当周所播话数
     */
    fun calculateCurrentEpisode(startDateStr: String): Int {
        if (startDateStr.isBlank()) return 0
        return try {
            val dateStr = startDateStr.substringBefore("T").trim()
            val startDate = LocalDate.parse(dateStr)
            val today =
                Clock.System
                    .now()
                    .toLocalDateTime(timeZoneCst)
                    .date
            val days = startDate.daysUntil(today)
            if (days < 0) {
                1
            } else {
                (days / 7) + 1
            }
        } catch (_: Exception) {
            0
        }
    }

    /**
     * 将秒级时间戳格式化为本地日期字符串 (yyyy-MM-dd)
     */
    fun formatEpochSecondsToDate(epochSeconds: Long): String {
        if (epochSeconds <= 0) return ""
        return try {
            val instant = Instant.fromEpochSeconds(epochSeconds)
            instant.toLocalDateTime(timeZoneCst).date.toString()
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * 将秒级时间戳格式化为相对时间描述（如 "刚刚"、"5分钟前"、"2小时前"、"昨天"、"3天前" 或 "yyyy-MM-dd"）。
     * 时间戳非法或 <= 0 时返回空字符串。
     */
    fun formatRelativeTime(
        epochSeconds: Long,
        nowSeconds: Long = nowEpochMillis() / 1000,
    ): String {
        if (epochSeconds <= 0) return ""
        val diff = nowSeconds - epochSeconds
        return when {
            diff < 60 -> "刚刚"
            diff < 3600 -> "${(diff / 60).coerceAtLeast(1)}分钟前"
            diff < 86400 -> "${diff / 3600}小时前"
            diff < 86400 * 2 -> "昨天"
            diff < 86400 * 7 -> "${diff / 86400}天前"
            else -> formatEpochSecondsToDate(epochSeconds)
        }
    }

    fun currentCstYearMonth(): Pair<Int, Int> {
        val local = Clock.System.now().toLocalDateTime(timeZoneCst)
        return local.year to local.month.number
    }

    /** 当前 CST 年月前缀（yyyy-MM），供本地 SQLite 对归一化 ISO 文本做按月前缀过滤 */
    fun currentCstMonthPrefix(): String {
        val (year, month) = currentCstYearMonth()
        return "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}"
    }

    /**
     * 将 "HH:mm" 格式时间字符串转换为全天分钟数 (0..1439)；空或非法返回 9999
     */
    fun parseTimeToMinutes(timeStr: String): Int {
        if (timeStr.length != 5 || timeStr[2] != ':') return 9999
        val hour = timeStr.substring(0, 2).toIntOrNull() ?: return 9999
        val minute = timeStr.substring(3, 5).toIntOrNull() ?: return 9999
        if (hour !in 0..23 || minute !in 0..59) return 9999
        return hour * 60 + minute
    }

    /**
     * 规范化 ISO-8601 UTC 时间戳字符串（统一消除 .000 毫秒碎片，使 SQLite 文本排序与时刻绝对一致）。
     * 若解析失败则返回原字符串。
     */
    fun normalizeIsoUtc(isoString: String): String {
        if (isoString.isBlank()) return ""
        return try {
            Instant.parse(isoString).toString()
        } catch (_: Exception) {
            isoString
        }
    }
}
