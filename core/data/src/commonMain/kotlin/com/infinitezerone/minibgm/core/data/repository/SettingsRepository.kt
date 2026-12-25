package com.infinitezerone.minibgm.core.data.repository

import com.infinitezerone.minibgm.core.common.SecureSecretStore
import com.infinitezerone.minibgm.core.datastore.UserPreferencesDataSource
import com.infinitezerone.minibgm.core.model.AiConfig
import com.infinitezerone.minibgm.core.model.AiConfigProfile
import com.infinitezerone.minibgm.core.model.DeveloperSettings
import com.infinitezerone.minibgm.core.model.FeatureCapabilities
import com.infinitezerone.minibgm.core.model.SyncInterval
import com.infinitezerone.minibgm.core.model.ThemeMode
import com.infinitezerone.minibgm.core.network.BgmHttpClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

/** 当前生效的 AI 密钥在加密库中的键；方案池密钥用 `ai.profile.<id>.apiKey` */
private const val AI_ACTIVE_KEY = "ai.active.apiKey"

/**
 * 面向 UI 的用户设置投影：仅包含展示与行为偏好，不含登录态与账号数据
 * （后者属 [AuthRepository]）。feature 层经此仓库读写偏好，
 * 严禁直接依赖 :core:datastore。
 */
data class UserSettings(
    val syncInterval: SyncInterval = SyncInterval.WEEKLY,
    val bangumiDataLastSyncTimestamp: Long = 0L,
    val airingReminderEnabled: Boolean = true,
    val airingPreAirEnabled: Boolean = true,
    val airingBingeFinaleEnabled: Boolean = true,
    val notifyBeforeAirMinutes: Int = 15,
    val airDelayOffsetMinutes: Int = 0,
    val airingNotificationOffsetMinutes: Int = -15,
    val aiConfig: AiConfig = AiConfig(),
    /** 主题模式：跟随系统 / 强制亮色 / 强制深色 */
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Material You 动态取色（minSdk 31 恒可用） */
    val dynamicColor: Boolean = false,
    /** 是否在主界面底部导航栏旁显示独立 AI 助手入口按钮 */
    val showBottomAiButton: Boolean = true,
    /** 吐槽/评论排序偏好（hot / asc / desc；评论区共用同一条偏好；空串按各页默认） */
    val commentSortOrder: String = "",
    val showRestrictedContent: Boolean = false,
)

interface SettingsRepository {
    val settings: Flow<UserSettings>
    val aiConfig: Flow<AiConfig>
    val airDelayOffsetMinutes: Flow<Int>

    suspend fun setSyncInterval(interval: SyncInterval)

    /** 开播提醒总开关（通知权限的授予与否由 UI 层请求） */
    suspend fun setAiringReminderEnabled(enabled: Boolean)

    /** 单集开播即时提醒子开关 */
    suspend fun setAiringPreAirEnabled(enabled: Boolean)

    /** 囤番完结开播提醒子开关 */
    suspend fun setAiringBingeFinaleEnabled(enabled: Boolean)

    /** 单集临近提醒提前时间量（分钟） */
    suspend fun setNotifyBeforeAirMinutes(minutes: Int)

    /** 单集提醒时机相对开播时刻的偏移量（分钟，负数提前，0准时，正数延后） */
    suspend fun setAiringNotificationOffsetMinutes(offsetMinutes: Int)

    /** 主题模式：跟随系统 / 强制亮色 / 强制深色 */
    suspend fun setThemeMode(mode: ThemeMode)

    /** Material You 动态取色开关 */
    suspend fun setDynamicColor(enabled: Boolean)

    /** 是否在主界面底部导航栏旁显示独立 AI 助手入口按钮 */
    val showBottomAiButton: Flow<Boolean>

    /** 设置是否在主界面底部导航栏旁显示独立 AI 助手入口按钮 */
    suspend fun setShowBottomAiButton(enabled: Boolean)

    /** 记录吐槽/评论排序偏好（hot / asc / desc） */
    suspend fun setCommentSortOrder(sortKey: String)

    suspend fun setShowRestrictedContent(enabled: Boolean)

    /** 更新 AI 服务配置 */
    suspend fun setAiConfig(config: AiConfig)

    /** 已保存的 AI 配置方案池（命名快照，供多套端点/密钥快速切换） */
    val aiConfigProfiles: Flow<List<AiConfigProfile>>

    /** 当前启用的方案 id；空串表示未启用任何方案（生效配置仍以 aiConfig 为准） */
    val activeAiProfileId: Flow<String>

    /** 保存 AI 配置方案：同 id 覆盖、新 id 追加 */
    suspend fun saveAiConfigProfile(profile: AiConfigProfile)

    /**
     * 启用指定方案：把方案配置写回当前生效配置（aiConfig 四字段）并记录启用标记。
     * 未知 id 是 no-op——启用动作不允许凭空产生配置。
     */
    suspend fun activateAiConfigProfile(profileId: String)

