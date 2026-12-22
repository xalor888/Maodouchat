package com.maodouchat.watermark

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.watermark.TextWatermarkDecoder
import com.maodouchat.domain.messaging.SessionSnapshot
import com.maodouchat.session.CurrentSession
import com.maodouchat.util.TextWatermarkPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TextWatermarkPolicyFactoryTest {

    private lateinit var context: Context
    private var previousOverride: (() -> SessionSnapshot)? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("chat_display_settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        previousOverride = CurrentSession.override
        CurrentSession.override = { SessionSnapshot(token = "tok", userId = "alice") }
    }

    @After
    fun tearDown() {
        CurrentSession.override = previousOverride
    }

    @Test
    fun `returns null when switch is off`() {
        assertNull(TextWatermarkPolicyFactory.create(context))

        var keyStoreCreated = 0
        val policy = TextWatermarkPolicyFactory.create(
            context = context,
            isEnabled = { false },
            keyIdProvider = { error("keyIdProvider must not be called when disabled") },
            keyStoreFactory = {
                keyStoreCreated += 1
                WatermarkKeyStore(prefsProvider = { InMemorySharedPreferences() })
            },
        )
        assertNull(policy)
        assertEquals(0, keyStoreCreated)
    }

    @Test
    fun `returns enabled policy with non-blank keyId when switch is on`() {
        TextWatermarkPreferences.setEnabled(context, true)

        val policy = TextWatermarkPolicyFactory.create(context)
        assertNotNull(policy)
        policy!!
        assertTrue(policy.enabled)
        assertTrue(policy.keyId.isNotBlank())
        assertTrue(policy.keyId.startsWith("w1-"))
    }

    @Test
    fun `creates keyStore lazily on first outbound embed and reuses it`() {
        var enabled = true
        var keyStoreCreated = 0
        val keyPrefs = InMemorySharedPreferences()
        val keyStore = WatermarkKeyStore(prefsProvider = { keyPrefs })

        val policy = TextWatermarkPolicyFactory.create(
            context = context,
            isEnabled = { enabled },
            keyIdProvider = { "w1-lazy0001" },
            keyStoreFactory = {
                keyStoreCreated += 1
                keyStore
            },
        )
        assertNotNull(policy)
        policy!!
        assertEquals(0, keyStoreCreated)

        // Non-text messages must not trigger lazy Keystore creation either.
        val imageBody = "image-url"
        assertEquals(imageBody, policy.embed(imageBody, MessageType.IMAGE, "alice"))
        assertEquals(0, keyStoreCreated)

        // First text message triggers Keystore creation once and embeds decodable mw/1 payload.
        val firstPlain = "你好，溯源水印"
        val firstEmbedded = policy.embed(firstPlain, MessageType.TEXT, "alice")
        assertEquals(1, keyStoreCreated)
        assertNotEquals(firstPlain, firstEmbedded)

        val key = keyStore.getKey("w1-lazy0001")
        assertNotNull(key)
        val decoded = TextWatermarkDecoder.extractReversible(firstEmbedded, key!!)
        assertNotNull(decoded)
        assertEquals("alice", decoded!!.senderId)
        assertEquals("w1-lazy0001", decoded.keyId)

        // Second send reuses cached keyStore without recreating it.
        val secondPlain = "第二条消息"
        val secondEmbedded = policy.embed(secondPlain, MessageType.TEXT, "alice")
        assertEquals(1, keyStoreCreated)
        assertNotEquals(secondPlain, secondEmbedded)

        // Disabling the switch stops embedding immediately and retains the stored key.
        enabled = false
        val thirdPlain = "关闭后的消息"
        assertEquals(thirdPlain, policy.embed(thirdPlain, MessageType.TEXT, "alice"))
        assertNotNull(keyStore.getKey("w1-lazy0001"))
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            if (key != null && data.containsKey(key)) data[key] as? String else defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = defValue
        override fun getLong(key: String?, defValue: Long): Long = defValue
        override fun getFloat(key: String?, defValue: Float): Float = defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue
        override fun contains(key: String?): Boolean = key != null && data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = this
            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) removals += key
            }
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean {
                if (clearAll) data.clear()
                removals.forEach(data::remove)
                data.putAll(pending)
                return true
            }
            override fun apply() {
                commit()
            }
        }
    }
}
