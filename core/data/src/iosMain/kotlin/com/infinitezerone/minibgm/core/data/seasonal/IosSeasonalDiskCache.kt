package com.infinitezerone.minibgm.core.data.seasonal

import com.infinitezerone.minibgm.core.common.BgmDispatchers
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.withContext
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

/**
 * 基于 `NSCachesDirectory/seasonal_cache` 的 iOS 季度片单磁盘缓存实现。
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class IosSeasonalDiskCache(
    private val dispatchers: BgmDispatchers = BgmDispatchers(),
) : SeasonalDiskCache {
    private val fileManager = NSFileManager.defaultManager

    private fun cacheDirPath(): String? {
        val cachesDir =
            fileManager.URLForDirectory(
                directory = NSCachesDirectory,
                inDomain = NSUserDomainMask,
                appropriateForURL = null,
                create = true,
                error = null,
            ) ?: return null
        val path = "${cachesDir.path}/seasonal_cache"
        if (!fileManager.fileExistsAtPath(path)) {
            fileManager.createDirectoryAtPath(
                path = path,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
        }
        return path
    }

    private fun filePathFor(seasonKey: String): String? {
        val dir = cacheDirPath() ?: return null
        val safeName = seasonKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return "$dir/$safeName.json"
    }

    override suspend fun get(seasonKey: String): String? =
        withContext(dispatchers.io) {
            val path = filePathFor(seasonKey) ?: return@withContext null
            if (!fileManager.fileExistsAtPath(path)) return@withContext null
            runCatching {
                NSString.stringWithContentsOfFile(
                    path = path,
                    encoding = NSUTF8StringEncoding,
                    error = null,
                )
            }.getOrNull()
        }

    override suspend fun put(
        seasonKey: String,
        jsonContent: String,
    ) {
        withContext(dispatchers.io) {
            val path = filePathFor(seasonKey) ?: return@withContext
            runCatching {
                NSString.create(string = jsonContent).writeToFile(
                    path = path,
                    atomically = true,
                    encoding = NSUTF8StringEncoding,
                    error = null,
                )
            }.getOrNull()
        }
    }

    override suspend fun clear() {
        withContext(dispatchers.io) {
            val dir = cacheDirPath() ?: return@withContext
            runCatching {
                fileManager.removeItemAtPath(dir, error = null)
            }.getOrNull()
        }
    }
}
