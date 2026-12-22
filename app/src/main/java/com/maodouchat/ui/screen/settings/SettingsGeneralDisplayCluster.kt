package com.maodouchat.ui.screen.settings

import com.maodouchat.util.RuntimeFlags
import android.app.Application
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.domain.messaging.LanguageModeKind
import com.maodouchat.domain.messaging.languageModeKind
import com.maodouchat.util.AppLocaleManager
import com.maodouchat.util.TextWatermarkPreferences
import com.maodouchat.watermark.InboundWatermarkBadgeResolver
import com.maodouchat.watermark.WatermarkKeyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun GeneralSettingsViewModel.setLanguageMode(mode: String) {
    val context = getApplication<Application>()
    val normalized = when (languageModeKind(mode)) {
        LanguageModeKind.CHINESE -> AppLocaleManager.MODE_CHINESE
        LanguageModeKind.ENGLISH -> AppLocaleManager.MODE_ENGLISH
        LanguageModeKind.SYSTEM -> AppLocaleManager.MODE_SYSTEM
    }
    if (_uiState.value.languageMode == normalized) return
    prefsRevision++
    AppLocaleManager.setMode(context, normalized)
    _uiState.update { it.copy(languageMode = normalized) }
    pushClientPrefs()
}

internal fun GeneralSettingsViewModel.setLinkPreviewEnabled(enabled: Boolean) {
    if (_uiState.value.linkPreviewEnabled == enabled) return
    prefsRevision++
    val context = getApplication<Application>()
    com.maodouchat.util.LinkPreviewPreferences.setEnabled(context, enabled)
    if (!enabled) {
        com.maodouchat.util.LinkPreviewRepository.clear()
    }
    _uiState.update { it.copy(linkPreviewEnabled = enabled) }
    pushClientPrefs()
}

/**
 * 切换出站文本消息溯源水印（`mw/1`）开关。
 *
 * 关闭时**不会**删除本机水印密钥（密钥与活跃 `keyId` 是本机长期身份，重新开启后可继续沿用同一 `keyId`）。
 */
internal fun GeneralSettingsViewModel.setTextWatermarkEnabled(enabled: Boolean) {
    if (_uiState.value.textWatermarkEnabled == enabled) return
    prefsRevision++
    val context = getApplication<Application>()
    TextWatermarkPreferences.setEnabled(context, enabled)
    _uiState.update { it.copy(textWatermarkEnabled = enabled) }
    pushClientPrefs()
}

/**
 * 异步刷新当前活跃水印 `keyId`（避免在主线程触发 Android Keystore 同步 I/O）。
 * 优先取 [WatermarkKeyStore.getActiveKeyId]；尚未写入时回退到 [TextWatermarkPreferences.getActiveKeyId]。
 */
internal fun GeneralSettingsViewModel.refreshWatermarkKeyId() {
    val context = getApplication<Application>()
    viewModelScope.launch {
        val kid = withContext(Dispatchers.IO) {
            runCatching { WatermarkKeyStore.create(context).getActiveKeyId() }.getOrNull()
                ?: TextWatermarkPreferences.getActiveKeyId(context).takeIf { it.isNotBlank() }
        }
        _uiState.update { it.copy(watermarkKeyId = kid) }
    }
}

/**
 * 轮换当前活跃水印密钥：旧密钥保留用于历史验签，新密钥同步写入 [TextWatermarkPreferences] 并递增版本号，
 * 以便出站发送门面立即切换。
 */
internal fun GeneralSettingsViewModel.rotateWatermarkKey() {
    if (_uiState.value.watermarkKeyBusy) return
    val context = getApplication<Application>()
    _uiState.update { it.copy(watermarkKeyBusy = true) }
    viewModelScope.launch {
        try {
            val newKid = withContext(Dispatchers.IO) {
                val store = WatermarkKeyStore.create(context)
                val rotated = store.rotateActiveKey()
                if (rotated != null) {
                    TextWatermarkPreferences.setActiveKeyId(context, rotated)
                }
                rotated
            }
            if (newKid != null) {
                _uiState.update {
                    it.copy(
                        watermarkKeyId = newKid,
                        watermarkKeyBusy = false,
                        infoMessage = context.getString(R.string.general_watermark_rotate_done, newKid),
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        watermarkKeyBusy = false,
                        infoMessage = context.getString(R.string.error_operation_failed),
                    )
                }
            }
        } catch (error: CancellationException) {
            _uiState.update { it.copy(watermarkKeyBusy = false) }
            throw error
        }
    }
}

/**
 * 撤销当前活跃水印密钥：清除本机与对端命名空间材料并记入撤销列表，自动换用新密钥，
 * 同步更新 [TextWatermarkPreferences] 与接收侧徽标缓存（[InboundWatermarkBadgeResolver.notifyPeerKeyStored]）。
 */
