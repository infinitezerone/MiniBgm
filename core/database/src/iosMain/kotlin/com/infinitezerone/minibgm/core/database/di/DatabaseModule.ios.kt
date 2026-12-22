package com.infinitezerone.minibgm.core.database.di

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.infinitezerone.minibgm.core.database.BgmDatabase
import kotlinx.cinterop.ExperimentalForeignApi
import org.koin.dsl.module
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDomainMask

@OptIn(ExperimentalForeignApi::class)
private fun iosDatabaseFilePath(): String {
    val documentDirectory =
        NSFileManager.defaultManager.URLForDirectory(
            directory = NSDocumentDirectory,
            inDomain = NSUserDomainMask,
            appropriateForURL = null,
            create = false,
            error = null,
        )
    return requireNotNull(documentDirectory?.path) + "/minibgm.db"
}

val databaseModule =
    module {
        single {
            Room
                .databaseBuilder<BgmDatabase>(name = iosDatabaseFilePath())
                .setDriver(BundledSQLiteDriver())
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
        }
        single { get<BgmDatabase>().airScheduleDao() }
        single { get<BgmDatabase>().userCollectionDao() }
        single { get<BgmDatabase>().airEventDao() }
        single { get<BgmDatabase>().assistantMessageDao() }
        single { get<BgmDatabase>().assistantSessionDao() }
        single { get<BgmDatabase>().anilistMappingDao() }
        single { get<BgmDatabase>().danmakuOverrideDao() }
        single { get<BgmDatabase>().torrentTaskDao() }
        single { get<BgmDatabase>().playbackHistoryDao() }
    }
