package com.maodouchat.feature.matrix

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.feature.matrix.data.MatrixRustSdk
import com.maodouchat.feature.matrix.domain.MatrixStoreSecurity
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.ClientBuilder
import org.matrix.rustcomponents.sdk.CrossProcessLockConfig
import org.matrix.rustcomponents.sdk.SlidingSyncVersionBuilder
import org.matrix.rustcomponents.sdk.SqliteStoreBuilder

/**
 * Documents the pinned AAR's SQLite capability. `SqliteStoreBuilder.key()` is
 * accepted, but this build of libmatrix_sdk_ffi.so has no SQLCipher symbol, so
 * the generated DB headers remain plaintext. The product flag must stay false
 * rather than claiming encryption that does not exist.
 */
@RunWith(AndroidJUnit4::class)
class MatrixStoreEncryptionCapabilityTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val http = OkHttpClient()
    private val base = "http://127.0.0.1:18008"

    @Test
    fun artifact_does_not_support_sqlcipher_and_flag_is_false() = runBlocking {
        MatrixRustSdk.initializePlatform(context)
        val account = register("store_${UUID.randomUUID().toString().take(8)}")
        val dir = File(context.cacheDir, "store-capability-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val client = ClientBuilder()
                .homeserverUrl(base)
                .sqliteStore(
                    SqliteStoreBuilder(
                        dataPath = File(dir, "data").apply { mkdirs() }.absolutePath,
                        cachePath = File(dir, "cache").apply { mkdirs() }.absolutePath,
                    ).key(ByteArray(32) { (it + 3).toByte() }),
                )
                .slidingSyncVersionBuilder(SlidingSyncVersionBuilder.NONE)
                .crossProcessLockConfig(CrossProcessLockConfig.SingleProcess)
                .build()
            client.login(
                username = account.username,
                password = account.password,
                initialDeviceName = "store-capability",
                deviceId = null,
            )
            client.close()

            val dbs = dir.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".sqlite3") && it.length() > 16 }
                .toList()
            assertTrue("no sqlite files created", dbs.isNotEmpty())
            val headers = dbs.associate { file ->
                val head = file.inputStream().use { input -> ByteArray(16).also { input.read(it) } }
                file.name to String(head, Charsets.US_ASCII)
            }
            android.util.Log.i("MatrixStoreCapability", "headers=$headers")
            assertFalse(
                "expected plaintext headers from the current artifact: $headers",
                headers.values.any { !it.startsWith("SQLite format 3") },
            )
            assertFalse(MatrixStoreSecurity.SQLITE_ENCRYPTION_SUPPORTED)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun register(baseUsername: String): Account {
        val password = "Passw0rd-${UUID.randomUUID()}"
        val payload = JSONObject()
            .put("username", baseUsername)
            .put("password", password)
            .put("auth", JSONObject().put("type", "m.login.dummy"))
            .toString()
        val request = Request.Builder()
            .url("$base/_matrix/client/v3/register")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            check(response.isSuccessful) { "register failed: ${response.code} $body" }
            return Account(baseUsername, password)
        }
    }

    private data class Account(val username: String, val password: String)
}
