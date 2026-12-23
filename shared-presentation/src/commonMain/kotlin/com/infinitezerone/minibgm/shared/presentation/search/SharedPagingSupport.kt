package com.infinitezerone.minibgm.shared.presentation.search

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart

/** 跨端分页取页信号：`Initial` 是进页 / 查询换挡时的自动首取，其余由用户意图触发。 */
sealed interface SharedPagingSignal {
    data object Initial : SharedPagingSignal

    data object Retry : SharedPagingSignal

    data object Refresh : SharedPagingSignal

    data object More : SharedPagingSignal
}

/** 三条用户意图触发流的公共载体：重试 / 下拉刷新 / 触底加载更多。 */
class SharedPagingTriggers {
    private val retryTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val refreshTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val loadMoreTrigger = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** 汇成信号流；收集方在进页 / 换挡后自动先收到一次 [SharedPagingSignal.Initial]。 */
    fun signals(): Flow<SharedPagingSignal> =
        merge(
            retryTrigger.map { SharedPagingSignal.Retry },
            refreshTrigger.map { SharedPagingSignal.Refresh },
            loadMoreTrigger.map { SharedPagingSignal.More },
        ).onStart { emit(SharedPagingSignal.Initial) }

    fun retry() {
        retryTrigger.tryEmit(Unit)
    }

    fun refresh() {
        refreshTrigger.tryEmit(Unit)
    }

    fun loadMore() {
        loadMoreTrigger.tryEmit(Unit)
    }
}
