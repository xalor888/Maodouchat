package com.maodouchat.util

import android.media.AudioDeviceInfo
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePlayerRouteTest {
    @Test
    fun `speaker route turns the speakerphone on instead of clearing it`() {
        val route = VoicePlayerRoutePolicy.decide(earpiece = false)
        assertTrue("扬声器必须真的打开 speakerphone", route.speakerphoneEnabled)
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, route.communicationDeviceType)
    }

    @Test
    fun `earpiece route turns the speakerphone off`() {
        val route = VoicePlayerRoutePolicy.decide(earpiece = true)
        assertFalse(route.speakerphoneEnabled)
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, route.communicationDeviceType)
    }

    @Test
    fun `both routes stay in communication mode so the speakerphone switch is honored`() {
        // 回归：speakerphone 开关只在 MODE_IN_COMMUNICATION 下生效。扬声器分支此前用
        // MODE_NORMAL，系统忽略开关，于是「切扬声器」实际仍然走听筒。
        assertEquals(
            AudioManager.MODE_IN_COMMUNICATION,
            VoicePlayerRoutePolicy.decide(earpiece = false).mode,
        )
        assertEquals(
            AudioManager.MODE_IN_COMMUNICATION,
            VoicePlayerRoutePolicy.decide(earpiece = true).mode,
        )
    }
}
