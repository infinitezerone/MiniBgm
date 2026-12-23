package com.infinitezerone.minibgm.core.datastore.di

import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.core.okio.OkioStorage
import com.infinitezerone.minibgm.core.common.SecureSecretStore
import com.infinitezerone.minibgm.core.common.TokenProvider
import com.infinitezerone.minibgm.core.datastore.KeychainAuthStore
import com.infinitezerone.minibgm.core.datastore.UserPreferences
import com.infinitezerone.minibgm.core.datastore.UserPreferencesDataSource
import com.infinitezerone.minibgm.core.datastore.UserPreferencesOkioSerializer
import kotlinx.cinterop.ExperimentalForeignApi
import okio.FileSystem
import okio.Path.Companion.toPath
import org.koin.dsl.module
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDomainMask

@OptIn(ExperimentalForeignApi::class)
private fun iosPreferencesFilePath(): String {
    val documentDirectory =
        NSFileManager.defaultManager.URLForDirectory(
            directory = NSDocumentDirectory,
            inDomain = NSUserDomainMask,
            appropriateForURL = null,
            create = false,
            error = null,
        )
    return requireNotNull(documentDirectory?.path) + "/user_preferences.json"
}

val datastoreModule =
    module {
        single<UserPreferencesDataSource> {
            val userPrefsDataStore =
                DataStoreFactory.create(
                    storage =
                        OkioStorage(
                            fileSystem = FileSystem.SYSTEM,
                            serializer = UserPreferencesOkioSerializer,
                            producePath = { iosPreferencesFilePath().toPath() },
                        ),
                    corruptionHandler = ReplaceFileCorruptionHandler(produceNewData = { UserPreferences() }),
                )
            UserPreferencesDataSource(userPrefsDataStore)
        }

        single { KeychainAuthStore() }
        single<TokenProvider> { get<KeychainAuthStore>() }
        single<SecureSecretStore> { get<KeychainAuthStore>() }
    }
