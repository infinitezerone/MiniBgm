package com.infinitezerone.minibgm.core.testing.repository

import com.infinitezerone.minibgm.core.data.repository.SettingsRepository
import com.infinitezerone.minibgm.core.data.repository.UserSettings
import com.infinitezerone.minibgm.core.model.AiConfig
import com.infinitezerone.minibgm.core.model.AiConfigProfile
import com.infinitezerone.minibgm.core.model.SyncInterval
import com.infinitezerone.minibgm.core.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

class FakeSettingsRepository(
    initialSettings: UserSettings = UserSettings(),
) : SettingsRepository {
    private val settingsState = MutableStateFlow(initialSettings)

    var setSyncIntervalCallCount: Int = 0
        private set
    var setAiringReminderEnabledCallCount: Int = 0
        private set
    var setAiConfigCallCount: Int = 0
        private set
    var setThemeModeCallCount: Int = 0
        private set
    var setDynamicColorCallCount: Int = 0
        private set
    var setShowBottomAiButtonCallCount: Int = 0
        private set
    var setCommentSortOrderCallCount: Int = 0
        private set
    var setShowRestrictedContentCallCount: Int = 0
        private set

    fun setSettings(settings: UserSettings) {
        settingsState.value = settings
    }

    override val settings: Flow<UserSettings> = settingsState

    override val aiConfig: Flow<AiConfig> = settingsState.map { it.aiConfig }

    override suspend fun setSyncInterval(interval: SyncInterval) {
        setSyncIntervalCallCount++
        settingsState.value = settingsState.value.copy(syncInterval = interval)
    }

    override suspend fun setAiringReminderEnabled(enabled: Boolean) {
        setAiringReminderEnabledCallCount++
        settingsState.value = settingsState.value.copy(airingReminderEnabled = enabled)
    }

    override suspend fun setAiringPreAirEnabled(enabled: Boolean) {
        settingsState.value = settingsState.value.copy(airingPreAirEnabled = enabled)
    }

    override suspend fun setAiringBingeFinaleEnabled(enabled: Boolean) {
        settingsState.value = settingsState.value.copy(airingBingeFinaleEnabled = enabled)
    }

    override suspend fun setNotifyBeforeAirMinutes(minutes: Int) {
        settingsState.value = settingsState.value.copy(notifyBeforeAirMinutes = minutes)
    }

    override suspend fun setAiringNotificationOffsetMinutes(offsetMinutes: Int) {
        val clamped = offsetMinutes.coerceIn(-60, 120)
        settingsState.value =
            settingsState.value.copy(
                airingNotificationOffsetMinutes = clamped,
                notifyBeforeAirMinutes = if (clamped < 0) -clamped else 0,
                airDelayOffsetMinutes = if (clamped > 0) clamped else 0,
            )
    }

    override suspend fun setThemeMode(mode: ThemeMode) {
        setThemeModeCallCount++
        settingsState.value = settingsState.value.copy(themeMode = mode)
    }

    override suspend fun setDynamicColor(enabled: Boolean) {
        setDynamicColorCallCount++
        settingsState.value = settingsState.value.copy(dynamicColor = enabled)
    }

    override val showBottomAiButton: Flow<Boolean> = settingsState.map { it.showBottomAiButton }

    override suspend fun setShowBottomAiButton(enabled: Boolean) {
        setShowBottomAiButtonCallCount++
        settingsState.value = settingsState.value.copy(showBottomAiButton = enabled)
    }

    override suspend fun setCommentSortOrder(sortKey: String) {
        setCommentSortOrderCallCount++
        settingsState.value = settingsState.value.copy(commentSortOrder = sortKey)
    }

    override suspend fun setShowRestrictedContent(enabled: Boolean) {
        setShowRestrictedContentCallCount++
        settingsState.value = settingsState.value.copy(showRestrictedContent = enabled)
    }

    override suspend fun setAiConfig(config: AiConfig) {
        setAiConfigCallCount++
        settingsState.value = settingsState.value.copy(aiConfig = config)
    }

    private val aiProfilesState = MutableStateFlow<List<AiConfigProfile>>(emptyList())
    private val activeAiProfileIdState = MutableStateFlow("")

    override val aiConfigProfiles: Flow<List<AiConfigProfile>> = aiProfilesState

    override val activeAiProfileId: Flow<String> = activeAiProfileIdState

    override suspend fun saveAiConfigProfile(profile: AiConfigProfile) {
        val current = aiProfilesState.value.filterNot { it.id == profile.id }
        aiProfilesState.value = current + profile
    }

    override suspend fun activateAiConfigProfile(profileId: String) {
        val profile = aiProfilesState.value.firstOrNull { it.id == profileId } ?: return
        settingsState.value = settingsState.value.copy(aiConfig = profile.config)
        activeAiProfileIdState.value = profileId
    }

    override suspend fun deleteAiConfigProfile(profileId: String) {
        aiProfilesState.value = aiProfilesState.value.filterNot { it.id == profileId }
        if (activeAiProfileIdState.value == profileId) {
            activeAiProfileIdState.value = ""
        }
    }

    /** 直接注入 AI 配置方案池（供 ViewModel 测试构造场景） */
    fun setAiProfiles(profiles: List<AiConfigProfile>) {
        aiProfilesState.value = profiles
    }

    override val airDelayOffsetMinutes: Flow<Int> = settingsState.map { it.airDelayOffsetMinutes }

    override suspend fun setAirDelayOffsetMinutes(minutes: Int) {
        settingsState.value = settingsState.value.copy(airDelayOffsetMinutes = minutes)
    }

    private val developerSettingsState =
        MutableStateFlow(
            com.infinitezerone.minibgm.core.model
                .DeveloperSettings(),
        )
    override val developerSettings: Flow<com.infinitezerone.minibgm.core.model.DeveloperSettings> = developerSettingsState

    override val isAiAssistantEnabled: Flow<Boolean> = developerSettingsState.map { it.isAiAssistantEffective }

    override val featureCapabilities: Flow<com.infinitezerone.minibgm.core.model.FeatureCapabilities> =
        developerSettingsState.map {
            com.infinitezerone.minibgm.core.model.FeatureCapabilities(
                isAiAssistantEnabled = it.isAiAssistantEffective,
            )
        }

    fun setDeveloperSettings(settings: com.infinitezerone.minibgm.core.model.DeveloperSettings) {
        developerSettingsState.value = settings
    }

    override suspend fun setDeveloperModeEnabled(enabled: Boolean) {
        developerSettingsState.value = developerSettingsState.value.copy(isDeveloperModeEnabled = enabled)
    }

    override suspend fun setDevOverrideEnableAi(enabled: Boolean?) {
        developerSettingsState.value = developerSettingsState.value.copy(enableAiOverride = enabled)
    }

    override suspend fun setDevVerboseLogging(enabled: Boolean) {
        developerSettingsState.value = developerSettingsState.value.copy(verboseLoggingEnabled = enabled)
    }

    override suspend fun setDevCustomMirrorPrefix(prefix: String) {
        developerSettingsState.value = developerSettingsState.value.copy(customMirrorPrefixOverride = prefix.trim())
    }
}
