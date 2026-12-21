package com.maodouchat.watermark

import android.content.SharedPreferences
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatermarkKeyStoreTest {

    @Test
    fun `active keyId is generated once and stays stable`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkKeyStore(prefsProvider = { prefs })

        assertNull(store.getActiveKeyId())
        val first = store.getOrCreateActiveKeyId()
        assertNotNull(first)
        assertTrue(first.startsWith("w1-"))
        assertEquals(first, store.getActiveKeyId())
        assertEquals(first, store.getOrCreateActiveKeyId())
    }

    @Test
    fun `getOrCreateKey returns stable non empty 32 byte key and defensive copies`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkKeyStore(prefsProvider = { prefs })

        val first = store.getOrCreateKey("w1-001")
        assertNotNull(first)
        assertEquals(WatermarkKeyStore.KEY_BYTES, first.size)
        assertTrue(first.any { it != 0.toByte() })

        val snapshot = first.copyOf()
        // Mutating caller copy must not corrupt stored key
        first.fill(0)

        val second = store.getOrCreateKey("w1-001")
        assertNotNull(second)
        assertContentEquals(snapshot, second)
        assertContentEquals(snapshot, store.getKey("w1-001"))
    }

    @Test
    fun `different keyIds receive distinct keys`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkKeyStore(prefsProvider = { prefs })

        val keyA = assertNotNull(store.getOrCreateKey("w1-alpha"))
        val keyB = assertNotNull(store.getOrCreateKey("w1-beta"))
        assertFalse(keyA.contentEquals(keyB))
        assertContentEquals(keyA, store.getKey("w1-alpha"))
        assertContentEquals(keyB, store.getKey("w1-beta"))
    }

    @Test
    fun `getKey returns null without creating key for unknown keyId`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkKeyStore(prefsProvider = { prefs })

        assertNull(store.getKey("w1-missing"))
        assertNull(store.getOrCreateKey(""))
        assertNull(store.getOrCreateKey("   "))
        assertNull(store.getKey("   "))
        assertEquals(0, prefs.all.size)
    }

    @Test
    fun `unavailable prefs or failed commit fails closed returning null`() {
        val brokenStore = WatermarkKeyStore(prefsProvider = { error("keystore locked") })
        assertNull(brokenStore.getActiveKeyId())
        assertNull(brokenStore.getOrCreateActiveKeyId())
        assertNull(brokenStore.getOrCreateKey("w1-a"))
        assertNull(brokenStore.getKey("w1-a"))

        val failingCommitPrefs = InMemorySharedPreferences(commitSucceeds = false)
        val noWriteStore = WatermarkKeyStore(prefsProvider = { failingCommitPrefs })
        assertNull(noWriteStore.getOrCreateActiveKeyId())
        assertNull(noWriteStore.getOrCreateKey("w1-a"))
        assertNotEquals("w1-a", noWriteStore.getActiveKeyId())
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
