package com.maodouchat.ui.screen.settings

import android.app.Application
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.domain.messaging.LanguageModeKind
import com.maodouchat.domain.messaging.ThemeAccentPolicy
import com.maodouchat.domain.messaging.ThemeModePolicy
import com.maodouchat.domain.messaging.ThemeStylePolicy
import com.maodouchat.domain.messaging.languageModeKind
import com.maodouchat.data.repository.ClientPrefsNetworkRepository
import com.maodouchat.core.model.ClientPrefsDto
import com.maodouchat.core.model.ClientPrefsUpdateRequest
import com.maodouchat.util.AppLocaleManager
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

internal fun GeneralSettingsViewModel.pullClientPrefsFromCloud() {
    val generation = ++clientPrefsPullGeneration
    clientPrefsPullJob?.cancel()
    val revisionAtStart = prefsRevision
    val ownerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
    if (!com.maodouchat.session.CurrentSession.hasSession() || ownerUserId.isBlank()) return
    val job = viewModelScope.launch {
        try {
            if (!isCurrentOwner(ownerUserId)) return@launch
            ClientPrefsNetworkRepository().prefs().onSuccess { remote ->
                if (
                    generation == clientPrefsPullGeneration &&
                    prefsRevision == revisionAtStart &&
                    isCurrentOwner(ownerUserId)
                ) {
                    applyRemotePrefs(remote)
                }
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (generation == clientPrefsPullGeneration && isCurrentOwner(ownerUserId)) {
                _uiState.update {
                    it.copy(infoMessage = SettingsServerErrorText.localize(error.message, R.string.error_operation_failed) { id -> text(id) })
                }
            }
        }
    }
    clientPrefsPullJob = job
    job.invokeOnCompletion {
        if (clientPrefsPullJob === job) clientPrefsPullJob = null
    }
}

internal fun GeneralSettingsViewModel.applyRemotePrefs(remote: ClientPrefsDto) {
    val context = getApplication<Application>()
    com.maodouchat.util.ClientPrefsSync.apply(context, remote)
    val theme = ThemeModePolicy.normalizeThemeMode(remote.themeMode)
    // 9.204：主题风格云端拉取——写入本地偏好（ThemePreferences 的 StateFlow 驱动全局重组）
    val themeStyle = ThemeStylePolicy.normalizeThemeStyle(remote.themeStyle)
    com.maodouchat.util.ThemePreferences.setStyle(context, themeStyle)
    val accentColor = ThemeAccentPolicy.normalizeThemeAccent(remote.accentColor)
    com.maodouchat.util.ThemePreferences.setAccent(context, accentColor)
    val language = when (languageModeKind(remote.languageMode, allowAliases = true)) {
        LanguageModeKind.CHINESE -> AppLocaleManager.MODE_CHINESE
        LanguageModeKind.ENGLISH -> AppLocaleManager.MODE_ENGLISH
        LanguageModeKind.SYSTEM -> AppLocaleManager.MODE_SYSTEM
    }
    val wallpaper = com.maodouchat.util.ChatAppearancePolicy.normalizeWallpaper(remote.chatWallpaper)
    val font = com.maodouchat.util.ChatAppearancePolicy.normalizeFontScale(remote.chatFontScale)
    _uiState.update {
        it.copy(
            themeMode = theme,
            themeStyle = themeStyle,
            accentColor = accentColor,
            languageMode = language,
            linkPreviewEnabled = remote.linkPreviewEnabled,
            unreadPriorityEnabled = remote.unreadPriorityEnabled,
            chatWallpaper = wallpaper.id,
            chatFontScale = font.id
        )
    }
}

internal fun GeneralSettingsViewModel.pushClientPrefs() {
    val generation = ++clientPrefsPushGeneration
    val ownerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
    if (!com.maodouchat.session.CurrentSession.hasSession() || ownerUserId.isBlank()) return
    viewModelScope.launch {
        try {
            clientPrefsPushMutex.withLock {
                if (generation != clientPrefsPushGeneration || !isCurrentOwner(ownerUserId)) {
                    return@withLock
                }
                val state = _uiState.value
                val request = ClientPrefsUpdateRequest(
                    themeMode = state.themeMode,
                    themeStyle = state.themeStyle,
                    accentColor = state.accentColor,
                    languageMode = state.languageMode,
                    chatWallpaper = state.chatWallpaper,
                    chatFontScale = state.chatFontScale,
                    linkPreviewEnabled = state.linkPreviewEnabled,
                    unreadPriorityEnabled = state.unreadPriorityEnabled
                )
                ClientPrefsNetworkRepository().putPrefs(request = request).onFailure { error ->
                    if (generation == clientPrefsPushGeneration && isCurrentOwner(ownerUserId)) {
                        _uiState.update {
                            it.copy(infoMessage = SettingsServerErrorText.localize(error.message, R.string.error_operation_failed) { id -> text(id) })
                        }
                    }
                }
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (generation == clientPrefsPushGeneration && isCurrentOwner(ownerUserId)) {
                _uiState.update {
                    it.copy(infoMessage = SettingsServerErrorText.localize(error.message, R.string.error_operation_failed) { id -> text(id) })
                }
            }
        }
    }
}
