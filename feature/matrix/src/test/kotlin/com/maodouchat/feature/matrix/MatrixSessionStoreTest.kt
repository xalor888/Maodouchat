package com.maodouchat.feature.matrix

import com.maodouchat.feature.matrix.domain.MatrixKeyValueStore
import com.maodouchat.feature.matrix.domain.MatrixSession
import com.maodouchat.feature.matrix.domain.MatrixSessionCipher
import com.maodouchat.feature.matrix.domain.MatrixSessionStore
import com.maodouchat.feature.matrix.domain.MatrixStoreKeyProvider
import com.maodouchat.feature.matrix.domain.MatrixStoreMode
import com.maodouchat.feature.matrix.domain.MatrixStoreSecurity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class MatrixSessionStoreTest {

    @Test
    fun `session is encrypted at rest and round trips`() {
        val store = MapStore()
        val sessionStore = MatrixSessionStore(store, FakeCipher())
        assertTrue(sessionStore.save(session()))

        val raw = store.values.values.joinToString("\n")
        assertFalse(raw.contains("secret-access-token"))
        assertNotNull(store.values["session_v2"])

        val loaded = sessionStore.load()
        assertEquals(session(), loaded)
    }

    @Test
    fun `legacy plaintext session is migrated without losing the token`() {
        val store = MapStore(
            mutableMapOf(
                "homeserver" to "http://127.0.0.1:18008",
                "user_id" to "@alice:mdmatrix.local",
                "device_id" to "DEVICE1",
                "access_token" to "legacy-token",
                "refresh_token" to "legacy-refresh",
            ),
        )
        val sessionStore = MatrixSessionStore(store, FakeCipher())
        val loaded = sessionStore.load()

        assertEquals("legacy-token", loaded?.accessToken)
        assertNotNull(store.values["session_v2"])
        assertFalse(store.values.containsKey("access_token"))
        assertFalse(store.values.containsKey("homeserver"))
        assertFalse(store.values.values.joinToString("\n").contains("legacy-token"))
    }

    @Test
    fun `corrupt encrypted blob falls back to legacy and does not crash`() {
        val store = MapStore(
            mutableMapOf(
                "session_v2" to "not-a-valid-ciphertext",
                "homeserver" to "http://127.0.0.1:18008",
                "user_id" to "@alice:mdmatrix.local",
                "device_id" to "DEVICE1",
                "access_token" to "legacy-token",
            ),
        )
        val loaded = MatrixSessionStore(store, FakeCipher()).load()
        assertEquals("legacy-token", loaded?.accessToken)
        assertNotNull(store.values["session_v2"])
    }

    @Test
    fun `corrupt encrypted blob without legacy returns null`() {
        val store = MapStore(mutableMapOf("session_v2" to "broken"))
        assertNull(MatrixSessionStore(store, FakeCipher()).load())
    }

    @Test
    fun `clear removes encrypted session and legacy keys`() {
        val store = MapStore()
        val sessionStore = MatrixSessionStore(store, FakeCipher())
        sessionStore.save(session())
        sessionStore.saveSyncToken("sync-token")
        sessionStore.clear()
        assertTrue(store.values.isEmpty())
        assertNull(sessionStore.load())
    }

    @Test
    fun `store key is stable and wrapped`() {
        val store = MapStore()
        val provider = MatrixStoreKeyProvider(store, FakeCipher())
        val first = provider.getOrCreate()
        val second = provider.getOrCreate()
        assertEquals(32, first.size)
        assertEquals(first.toList(), second.toList())
        assertTrue(store.values["matrix_store_key_v1"]!!.startsWith("enc:"))

        provider.clear()
        val fresh = provider.load()
        assertNull(fresh)
    }

    @Test
    fun `store security mode distinguishes new legacy and encrypted`() {
        assertEquals(MatrixStoreMode.NEW_ENCRYPTED, MatrixStoreSecurity.decide(false, false))
        assertEquals(MatrixStoreMode.LEGACY_UNENCRYPTED, MatrixStoreSecurity.decide(true, false))
        assertEquals(MatrixStoreMode.ENCRYPTED, MatrixStoreSecurity.decide(true, true))
    }

    private fun session() = MatrixSession(
        homeserverUrl = "http://127.0.0.1:18008",
        userId = "@alice:mdmatrix.local",
        deviceId = "DEVICE1",
        accessToken = "secret-access-token",
        refreshToken = "secret-refresh",
    )

    private class MapStore(
        val values: MutableMap<String, String> = mutableMapOf(),
    ) : MatrixKeyValueStore {
        override fun getString(key: String): String? = values[key]
        override fun putString(key: String, value: String) {
            values[key] = value
        }
        override fun remove(key: String) {
            values.remove(key)
        }
        override fun clear() {
            values.clear()
        }
    }

    private class FakeCipher : MatrixSessionCipher {
        override fun encrypt(plaintext: String): String =
            PREFIX + Base64.getEncoder().encodeToString(plaintext.toByteArray())

        override fun decrypt(ciphertext: String): String? {
            if (!ciphertext.startsWith(PREFIX)) return null
            return runCatching {
                String(Base64.getDecoder().decode(ciphertext.removePrefix(PREFIX)))
            }.getOrNull()
        }

        companion object {
            private const val PREFIX = "enc:"
        }
    }
}
