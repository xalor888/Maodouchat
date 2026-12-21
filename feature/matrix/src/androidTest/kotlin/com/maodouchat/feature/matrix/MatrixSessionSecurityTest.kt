package com.maodouchat.feature.matrix

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.feature.matrix.domain.AndroidKeystoreSessionCipher
import com.maodouchat.feature.matrix.domain.MatrixSession
import com.maodouchat.feature.matrix.domain.MatrixSessionStore
import com.maodouchat.feature.matrix.domain.MatrixStoreKeyProvider
import com.maodouchat.feature.matrix.domain.SharedPreferencesKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MatrixSessionSecurityTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs = context.getSharedPreferences("maodouchat_matrix_session", Context.MODE_PRIVATE)

    @Test
    fun keystore_session_migrates_legacy_and_never_stores_plaintext() {
        prefs.edit().clear().commit()
        prefs.edit()
            .putString("homeserver", "http://127.0.0.1:18008")
            .putString("user_id", "@security:mdmatrix.local")
            .putString("device_id", "DEVICE1")
            .putString("access_token", "plaintext-token")
            .commit()

        val store = MatrixSessionStore(context)
        val loaded = store.load()
        assertEquals("plaintext-token", loaded?.accessToken)
        assertNotNull(prefs.getString("session_v2", null))
        assertNull(prefs.getString("access_token", null))
        assertFalse(prefs.getString("session_v2", null)!!.contains("plaintext-token"))

        assertEquals("plaintext-token", MatrixSessionStore(context).load()?.accessToken)
        store.save(
            MatrixSession(
                homeserverUrl = "http://127.0.0.1:18008",
                userId = "@security:mdmatrix.local",
                deviceId = "DEVICE1",
                accessToken = "new-token",
            ),
        )
        assertFalse(prefs.all.values.joinToString("\n").contains("new-token"))
        assertEquals("new-token", MatrixSessionStore(context).load()?.accessToken)

        prefs.edit().clear().commit()
        prefs.edit().putString("session_v2", "broken-ciphertext").commit()
        assertNull(MatrixSessionStore(context).load())
        store.clear()
    }

    @Test
    fun keystore_cipher_and_store_key_round_trip() {
        val cipher = AndroidKeystoreSessionCipher("maodouchat_matrix_test_cipher")
        cipher.deleteKey()
        val encrypted = cipher.encrypt("secret")
        assertFalse(encrypted.contains("secret"))
        assertEquals("secret", cipher.decrypt(encrypted))

        val keyStore = MatrixStoreKeyProvider(
            SharedPreferencesKeyValueStore(context.getSharedPreferences("matrix_test_store_key", Context.MODE_PRIVATE)),
            AndroidKeystoreSessionCipher("maodouchat_matrix_test_store_key"),
        )
        keyStore.clear()
        val key = keyStore.getOrCreate()
        assertEquals(32, key.size)
        assertEquals(key.toList(), keyStore.getOrCreate().toList())
        keyStore.clear()
        assertNull(keyStore.load())
        assertTrue(cipher.decrypt(encrypted) == "secret")
        cipher.deleteKey()
        assertNull(cipher.decrypt(encrypted))
    }
}
