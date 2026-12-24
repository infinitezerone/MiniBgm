package com.infinitezerone.minibgm.core.data.di

import com.infinitezerone.minibgm.core.data.crash.CrashLog
import com.infinitezerone.minibgm.core.data.crash.CrashLogRepository
import com.infinitezerone.minibgm.core.data.download.ApkInstaller
import com.infinitezerone.minibgm.core.data.download.AssetDownloader
import com.infinitezerone.minibgm.core.data.repository.UpdateRepository
import com.infinitezerone.minibgm.core.data.repository.UpdateRepositoryImpl
import com.infinitezerone.minibgm.core.data.seasonal.IosSeasonalDiskCache
import com.infinitezerone.minibgm.core.data.seasonal.SeasonalDiskCache
import com.infinitezerone.minibgm.core.data.util.IosNetworkMonitor
import com.infinitezerone.minibgm.core.data.util.NetworkMonitor
import com.infinitezerone.minibgm.core.model.DownloadState
import org.koin.dsl.module

/**
 * iOS 平台依赖注入模块：追番/收藏/搜索/排期/AI 所需的通用能力。
 * APK 安装器与资产下载在 iOS 上以空实现占位。
 */
val platformDataModule =
    module {
        single<NetworkMonitor> { IosNetworkMonitor() }
        single<CrashLogRepository> {
            object : CrashLogRepository {
                override suspend fun latest(): CrashLog? = null

                override suspend fun clear() = Unit
            }
        }
        single<SeasonalDiskCache> { IosSeasonalDiskCache() }
        single<AssetDownloader> {
            object : AssetDownloader {
                override suspend fun downloadAsset(
                    rawUrl: String,
                    destinationPath: String,
                    customMirrorPrefix: String?,
                ): DownloadState = DownloadState.Failed("Asset download is not enabled in the iOS build.")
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
