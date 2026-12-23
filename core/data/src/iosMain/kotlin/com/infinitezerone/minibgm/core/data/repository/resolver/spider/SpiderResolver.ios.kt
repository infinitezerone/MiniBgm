package com.infinitezerone.minibgm.core.data.repository.resolver.spider

import com.infinitezerone.minibgm.core.model.PlayableSource
import com.infinitezerone.minibgm.core.model.PlaybackSourceRule
import com.infinitezerone.minibgm.core.network.PageFetchService

/**
 * iOS / 无视频版空实现：不携带 QuickJS / Jsoup / TVBox JS 爬虫依赖。
 */
private object NoOpSpiderResolver : SpiderResolver {
    override suspend fun resolveSpider(
        rule: PlaybackSourceRule,
        title: String,
        epNumber: Float,
    ): List<PlayableSource> = emptyList()
}

actual fun createDefaultSpiderResolver(pageFetchService: PageFetchService): SpiderResolver = NoOpSpiderResolver

actual suspend fun executeJsParseScript(
    pageFetchService: PageFetchService,
    script: String,
    targetUrl: String,
): String? = null
