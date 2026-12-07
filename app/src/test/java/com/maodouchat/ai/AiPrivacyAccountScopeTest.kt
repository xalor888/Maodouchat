package com.maodouchat.ai

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.messaging.AiPrivacyKeys
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 老设备级 AI 同意键迁移：升级后只有首次登录的账号继承旧值，
 * 已存在的账号级键不被覆盖，旧键在迁移后清掉且只迁一次。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AiPrivacyAccountScopeTest {

    private lateinit var prefs: android.content.SharedPreferences

    @Before
    fun setUp() {
        prefs = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences("ai-account-scope-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
    }

    @Test
    fun `legacy device keys move to the first account and are removed`() {
        prefs.edit()
            .putBoolean(AiPrivacyKeys.CONSENT, true)
            .putBoolean(AiPrivacyKeys.LOCAL_SAFETY, true)
            .putStringSet(AiPrivacyKeys.DISMISSED_SAFETY_IDS, setOf("s1", "s2"))
            .commit()

        AiPrivacyAccountScope.migrateLegacy(prefs, "u1")

        assertTrue(prefs.getBoolean(AiPrivacyKeys.scopedKey(AiPrivacyKeys.CONSENT, "u1"), false))
        assertTrue(prefs.getBoolean(AiPrivacyKeys.scopedKey(AiPrivacyKeys.LOCAL_SAFETY, "u1"), false))
        assertEquals(
            setOf("s1", "s2"),
            prefs.getStringSet(AiPrivacyKeys.scopedKey(AiPrivacyKeys.DISMISSED_SAFETY_IDS, "u1"), emptySet()),
        )
        assertFalse(prefs.contains(AiPrivacyKeys.CONSENT))
        assertTrue(prefs.getBoolean(AiPrivacyKeys.scopedKey(AiPrivacyKeys.MIGRATED, "u1"), false))
    }

    @Test
    fun `existing scoped values win over legacy values`() {
        prefs.edit()
            .putBoolean(AiPrivacyKeys.CONSENT, true)
            .putBoolean(AiPrivacyKeys.scopedKey(AiPrivacyKeys.CONSENT, "u1"), false)
            .commit()

        AiPrivacyAccountScope.migrateLegacy(prefs, "u1")

        assertFalse(prefs.getBoolean(AiPrivacyKeys.scopedKey(AiPrivacyKeys.CONSENT, "u1"), true))
    }

    @Test
    fun `second account does not inherit after first migration`() {
        prefs.edit().putBoolean(AiPrivacyKeys.CONSENT, true).commit()
        AiPrivacyAccountScope.migrateLegacy(prefs, "u1")

        AiPrivacyAccountScope.migrateLegacy(prefs, "u2")

        assertFalse(prefs.getBoolean(AiPrivacyKeys.scopedKey(AiPrivacyKeys.CONSENT, "u2"), false))
        assertTrue(prefs.getBoolean(AiPrivacyKeys.scopedKey(AiPrivacyKeys.CONSENT, "u1"), false))
    }
}
