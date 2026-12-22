package com.maodouchat.watermark

import android.content.SharedPreferences
import com.maodouchat.core.watermark.ReversiblePayload
import com.maodouchat.core.watermark.TextWatermarkEncoder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatermarkKeyRotationTest {

    @Test
    fun `rotateActiveKey creates distinct kid keeps old key and updates active`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkKeyStore(prefsProvider = { prefs })

        val oldKid = assertNotNull(store.getOrCreateActiveKeyId())
        val oldKey = assertNotNull(store.getOrCreateKey(oldKid))

        val newKid = assertNotNull(store.rotateActiveKey())
        assertNotEquals(oldKid, newKid)
        assertTrue(newKid.matches(Regex("^w1-[0-9a-f]{8}$")))
        assertEquals(newKid, store.getActiveKeyId())

        val newKey = assertNotNull(store.getKey(newKid))
        assertEquals(WatermarkKeyStore.KEY_BYTES, newKey.size)
        assertFalse(oldKey.contentEquals(newKey))
        // Old key remains available for historical verification
        assertContentEquals(oldKey, store.getKey(oldKid))
        assertFalse(store.isRevoked(oldKid))
    }

    @Test
    fun `old watermark remains verifiable after rotateActiveKey`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkKeyStore(prefsProvider = { prefs })

        val oldKid = assertNotNull(store.getOrCreateActiveKeyId())
        val oldKey = assertNotNull(store.getOrCreateKey(oldKid))
        val payload = ReversiblePayload(
            senderId = "alice",
            timestampMs = 1_766_400_000_000L,
            keyId = oldKid,
        )
        val embedded = TextWatermarkEncoder.embedReversible("历史消息正文", payload, oldKey)

        val newKid = assertNotNull(store.rotateActiveKey())
        assertNotEquals(oldKid, newKid)

        val inspector = InboundTextWatermarkInspector(store)
        val inspection = assertNotNull(inspector.inspect(embedded))
        assertEquals("alice", inspection.senderId)
        assertEquals(1_766_400_000_000L, inspection.timestampMs)
        assertEquals(oldKid, inspection.keyId)
    }

    @Test
    fun `revokeKey on active kid rotates active erases key and fails verification`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkKeyStore(prefsProvider = { prefs })

        val oldKid = assertNotNull(store.getOrCreateActiveKeyId())
        val oldKey = assertNotNull(store.getOrCreateKey(oldKid))
        val payload = ReversiblePayload(
            senderId = "alice",
            timestampMs = 1_766_400_001_000L,
            keyId = oldKid,
        )
        val embedded = TextWatermarkEncoder.embedReversible("将被撤销的消息", payload, oldKey)

        assertTrue(store.revokeKey(oldKid))
        assertTrue(store.isRevoked(oldKid))

        val nextKid = assertNotNull(store.getActiveKeyId())
        assertNotEquals(oldKid, nextKid)
        assertFalse(store.isRevoked(nextKid))
        assertNotNull(store.getKey(nextKid))

        assertNull(store.getKey(oldKid))
        assertNull(store.getPeerKey(oldKid))
        assertNull(store.getOrCreateKey(oldKid))
        assertFalse(prefs.contains("key_b64_$oldKid"))
        assertFalse(prefs.contains("peer_key_b64_$oldKid"))

        val inspector = InboundTextWatermarkInspector(store)
        assertNull(inspector.inspect(embedded))
    }

    @Test
    fun `getOrCreateActiveKeyId never returns a revoked kid`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkKeyStore(prefsProvider = { prefs })

        val revokedKid = "w1-deadbeef"
        assertTrue(store.revokeKey(revokedKid))
        // Simulate stale active_key_id pointing to the revoked key
        prefs.edit().putString("active_key_id", revokedKid).commit()

        val active = assertNotNull(store.getOrCreateActiveKeyId())
        assertNotEquals(revokedKid, active)
        assertFalse(store.isRevoked(active))
        assertEquals(active, store.getActiveKeyId())
        assertNotNull(store.getKey(active))
    }

    @Test
    fun `revoked list enforces max capacity with fifo oldest eviction`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkKeyStore(prefsProvider = { prefs })

        val extra = 5
        val total = WatermarkKeyStore.MAX_REVOKED_KEYS + extra
        val kids = (0 until total).map { index -> "w1-%08x".format(index) }
        kids.forEach { kid ->
            assertNotNull(store.getOrCreateKey(kid))
            assertTrue(store.revokeKey(kid))
        }

        // Oldest entries are evicted from revoked_kids list, but key material stays deleted
        for (i in 0 until extra) {
            assertFalse(store.isRevoked(kids[i]), "expected oldest kid ${kids[i]} to be evicted")
            assertNull(store.getKey(kids[i]), "evicted kid ${kids[i]} material must remain cleared")
        }
        // Newest MAX_REVOKED_KEYS entries remain revoked
        for (i in extra until total) {
            assertTrue(store.isRevoked(kids[i]), "expected recent kid ${kids[i]} to stay revoked")
        }
    }

    @Test
    fun `rotation and revocation persist across store instances`() {
        val prefs = InMemorySharedPreferences()
        val firstStore = WatermarkKeyStore(prefsProvider = { prefs })

        val kid1 = assertNotNull(firstStore.getOrCreateActiveKeyId())
        val key1 = assertNotNull(firstStore.getOrCreateKey(kid1))
        val kid2 = assertNotNull(firstStore.rotateActiveKey())
        val key2 = assertNotNull(firstStore.getKey(kid2))
        assertTrue(firstStore.revokeKey(kid2))
        val kid3 = assertNotNull(firstStore.getActiveKeyId())

        val reloaded = WatermarkKeyStore(prefsProvider = { prefs })
        assertEquals(kid3, reloaded.getActiveKeyId())
        assertTrue(reloaded.isRevoked(kid2))
        assertNull(reloaded.getKey(kid2))
        assertNull(reloaded.getOrCreateKey(kid2))
        assertContentEquals(key1, reloaded.getKey(kid1))
        assertFalse(key1.contentEquals(key2))
        assertNotNull(reloaded.getKey(kid3))
    }

    @Test
    fun `consecutive rotateActiveKey calls produce distinct kids`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkKeyStore(prefsProvider = { prefs })

        val kids = linkedSetOf<String>()
        val keys = mutableMapOf<String, ByteArray>()
        repeat(12) {
            val kid = assertNotNull(store.rotateActiveKey())
            assertTrue(kids.add(kid), "duplicate kid generated: $kid")
            assertTrue(kid.matches(Regex("^w1-[0-9a-f]{8}$")))
            keys[kid] = assertNotNull(store.getKey(kid))
            assertEquals(kid, store.getActiveKeyId())
        }
        // Every historical key remains retrievable
        keys.forEach { (kid, key) ->
            assertContentEquals(key, store.getKey(kid))
        }
    }

    @Test
    fun `revokeKey clears peer key and blocks re-insertion while revoked`() {
        val prefs = InMemorySharedPreferences()
        val store = WatermarkKeyStore(prefsProvider = { prefs })

        val peerKid = "w1-peer0001"
        val peerKey = ByteArray(WatermarkKeyStore.KEY_BYTES) { i -> (i + 7).toByte() }
        assertTrue(store.putPeerKey(peerKid, peerKey))
        assertContentEquals(peerKey, store.getPeerKey(peerKid))
        assertContentEquals(peerKey, store.getKey(peerKid))

        assertTrue(store.revokeKey(peerKid))
        assertTrue(store.isRevoked(peerKid))
        assertNull(store.getPeerKey(peerKid))
        assertNull(store.getKey(peerKid))
        assertFalse(store.putPeerKey(peerKid, peerKey))
    }

    @Test
    fun `blank keyId and unavailable prefs fail closed`() {
        val brokenStore = WatermarkKeyStore(prefsProvider = { error("keystore locked") })
        assertNull(brokenStore.rotateActiveKey())
        assertFalse(brokenStore.revokeKey("w1-00000001"))
        assertFalse(brokenStore.isRevoked("w1-00000001"))

        val prefs = InMemorySharedPreferences()
        val store = WatermarkKeyStore(prefsProvider = { prefs })
        assertFalse(store.revokeKey(""))
        assertFalse(store.revokeKey("   "))
        assertFalse(store.isRevoked(""))
        assertFalse(store.isRevoked("   "))

        val failingCommitPrefs = InMemorySharedPreferences(commitSucceeds = false)
        val noWriteStore = WatermarkKeyStore(prefsProvider = { failingCommitPrefs })
        assertNull(noWriteStore.rotateActiveKey())
        assertFalse(noWriteStore.revokeKey("w1-00000002"))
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
