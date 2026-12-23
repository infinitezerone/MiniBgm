package com.infinitezerone.minibgm.core.data.repository.resolver.spider

import com.infinitezerone.minibgm.core.model.PlayableSource
import com.infinitezerone.minibgm.core.model.PlaybackSourceRule
import com.infinitezerone.minibgm.core.network.PageFetchService

/**
 * TVBox / CatVod JS 爬虫解析器抽象（Android 由 QuickJS 沙盒实现；无视频/iOS 端为空实现）。
 */
interface SpiderResolver {
    suspend fun resolveSpider(
        rule: PlaybackSourceRule,
        title: String,
        epNumber: Float,
    ): List<PlayableSource>
}

expect fun createDefaultSpiderResolver(pageFetchService: PageFetchService): SpiderResolver

/**
 * 在支持 JS 爬虫的平台执行 TVBox type-3 脚本解析并返回原始结果字符串；不支持时返回 null。
 */
expect suspend fun executeJsParseScript(
    pageFetchService: PageFetchService,
    script: String,
    targetUrl: String,
): String?
