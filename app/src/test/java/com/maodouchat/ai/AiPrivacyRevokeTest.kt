package com.maodouchat.ai

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.messaging.AiPrivacyKeys
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 「撤销本机 AI 授权」必须把同一屏里一键开启的所有能力一起关掉。
 * 旧实现只清 consent / userEnabled / localSafety：自动翻译和图片 OCR 的账号级开关
 * 仍是 true，用户下次重新授权（甚至只重新打开总开关）时会静默恢复这两项后台处理。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AiPrivacyRevokeTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(any()) } returns mockk(relaxed = true) {
            every { getUserId() } returns "user-1"
        }
        app.getSharedPreferences(AiPrivacyKeys.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        app.getSharedPreferences("image_ocr_prefs", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @After
    fun tearDown() {
        unmockkObject(TokenManager.Companion)
    }

    @Test
    fun `revoke clears every capability enabled by enable all defaults`() {
        AiPrivacyPreferences.enableAllDefaults(app)
        assertTrue(AiPrivacyPreferences.consentAccepted(app))
        assertTrue(AiPrivacyPreferences.userEnabled(app))
        assertTrue(AiPrivacyPreferences.localSafetyEnabled(app))
        assertTrue(AiPrivacyPreferences.autoTranslateIncoming(app))
        assertTrue(ImageOcrPreferences.isEnabled(app))

        AiPrivacyPreferences.revoke(app)

        assertFalse(AiPrivacyPreferences.consentAccepted(app))
        assertFalse(AiPrivacyPreferences.userEnabled(app))
        assertFalse(AiPrivacyPreferences.localSafetyEnabled(app))
        assertFalse(AiPrivacyPreferences.autoTranslateIncoming(app))
        assertFalse(ImageOcrPreferences.isEnabled(app))
    }
}