    /** 删除方案；若删除的是启用中的方案，仅清除启用标记（生效配置保留，不产生行为回退） */
    suspend fun deleteAiConfigProfile(profileId: String)

    suspend fun setAirDelayOffsetMinutes(minutes: Int)

    /** 运行时开发者调试设置只读流 */
    val developerSettings: Flow<DeveloperSettings>

    /** 动态判断当前 AI 助手是否启用（结合编译期默认与开发者动态覆写） */
    val isAiAssistantEnabled: Flow<Boolean>

    /** 应用全局特性能力开关集只读流（单一真源） */
    val featureCapabilities: Flow<FeatureCapabilities>

    /** 设置开发者模式激活状态 */
    suspend fun setDeveloperModeEnabled(enabled: Boolean)

    /** 设置 AI 助手功能开关覆写（null = 恢复默认） */
    suspend fun setDevOverrideEnableAi(enabled: Boolean?)

    /** 设置详细网络与调试日志开关 */
    suspend fun setDevVerboseLogging(enabled: Boolean)

    /** 设置自定义加速镜像前缀覆写 */
    suspend fun setDevCustomMirrorPrefix(prefix: String)
}

internal class SettingsRepositoryImpl(
    private val userPreferences: UserPreferencesDataSource,
    private val secureSecretStore: SecureSecretStore,
) : SettingsRepository {
    private val json = BgmHttpClient.jsonConfig

    override val settings: Flow<UserSettings> =
        combine(userPreferences.userPreferences, secureSecretStore.observeSecrets()) { prefs, secrets ->
            UserSettings(
                syncInterval = prefs.syncInterval,
                bangumiDataLastSyncTimestamp = prefs.bangumiDataLastSyncTimestamp,
                airingReminderEnabled = prefs.airingReminderEnabled,
                airingPreAirEnabled = prefs.airingPreAirEnabled,
                airingBingeFinaleEnabled = prefs.airingBingeFinaleEnabled,
                notifyBeforeAirMinutes = prefs.notifyBeforeAirMinutes,
                airDelayOffsetMinutes = prefs.airDelayOffsetMinutes,
                airingNotificationOffsetMinutes = prefs.airingNotificationOffsetMinutes,
                aiConfig =
                    AiConfig(
                        endpoint = prefs.aiEndpoint,
                        apiKey = secrets[AI_ACTIVE_KEY].orEmpty(),
                        model = prefs.aiModel,
                        provider = prefs.aiProvider,
                    ),
                themeMode = prefs.themeMode,
                dynamicColor = prefs.dynamicColor,
                showBottomAiButton = prefs.showBottomAiButton,
                commentSortOrder = prefs.commentSortOrder,
                showRestrictedContent = prefs.showRestrictedContent,
            )
        }

    override val aiConfig: Flow<AiConfig> =
        combine(userPreferences.userPreferences, secureSecretStore.observeSecrets()) { prefs, secrets ->
            AiConfig(
                endpoint = prefs.aiEndpoint,
                apiKey = secrets[AI_ACTIVE_KEY].orEmpty(),
                model = prefs.aiModel,
                provider = prefs.aiProvider,
            )
        }

    override val airDelayOffsetMinutes: Flow<Int> =
        userPreferences.userPreferences.map { it.airDelayOffsetMinutes }

    override suspend fun setSyncInterval(interval: SyncInterval) {
        userPreferences.setSyncInterval(interval)
    }

    override suspend fun setAiringReminderEnabled(enabled: Boolean) {
        userPreferences.setAiringReminderEnabled(enabled)
    }

    override suspend fun setAiringPreAirEnabled(enabled: Boolean) {
        userPreferences.setAiringPreAirEnabled(enabled)
    }

    override suspend fun setAiringBingeFinaleEnabled(enabled: Boolean) {
        userPreferences.setAiringBingeFinaleEnabled(enabled)
    }

    override suspend fun setNotifyBeforeAirMinutes(minutes: Int) {
        userPreferences.setNotifyBeforeAirMinutes(minutes)
    }

    override suspend fun setAiringNotificationOffsetMinutes(offsetMinutes: Int) {
        userPreferences.setAiringNotificationOffsetMinutes(offsetMinutes)
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        userPreferences.setThemeMode(mode)
    }

    override suspend fun setDynamicColor(enabled: Boolean) {
        userPreferences.setDynamicColor(enabled)
    }

    override val showBottomAiButton: Flow<Boolean> =
        userPreferences.userPreferences.map { it.showBottomAiButton }

    override suspend fun setShowBottomAiButton(enabled: Boolean) {
        userPreferences.setShowBottomAiButton(enabled)
    }

    override suspend fun setCommentSortOrder(sortKey: String) {
        userPreferences.setCommentSortOrder(sortKey)
    }

    override suspend fun setShowRestrictedContent(enabled: Boolean) {
        userPreferences.setShowRestrictedContent(enabled)
    }

    override suspend fun setAiConfig(config: AiConfig) {
        userPreferences.setAiConfig(
            endpoint = config.endpoint,
            model = config.model,
            provider = config.provider,
        )
        secureSecretStore.setSecret(AI_ACTIVE_KEY, config.apiKey)
    }

    private val aiProfilesWriteMutex = Mutex()

    private fun decodeAiProfiles(raw: String): List<AiConfigProfile> =
        if (raw.isBlank()) {
            emptyList()
        } else {
            runCatching {
                json.decodeFromString<List<AiConfigProfile>>(raw)
            }.getOrDefault(emptyList())
        }

    override val aiConfigProfiles: Flow<List<AiConfigProfile>> =
        combine(userPreferences.userPreferences, secureSecretStore.observeSecrets()) { prefs, secrets ->
            decodeAiProfiles(prefs.aiConfigProfilesJson).map { profile ->
                profile.copy(config = profile.config.copy(apiKey = secrets[aiProfileSecretKey(profile.id)].orEmpty()))
            }
        }

    override val activeAiProfileId: Flow<String> =
        userPreferences.userPreferences.map { prefs ->
            prefs.aiActiveProfileId
        }

    override suspend fun saveAiConfigProfile(profile: AiConfigProfile) {
        aiProfilesWriteMutex.withLock {
            val current = decodeAiProfiles(userPreferences.userPreferences.first().aiConfigProfilesJson)
            // 方案池 JSON 只存非密钥字段，密钥单独进加密库
            val sanitized = profile.copy(config = profile.config.copy(apiKey = ""))
            val updated = current.filterNot { it.id == profile.id }.map { it.copy(config = it.config.copy(apiKey = "")) } + sanitized
            userPreferences.setAiConfigProfilesJson(json.encodeToString(updated))
            secureSecretStore.setSecret(aiProfileSecretKey(profile.id), profile.config.apiKey)
        }
    }

    override suspend fun activateAiConfigProfile(profileId: String) {
        val profile =
            decodeAiProfiles(userPreferences.userPreferences.first().aiConfigProfilesJson)
                .firstOrNull { it.id == profileId } ?: return
        userPreferences.setAiConfig(
            endpoint = profile.config.endpoint,
            model = profile.config.model,
            provider = profile.config.provider,
        )
        secureSecretStore.setSecret(AI_ACTIVE_KEY, secureSecretStore.getSecret(aiProfileSecretKey(profileId)).orEmpty())
        userPreferences.setAiActiveProfileId(profileId)
    }

    override suspend fun deleteAiConfigProfile(profileId: String) {
        aiProfilesWriteMutex.withLock {
            val prefs = userPreferences.userPreferences.first()
            val current = decodeAiProfiles(prefs.aiConfigProfilesJson)
            if (current.none { it.id == profileId }) return@withLock
            userPreferences.setAiConfigProfilesJson(
                json.encodeToString(
                    current.filterNot { it.id == profileId }.map { it.copy(config = it.config.copy(apiKey = "")) },
                ),
            )
            secureSecretStore.removeSecret(aiProfileSecretKey(profileId))
            if (prefs.aiActiveProfileId == profileId) {
                userPreferences.setAiActiveProfileId("")
            }
        }
    }

    private fun aiProfileSecretKey(profileId: String): String = "ai.profile.$profileId.apiKey"

    override suspend fun setAirDelayOffsetMinutes(minutes: Int) {
        userPreferences.setAirDelayOffsetMinutes(minutes)
    }

    override val developerSettings: Flow<DeveloperSettings> =
        userPreferences.userPreferences.map { prefs ->
            DeveloperSettings(
                isDeveloperModeEnabled = prefs.developerModeEnabled,
                enableAiOverride = prefs.devOverrideEnableAi,
                verboseLoggingEnabled = prefs.devVerboseLogging,
                customMirrorPrefixOverride = prefs.devCustomMirrorPrefix,
            )
        }

    override val isAiAssistantEnabled: Flow<Boolean> =
        userPreferences.userPreferences.map { prefs ->
            prefs.devOverrideEnableAi ?: true
        }

    override val featureCapabilities: Flow<FeatureCapabilities> =
        userPreferences.userPreferences.map { prefs ->
            FeatureCapabilities(
                isAiAssistantEnabled = prefs.devOverrideEnableAi ?: true,
            )
        }

    override suspend fun setDeveloperModeEnabled(enabled: Boolean) {
        userPreferences.setDeveloperModeEnabled(enabled)
    }

    override suspend fun setDevOverrideEnableAi(enabled: Boolean?) {
        userPreferences.setDevOverrideEnableAi(enabled)
    }

    override suspend fun setDevVerboseLogging(enabled: Boolean) {
        userPreferences.setDevVerboseLogging(enabled)
    }

    override suspend fun setDevCustomMirrorPrefix(prefix: String) {
        userPreferences.setDevCustomMirrorPrefix(prefix)
    }
}
