package com.infinitezerone.minibgm.core.network

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin

/**
 * iOS 端默认网络引擎：直连 Apple `NSURLSession`（`ktor-client-darwin`）。
 *
 * 后续若接入 `crates/minibgm-ech` 的 iOS XCFramework，可在此切换为路由引擎。
 */
actual fun createPlatformHttpClientEngine(): HttpClientEngine = Darwin.create()
