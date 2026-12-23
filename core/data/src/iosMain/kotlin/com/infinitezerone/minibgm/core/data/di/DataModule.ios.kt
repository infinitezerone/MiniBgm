package com.infinitezerone.minibgm.core.data.di

import com.infinitezerone.minibgm.core.data.cache.TorrentFeedDiskCache
import com.infinitezerone.minibgm.core.data.crash.CrashLog
import com.infinitezerone.minibgm.core.data.crash.CrashLogRepository
import com.infinitezerone.minibgm.core.data.download.ApkInstaller
import com.infinitezerone.minibgm.core.data.download.AssetDownloader
import com.infinitezerone.minibgm.core.data.download.TorrentIntentDispatcher
import com.infinitezerone.minibgm.core.data.download.TorrentStreamEngine
import com.infinitezerone.minibgm.core.data.repository.TorrentRepository
import com.infinitezerone.minibgm.core.data.repository.UpdateRepository
import com.infinitezerone.minibgm.core.data.repository.UpdateRepositoryImpl
import com.infinitezerone.minibgm.core.data.seasonal.SeasonalDiskCache
import com.infinitezerone.minibgm.core.data.util.NetworkMonitor
import com.infinitezerone.minibgm.core.model.DownloadState
import com.infinitezerone.minibgm.core.model.DownloadStorageUsage
import com.infinitezerone.minibgm.core.model.TorrentAppInfo
import com.infinitezerone.minibgm.core.model.TorrentStreamState
import com.infinitezerone.minibgm.core.model.TorrentTask
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import org.koin.dsl.module

/**
 * iOS 无视频版平台依赖注入模块：
 *
 * 仅提供追番/收藏/搜索/排期/AI 所需的通用能力，BT 下载、流媒体引擎、APK 安装器均以空实现占位。
 */
val platformDataModule =
    module {
        single<NetworkMonitor> {
            object : NetworkMonitor {
                override val isOnline: Flow<Boolean> = flowOf(true)
            }
        }
        single<CrashLogRepository> {
            object : CrashLogRepository {
                override suspend fun latest(): CrashLog? = null

                override suspend fun clear() = Unit
            }
        }
        single<SeasonalDiskCache> {
            val cache = mutableMapOf<String, String>()
            object : SeasonalDiskCache {
                override suspend fun get(seasonKey: String): String? = cache[seasonKey]

                override suspend fun put(
                    seasonKey: String,
                    jsonContent: String,
                ) {
                    cache[seasonKey] = jsonContent
                }

                override suspend fun clear() {
                    cache.clear()
                }
            }
        }
        single<TorrentFeedDiskCache> {
            object : TorrentFeedDiskCache {
                override suspend fun get(key: String): String? = null

                override suspend fun put(
                    key: String,
                    jsonContent: String,
                ) = Unit

                override suspend fun clear() = Unit
            }
        }
        single<AssetDownloader> {
            object : AssetDownloader {
                override suspend fun downloadAsset(
                    rawUrl: String,
                    destinationPath: String,
                    customMirrorPrefix: String?,
                ): DownloadState = DownloadState.Failed("Asset download is not enabled in the video-free iOS build.")
            }
        }
        single<TorrentIntentDispatcher> {
            object : TorrentIntentDispatcher {
                override fun getAvailableTorrentApps(includePlayers: Boolean): List<TorrentAppInfo> = emptyList()

                override fun launchMagnet(
                    magnetUrl: String,
                    packageName: String?,
                ): Boolean = false

                override fun launchTorrentFile(
                    filePath: String,
                    packageName: String?,
                ): Boolean = false

                override fun copyMagnetToClipboard(magnetUrl: String): Boolean = false
            }
        }
        single<TorrentStreamEngine> {
            val state = MutableStateFlow<TorrentStreamState>(TorrentStreamState.Idle)
            val playerActive = MutableStateFlow(false)
            object : TorrentStreamEngine {
                override val streamState: StateFlow<TorrentStreamState> = state.asStateFlow()
                override val playerSessionActive: StateFlow<Boolean> = playerActive.asStateFlow()

                override suspend fun isPluginInstalled(): Boolean = false

                override suspend fun installPlugin(): Result<Unit> =
                    Result.failure(UnsupportedOperationException("Torrent plugin is not available in the video-free iOS build."))

                override suspend fun startStream(
                    title: String,
                    magnetUrl: String,
                    torrentUrl: String?,
                    saveDirPath: String?,
                    episodeHint: String?,
                ): Result<String> =
                    Result.failure(UnsupportedOperationException("Torrent streaming is not available in the video-free iOS build."))

                override suspend fun stopStream(force: Boolean) = Unit
            }
        }
        single<TorrentRepository> {
            val tasksState = MutableStateFlow<List<TorrentTask>>(emptyList())
            val stream = MutableStateFlow<TorrentStreamState>(TorrentStreamState.Idle)
            object : TorrentRepository {
                override val tasks: StateFlow<List<TorrentTask>> = tasksState.asStateFlow()
                override val streamState: StateFlow<TorrentStreamState> = stream.asStateFlow()

                override suspend fun startDownload(
                    title: String,
                    magnetUrl: String,
                    torrentUrl: String?,
                    totalBytes: Long,
                    subjectId: Long,
                    subjectName: String,
                    subjectCoverUrl: String,
                    episodeId: Long,
                    episodeSort: Float,
                    episodeName: String,
                ): String = ""

                override suspend fun startStreamDownload(
                    title: String,
                    magnetUrl: String,
                    torrentUrl: String?,
                    totalBytes: Long,
                    subjectId: Long,
                    subjectName: String,
                    subjectCoverUrl: String,
                    episodeId: Long,
                    episodeSort: Float,
                    episodeName: String,
                    onTaskQueued: (String) -> Unit,
                ): Result<String> =
                    Result.failure(UnsupportedOperationException("Torrent playback is not available in the video-free iOS build."))

                override suspend fun pauseDownload(taskId: String) = Unit

                override suspend fun resumeDownload(
                    taskId: String,
                    resetDownloadedBytes: Boolean,
                ) = Unit

                override suspend fun cancelDownload(
                    taskId: String,
                    deleteFiles: Boolean,
                ) = Unit

                override suspend fun downloadTorrentFile(
                    torrentUrl: String,
                    fileName: String,
                ): Result<String> =
                    Result.failure(UnsupportedOperationException("Torrent download is not available in the video-free iOS build."))

                override suspend fun isPluginInstalled(): Boolean = false

                override suspend fun installPlugin(): Result<Unit> =
                    Result.failure(UnsupportedOperationException("Torrent plugin is not available in the video-free iOS build."))

                override suspend fun getStorageUsage(): DownloadStorageUsage = DownloadStorageUsage()

                override suspend fun verifyTaskFiles() = Unit

                override suspend fun exportTaskToGallery(taskId: String): Result<String> =
                    Result.failure(UnsupportedOperationException("Gallery export is not available in the video-free iOS build."))
            }
        }
        single<ApkInstaller> {
            object : ApkInstaller {
                override fun canRequestPackageInstalls(): Boolean = false

                override fun openInstallPermissionSettings() = Unit

                override fun installApk(apkPath: String): Boolean = false
            }
        }
        single<UpdateRepository> {
            UpdateRepositoryImpl(
                updateService = get(),
                assetDownloader = get(),
                apkInstaller = get(),
                updatesDirectoryProvider = { "" },
            )
        }
    }
