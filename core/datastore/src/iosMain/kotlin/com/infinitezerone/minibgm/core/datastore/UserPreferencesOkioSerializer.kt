package com.infinitezerone.minibgm.core.datastore

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.okio.OkioSerializer
import kotlinx.serialization.json.Json
import okio.BufferedSink
import okio.BufferedSource

/**
 * iOS / KMP [UserPreferences] 的 Okio 序列化器（与 Android 端 [UserPreferencesSerializer] 语义一致）。
 */
internal object UserPreferencesOkioSerializer : OkioSerializer<UserPreferences> {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            isLenient = true
        }

    override val defaultValue: UserPreferences = UserPreferences()

    override suspend fun readFrom(source: BufferedSource): UserPreferences {
        val text = source.readUtf8()
        if (text.isBlank()) return defaultValue
        return try {
            json.decodeFromString(UserPreferences.serializer(), text)
        } catch (exception: IllegalArgumentException) {
            throw CorruptionException("Cannot read user preferences.", exception)
        }
    }

    override suspend fun writeTo(
        t: UserPreferences,
        sink: BufferedSink,
    ) {
        sink.writeUtf8(json.encodeToString(UserPreferences.serializer(), t))
    }
}
