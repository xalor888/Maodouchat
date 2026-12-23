package com.maodouchat.watermark

import android.content.SharedPreferences
import com.maodouchat.core.watermark.WatermarkSignature
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatermarkSigningKeyStoreTest {

    @Test
    fun `first call generates a key pair and persists both halves`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkSigningKeyStore(prefsProvider = { prefs })

        assertNull(store.peekSigningKey(), "未初始化前不应有密钥")
        val key = assertNotNull(store.getOrCreateSigningKey())

        assertTrue(prefs.contains("signing_private_b64"))
        assertTrue(prefs.contains("signing_public_b64"))
        assertTrue(key.publicKeyDer.isNotEmpty())
    }

    @Test
    fun `subsequent calls reuse the same persisted key`() {
        val prefs = InMemorySharedPreferences()
        val first = assertNotNull(WatermarkSigningKeyStore(prefsProvider = { prefs }).getOrCreateSigningKey())
        val second = assertNotNull(WatermarkSigningKeyStore(prefsProvider = { prefs }).getOrCreateSigningKey())

        assertTrue(first.publicKeyDer.contentEquals(second.publicKeyDer), "重启后应复用同一公钥")
    }

    @Test
    fun `signature produced by stored private key verifies with stored public key`() {
        val prefs = InMemorySharedPreferences()
        val key = assertNotNull(WatermarkSigningKeyStore(prefsProvider = { prefs }).getOrCreateSigningKey())
        val payload = """{"id":"sender-1","ts":1700000000000,"kid":"w1-1a2b3c4d"}""".toByteArray()

        val signature = assertNotNull(WatermarkSignature.sign(key.privateKey, payload))

        assertTrue(WatermarkSignature.verify(key.publicKeyDer, payload, signature))
    }

    @Test
    fun `public key fingerprint is stable and matches the stored public key`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkSigningKeyStore(prefsProvider = { prefs })
        val key = assertNotNull(store.getOrCreateSigningKey())

        val fingerprint = assertNotNull(store.publicKeyFingerprint())
        assertEquals(WatermarkSignature.keyFingerprint(key.publicKeyDer), fingerprint)
        assertEquals(fingerprint, store.publicKeyFingerprint())
    }

    @Test
    fun `clear removes the key so a fresh one is generated afterwards`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkSigningKeyStore(prefsProvider = { prefs })
        val before = assertNotNull(store.getOrCreateSigningKey())

        assertTrue(store.clear())
        assertNull(store.peekSigningKey())
        val after = assertNotNull(store.getOrCreateSigningKey())
        assertTrue(!before.publicKeyDer.contentEquals(after.publicKeyDer), "清空后应生成不同密钥")
    }

    @Test
    fun `unavailable prefs degrade to null instead of throwing`() {
        val store = WatermarkSigningKeyStore(prefsProvider = { throw IllegalStateException("keystore unavailable") })

        assertNull(store.getOrCreateSigningKey())
        assertNull(store.peekSigningKey())
        assertNull(store.publicKeyFingerprint())
        assertTrue(!store.clear())
    }

    @Test
    fun `commit failure does not produce an unpersisted key`() {
        val prefs = InMemorySharedPreferences(commitSucceeds = false)
        val store = WatermarkSigningKeyStore(prefsProvider = { prefs })

        assertNull(store.getOrCreateSigningKey(), "持久化失败必须 fail-closed")
        assertNull(store.peekSigningKey())
    }

    private class InMemorySharedPreferences(
        private val commitSucceeds: Boolean = true,
    ) : SharedPreferences {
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
                if (!commitSucceeds) return false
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
