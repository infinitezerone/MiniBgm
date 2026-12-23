package com.infinitezerone.minibgm.core.model

/**
 * Local-first 追番/收藏记录（同时服务未登录访客态与 Outbox 待同步队列）。
 */
data class LocalCollectionRecord(
    val subjectId: Long,
    val title: String,
    val coverUrl: String,
    val totalEpisodes: Int,
    val type: CollectionType,
    val epStatus: Int,
    val isPendingUpload: Boolean,
    val localUpdatedAt: Long,
)
