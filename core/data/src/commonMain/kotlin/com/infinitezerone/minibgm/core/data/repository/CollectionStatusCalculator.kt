package com.infinitezerone.minibgm.core.data.repository

import com.infinitezerone.minibgm.core.common.TimeUtils
import com.infinitezerone.minibgm.core.model.CollectionType
import com.infinitezerone.minibgm.core.model.UserCollection

/**
 * 收藏条目连载/完结判定的唯一真源（Android 与 iOS 共享，纯本地计算、零网络调用）。
 */
object CollectionStatusCalculator {
    /** 判断条目是否已完结（看过 / 已看全集 / 按首播日已播完） */
    fun isFinished(
        collectionTypeValue: Int,
        epStatus: Int,
        totalEpisodes: Int,
        airDateStr: String,
    ): Boolean {
        if (collectionTypeValue == CollectionType.COLLECT.value) return true
        if (totalEpisodes > 0 && epStatus >= totalEpisodes) return true
        if (airDateStr.isNotBlank() && totalEpisodes > 0) {
            val aired = TimeUtils.calculateCurrentEpisode(airDateStr)
            if (aired >= totalEpisodes) return true
        }
        return false
    }

    /** 计算当前已播话数（封顶总话数） */
    fun currentAiredEpisode(
        totalEpisodes: Int,
        airDateStr: String,
    ): Int {
        if (airDateStr.isBlank()) return if (totalEpisodes > 0) totalEpisodes else 0
        val aired = TimeUtils.calculateCurrentEpisode(airDateStr)
        return if (totalEpisodes > 0) aired.coerceAtMost(totalEpisodes) else aired
    }

    fun isFinished(collection: UserCollection): Boolean {
        val total = collection.subject?.totalEpisodes?.takeIf { it > 0 } ?: collection.subject?.eps?.takeIf { it > 0 } ?: 0
        val airDateStr =
            collection.subject
                ?.date
                ?.ifBlank { collection.subject?.airDate }
                .orEmpty()
        return isFinished(
            collectionTypeValue = collection.type,
            epStatus = collection.epStatus,
            totalEpisodes = total,
            airDateStr = airDateStr,
        )
    }

    fun currentAiredEpisode(collection: UserCollection): Int {
        val total = collection.subject?.totalEpisodes?.takeIf { it > 0 } ?: collection.subject?.eps?.takeIf { it > 0 } ?: 0
        val airDateStr =
            collection.subject
                ?.date
                ?.ifBlank { collection.subject?.airDate }
                .orEmpty()
        return currentAiredEpisode(totalEpisodes = total, airDateStr = airDateStr)
    }
}
