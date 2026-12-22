package com.infinitezerone.minibgm.core.network.oauth

import io.ktor.client.HttpClient

/**
 * iOS 端 [OAuthProxyService] 占位实现。
 *
 * Android 端借助本机环回代理让 WebView 走原生 ECH 通道；iOS 端 OAuth 建议直接走
 * 系统 `ASWebAuthenticationSession` / 外部浏览器完成，无需常驻本地 HTTP 代理。
 */
private class NoOpOAuthProxyService : OAuthProxyService {
    override val isRunning: Boolean = false
    override val port: Int? = null

    override fun start(upstreamHost: String): Int =
        error("Loopback OAuth proxy is not used on iOS; use ASWebAuthenticationSession instead.")

    override fun stop() = Unit

    override fun toLoopbackUrl(url: String): String? = null

    override fun sessionCookie(): Pair<String, String>? = null
}

actual fun createOAuthProxyService(client: HttpClient): OAuthProxyService = NoOpOAuthProxyService()