internal fun GeneralSettingsViewModel.revokeActiveWatermarkKey() {
    if (_uiState.value.watermarkKeyBusy) return
    val context = getApplication<Application>()
    _uiState.update { it.copy(watermarkKeyBusy = true) }
    viewModelScope.launch {
        try {
            val (revoked, oldKid, nextKid) = withContext(Dispatchers.IO) {
                val store = WatermarkKeyStore.create(context)
                val currentKid = store.getActiveKeyId()
                    ?: TextWatermarkPreferences.getActiveKeyId(context).takeIf { it.isNotBlank() }
                if (currentKid == null) {
                    return@withContext Triple(false, null as String?, null as String?)
                }
                val didRevoke = store.revokeKey(currentKid)
                val rotatedKid = if (didRevoke) {
                    store.getOrCreateActiveKeyId()
                } else {
                    store.getActiveKeyId()
                }
                if (didRevoke) {
                    if (rotatedKid != null) {
                        TextWatermarkPreferences.setActiveKeyId(context, rotatedKid)
                    }
                    InboundWatermarkBadgeResolver.notifyPeerKeyStored()
                }
                Triple(didRevoke, currentKid, rotatedKid)
            }
            val message = when {
                oldKid == null -> context.getString(R.string.general_watermark_no_active_key)
                revoked && nextKid != null -> context.getString(R.string.general_watermark_revoke_done, oldKid, nextKid)
                revoked -> context.getString(R.string.general_watermark_revoke_done_no_next, oldKid)
                else -> context.getString(R.string.error_operation_failed)
            }
            _uiState.update {
                it.copy(
                    watermarkKeyId = nextKid ?: it.watermarkKeyId,
                    watermarkKeyBusy = false,
                    infoMessage = message,
                )
            }
        } catch (error: CancellationException) {
            _uiState.update { it.copy(watermarkKeyBusy = false) }
            throw error
        }
    }
}

internal fun GeneralSettingsViewModel.setUnreadPriorityEnabled(enabled: Boolean) {
    val context = getApplication<Application>()
    if (!RuntimeFlags.isEnabled(context, RuntimeFlags.UNREAD_PRIORITY)) {
        _uiState.update { it.copy(infoMessage = context.getString(R.string.unread_priority_disabled)) }
        return
    }
    if (_uiState.value.unreadPriorityEnabled == enabled) return
    prefsRevision++
    com.maodouchat.util.UnreadPriorityPreferences.setEnabled(context, enabled)
    _uiState.update { it.copy(unreadPriorityEnabled = enabled) }
    pushClientPrefs()
}

internal fun GeneralSettingsViewModel.setChatWallpaper(presetId: String) {
    val context = getApplication<Application>()
    if (!RuntimeFlags.isEnabled(context, RuntimeFlags.CHAT_WALLPAPER)) {
        _uiState.update { it.copy(infoMessage = context.getString(R.string.chat_wallpaper_disabled)) }
        return
    }
    val preset = com.maodouchat.util.ChatAppearancePolicy.normalizeWallpaper(presetId)
    if (_uiState.value.chatWallpaper == preset.id) return
    prefsRevision++
    com.maodouchat.util.ChatAppearancePreferences.setWallpaper(context, preset)
    _uiState.update { it.copy(chatWallpaper = preset.id) }
    pushClientPrefs()
}

internal fun GeneralSettingsViewModel.setChatFontScale(scaleId: String) {
    val context = getApplication<Application>()
    if (!RuntimeFlags.isEnabled(context, RuntimeFlags.CHAT_FONT_SCALE)) {
        _uiState.update { it.copy(infoMessage = context.getString(R.string.chat_font_scale_disabled)) }
        return
    }
    val scale = com.maodouchat.util.ChatAppearancePolicy.normalizeFontScale(scaleId)
    if (_uiState.value.chatFontScale == scale.id) return
    prefsRevision++
    com.maodouchat.util.ChatAppearancePreferences.setFontScale(context, scale)
    _uiState.update { it.copy(chatFontScale = scale.id) }
    pushClientPrefs()
}

internal fun GeneralSettingsViewModel.setMediaAutoDownloadMode(mode: String) {
    val context = getApplication<Application>()
    val normalized = com.maodouchat.util.MediaAutoDownloadPreferences.normalizeForWrite(mode)
    if (_uiState.value.mediaAutoDownloadMode == normalized) return
    prefsRevision++
    com.maodouchat.util.MediaAutoDownloadPreferences.setMode(context, normalized)
    _uiState.update { it.copy(mediaAutoDownloadMode = normalized) }
    pushClientPrefs()
}
