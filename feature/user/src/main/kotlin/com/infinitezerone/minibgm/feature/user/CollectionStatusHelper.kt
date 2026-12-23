package com.infinitezerone.minibgm.feature.user

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.infinitezerone.minibgm.core.data.repository.CollectionStatusCalculator
import com.infinitezerone.minibgm.core.model.UserCollection

/**
 * 收藏条目的连载与囤番筛选维度（全部、连载中、已完结、囤番中）
 */
enum class CollectionAirFilter(
    @StringRes val labelRes: Int,
) {
    ALL(R.string.feature_user_common_all),
    AIRING(R.string.feature_user_air_filter_airing),
    FINISHED(R.string.feature_user_air_filter_finished),
    BINGE(R.string.feature_user_air_filter_binge),
}

/**
 * 判断条目是否已完结（全剧终）。
 * 纯本地计算，基于首播日期、总集数与已看状态，零外部网络 API 调用。
 */
fun UserCollection.isFinished(): Boolean = CollectionStatusCalculator.isFinished(this)

/**
 * 获取当前已播话数（封顶总话数）
 */
fun UserCollection.currentAiredEpisode(): Int = CollectionStatusCalculator.currentAiredEpisode(this)

/**
 * 获取展示在条目卡片上的状态徽章文案
 */
@Composable
fun UserCollection.airStatusBadge(isBinge: Boolean): String {
    val total = subject?.totalEpisodes?.takeIf { it > 0 } ?: subject?.eps?.takeIf { it > 0 } ?: 0
    if (isFinished()) {
        return if (total > 0) {
            stringResource(R.string.feature_user_air_badge_finished_total, total)
        } else {
            stringResource(R.string.feature_user_air_filter_finished)
        }
    }
    if (isBinge) return stringResource(R.string.feature_user_air_filter_binge)
    val aired = currentAiredEpisode()
    return if (total > 0 && aired > 0) {
        stringResource(R.string.feature_user_air_badge_airing_total, aired, total)
    } else if (aired > 0) {
        stringResource(R.string.feature_user_air_badge_airing_ep, aired)
    } else {
        stringResource(R.string.feature_user_air_filter_airing)
    }
}
