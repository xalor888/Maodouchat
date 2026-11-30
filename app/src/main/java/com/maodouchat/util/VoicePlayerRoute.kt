package com.maodouchat.util

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/**
 * 语音播放的输出路由策略（纯逻辑，供单测覆盖）。
 *
 * 背景：Android 的 `AudioManager.setSpeakerphoneOn` **只在 MODE_IN_COMMUNICATION 下生效**。
 * 此前「扬声器」分支写的是 `MODE_NORMAL + isSpeakerphoneOn = false`——系统忽略 speakerphone
 * 开关，媒体流仍从听筒输出：气泡上的 S/T 文案变了，实际输出设备没变。
 *
 * 因此两条路由都挂在 MODE_IN_COMMUNICATION 上，只用 speakerphone 开关区分听筒/扬声器；
 * Android 11+ 再用 `setCommunicationDevice` 精确指定内置听筒/扬声器，老系统走 deprecated 兜底。
 */
internal data class VoicePlayerRoute(
    /** AudioManager.mode：两条路由都是 MODE_IN_COMMUNICATION，speakerphone 开关才被系统认。 */
    val mode: Int,
    /** speakerphone 开关：扬声器=true，听筒=false。 */
    val speakerphoneEnabled: Boolean,
    /** Android 11+ `setCommunicationDevice` 的设备类型；null 表示交给系统默认。 */
    val communicationDeviceType: Int?,
)

internal object VoicePlayerRoutePolicy {
    fun decide(earpiece: Boolean): VoicePlayerRoute = VoicePlayerRoute(
        mode = AudioManager.MODE_IN_COMMUNICATION,
        speakerphoneEnabled = !earpiece,
        communicationDeviceType = if (earpiece) {
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        } else {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        },
    )
}

/**
 * Android 11+ 用 `setCommunicationDevice` 精确指定内置听筒/扬声器；老系统走 deprecated 兜底
 * （`isSpeakerphoneOn`），因此这里只在 API 31+ 生效。
 *
 * 找不到对应设备时退回 `clearCommunicationDevice()`，让系统自己选默认输出——
 * 宁可回到系统默认，也不要把语音钉在一个不存在的设备上导致无声。
 */
internal fun AudioManager.applyCommunicationDevice(type: Int?) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val target = type?.let { want -> availableCommunicationDevices.firstOrNull { it.type == want } }
    if (target != null) setCommunicationDevice(target) else clearCommunicationDevice()
}
