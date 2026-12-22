package com.infinitezerone.minibgm.core.network

import io.ktor.client.plugins.cache.storage.CacheStorage

/**
 * iOS 端 HTTP 缓存占位实现（当前使用内存 [CacheStorage.Unlimited]）。
 *
 * 待后续按 `MAX_HTTP_CACHE_BYTES` 预算接入基于 `NSCachesDirectory` 的磁盘持久化存储。
 */
actual fun createHttpCacheStorage(directory: String): CacheStorage = CacheStorage.Unlimited()
