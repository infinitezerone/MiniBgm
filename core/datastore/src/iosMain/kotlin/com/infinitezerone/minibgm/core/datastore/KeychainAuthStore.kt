package com.infinitezerone.minibgm.core.datastore

import com.infinitezerone.minibgm.core.common.SecureSecretStore
import com.infinitezerone.minibgm.core.common.TokenProvider
import com.infinitezerone.minibgm.core.common.bgmLogger
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFTypeRefVar
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

private const val KEYCHAIN_SERVICE = "com.infinitezerone.minibgm.auth"
private const val KEYCHAIN_ACCOUNT = "auth_tokens_state"

/**
 * iOS 端凭据与小秘密存储（对应 Android 端的 `AuthTokensDataSource` + `KeystoreTokenProvider`）。
 *
 * 所有 OAuth token 与 AI 服务密钥仅存储在 Apple Keychain（`AfterFirstUnlockThisDeviceOnly`，
 * 硬件保护且不随未加密偏好备份），内存中仅维护响应式投影流供上层订阅；
 * 写入路径通过 [stateMutex] 串行化，防止并发刷新 token 与写入 AI 密钥互相覆盖。
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class KeychainAuthStore :
    TokenProvider,
    SecureSecretStore {
    private val logger = bgmLogger("Bgm/Keychain")
    private val stateMutex = Mutex()
    private val stateFlow = MutableStateFlow(readState())

    override val hasTokens: Flow<Boolean> =
        stateFlow.map { state ->
            val active =
                state.accounts[state.activeUserId]
                    ?: state.accounts.values.firstOrNull()
            active != null && active.accessToken.isNotBlank()
        }

    override val activeUserId: Flow<Long?> =
        stateFlow.map { state -> state.activeUserId.takeIf { it != 0L } }

    override fun observeSecrets(): Flow<Map<String, String>> = stateFlow.map { it.secrets }

    override suspend fun getSecret(key: String): String? = stateMutex.withLock { stateFlow.value.secrets[key] }

    override suspend fun setSecret(
        key: String,
        value: String,
    ) {
        updateState { current ->
            val updated = if (value.isBlank()) current.secrets - key else current.secrets + (key to value)
            current.copy(secrets = updated)
        }
    }

    override suspend fun removeSecret(key: String) {
        updateState { current ->
            if (key !in current.secrets) current else current.copy(secrets = current.secrets - key)
        }
    }

    override suspend fun getAccessToken(): String? = stateMutex.withLock { currentActiveTokens()?.accessToken }

    override suspend fun getRefreshToken(): String? = stateMutex.withLock { currentActiveTokens()?.refreshToken }

    override suspend fun saveTokens(
        userId: Long,
        accessToken: String,
        refreshToken: String,
    ) {
        updateState { current ->
            val accountTokens = AccountTokens(accessToken = accessToken, refreshToken = refreshToken, userId = userId)
            current.copy(
                activeUserId = userId,
                accounts = current.accounts + (userId to accountTokens),
            )
        }
    }

    override suspend fun saveTokens(
        accessToken: String,
        refreshToken: String,
    ) {
        updateState { current ->
            val targetUserId =
                current.activeUserId.takeIf { it != 0L }
                    ?: current.accounts.keys.firstOrNull()
                    ?: 0L
            val accountTokens = AccountTokens(accessToken = accessToken, refreshToken = refreshToken, userId = targetUserId)
            current.copy(accounts = current.accounts + (targetUserId to accountTokens))
        }
    }

    override suspend fun setActiveUser(userId: Long) {
        updateState { current ->
            if (current.accounts.containsKey(userId)) current.copy(activeUserId = userId) else current
        }
    }

    override suspend fun removeTokens(userId: Long) {
        updateState { current ->
            val updatedAccounts = current.accounts - userId
            val newActiveId =
                when {
                    updatedAccounts.isEmpty() -> 0L
                    current.activeUserId == userId -> updatedAccounts.keys.firstOrNull() ?: 0L
                    else -> current.activeUserId
                }
            current.copy(activeUserId = newActiveId, accounts = updatedAccounts)
        }
    }

    override suspend fun clearTokens() {
        updateState { current ->
            current.copy(activeUserId = 0L, accounts = emptyMap())
        }
    }

    private fun currentActiveTokens(): AccountTokens? {
        val state = stateFlow.value
        return state.accounts[state.activeUserId] ?: state.accounts.values.firstOrNull()
    }

    private suspend fun updateState(transform: (AuthTokensState) -> AuthTokensState) {
        stateMutex.withLock {
            val updated = transform(stateFlow.value)
            val persisted =
                if (updated == AuthTokensState()) {
                    deleteKeychainValue()
                } else {
                    writeKeychainValue(datastoreJson.encodeToString(AuthTokensState.serializer(), updated))
                }
            if (persisted) {
                stateFlow.value = updated
            }
        }
    }

    private fun readState(): AuthTokensState {
        val raw = readKeychainValue() ?: return AuthTokensState()
        return runCatching {
            datastoreJson.decodeFromString(AuthTokensState.serializer(), raw)
        }.onFailure { err ->
            logger.w { "Failed to decode Keychain auth state; resetting to empty: ${err.message}" }
        }.getOrDefault(AuthTokensState())
    }

    private fun baseQuery(): MutableMap<Any?, Any?> =
        mutableMapOf(
            kSecClass to kSecClassGenericPassword,
            kSecAttrService to KEYCHAIN_SERVICE,
            kSecAttrAccount to KEYCHAIN_ACCOUNT,
        )

    private fun readKeychainValue(): String? =
        memScoped {
            val query =
                baseQuery().apply {
                    put(kSecReturnData, true)
                    put(kSecMatchLimit, kSecMatchLimitOne)
                }
            val result = alloc<CFTypeRefVar>()
            val queryRef = CFBridgingRetain(query)
            val status =
                try {
                    @Suppress("UNCHECKED_CAST")
                    SecItemCopyMatching(queryRef as CFDictionaryRef, result.ptr)
                } finally {
                    CFBridgingRelease(queryRef)
                }
            if (status == errSecItemNotFound) return@memScoped null
            if (status != errSecSuccess) {
                logger.w { "SecItemCopyMatching failed with OSStatus=$status" }
                return@memScoped null
            }
            val data = CFBridgingRelease(result.value) as? NSData ?: return@memScoped null
            NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()
        }

    private fun writeKeychainValue(value: String): Boolean {
        val data =
            NSString.create(string = value).dataUsingEncoding(NSUTF8StringEncoding) ?: run {
                logger.e { "Failed to UTF-8 encode Keychain payload" }
                return false
            }
        val query = baseQuery()
        val attributes =
            mapOf<Any?, Any?>(
                kSecValueData to data,
                kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            )
        val queryRef = CFBridgingRetain(query)
        val attributesRef = CFBridgingRetain(attributes)
        return try {
            @Suppress("UNCHECKED_CAST")
            val updateStatus = SecItemUpdate(queryRef as CFDictionaryRef, attributesRef as CFDictionaryRef)
            if (updateStatus == errSecSuccess) {
                true
            } else if (updateStatus == errSecItemNotFound) {
                val addQuery = query + attributes
                val addRef = CFBridgingRetain(addQuery)
                try {
                    @Suppress("UNCHECKED_CAST")
                    val addStatus = SecItemAdd(addRef as CFDictionaryRef, null)
                    if (addStatus != errSecSuccess) {
                        logger.e { "SecItemAdd failed with OSStatus=$addStatus" }
                        false
                    } else {
                        true
                    }
                } finally {
                    CFBridgingRelease(addRef)
                }
            } else {
                logger.e { "SecItemUpdate failed with OSStatus=$updateStatus" }
                false
            }
        } finally {
            CFBridgingRelease(queryRef)
            CFBridgingRelease(attributesRef)
        }
    }

    private fun deleteKeychainValue(): Boolean {
        val queryRef = CFBridgingRetain(baseQuery())
        return try {
            @Suppress("UNCHECKED_CAST")
            val status = SecItemDelete(queryRef as CFDictionaryRef)
            if (status != errSecSuccess && status != errSecItemNotFound) {
                logger.w { "SecItemDelete failed with OSStatus=$status" }
                false
            } else {
                true
            }
        } finally {
            CFBridgingRelease(queryRef)
        }
    }

    @Serializable
    private data class AccountTokens(
        val accessToken: String = "",
        val refreshToken: String = "",
        val userId: Long = 0L,
    )

    @Serializable
    private data class AuthTokensState(
        val activeUserId: Long = 0L,
        val accounts: Map<Long, AccountTokens> = emptyMap(),
        val secrets: Map<String, String> = emptyMap(),
    )
}
