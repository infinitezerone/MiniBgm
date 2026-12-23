package com.infinitezerone.minibgm.core.datastore

import kotlinx.serialization.json.Json

/**
 * `:core:datastore` 作用域唯一共享的 JSON 序列化配置（Android 与 iOS 持久化共用）。
 */
internal val datastoreJson: Json =
    Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }
