package com.infinitezerone.minibgm.core.data.repository.resolver.spider

import com.dokar.quickjs.QuickJs
import com.infinitezerone.minibgm.core.network.PageFetchService

actual fun createDefaultSpiderResolver(pageFetchService: PageFetchService): SpiderResolver =
    TvBoxSpiderResolver(JsSpiderSandbox(pageFetchService), pageFetchService)

actual suspend fun executeJsParseScript(
    pageFetchService: PageFetchService,
    script: String,
    targetUrl: String,
): String? =
    JsSpiderSandbox(pageFetchService).runInSandbox(script) { qjs: QuickJs ->
        qjs.evaluate<Any?>("__bgm_call('play', '', '$targetUrl');")?.toString()
    }
