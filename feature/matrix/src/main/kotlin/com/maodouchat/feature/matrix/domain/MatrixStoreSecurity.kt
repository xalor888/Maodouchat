package com.maodouchat.feature.matrix.domain

import android.content.Context
import java.io.File
import java.security.SecureRandom
import java.util.Base64

enum class MatrixStoreMode {
    NEW_ENCRYPTED,
    ENCRYPTED,
    LEGACY_UNENCRYPTED,
}

/**
 * Decides whether the SQLite store can use a passphrase. Existing phase-1/2
 * stores are plain SQLite; forcing a key on them would make them unreadable,
 * so they stay legacy until logout/login recreates the store. The pure
 * function is unit-tested.
 */
object MatrixStoreSecurity {
    const val MARKER = ".matrix-store-encrypted-v1"

    /**
     * Schildi 0.4.59's bundled SQLite has no SQLCipher (`sqlite3_key` is absent
     * from libmatrix_sdk_ffi.so); `.key()`/`.passphrase()` are accepted but all
     * four DBs still begin with `SQLite format 3`. Keep this false until the
     * artifact is rebuilt with SQLCipher support.
     */
    const val SQLITE_ENCRYPTION_SUPPORTED = false

    fun decide(hasStoreFiles: Boolean, hasMarker: Boolean): MatrixStoreMode = when {
        hasMarker -> MatrixStoreMode.ENCRYPTED
        hasStoreFiles -> MatrixStoreMode.LEGACY_UNENCRYPTED
        else -> MatrixStoreMode.NEW_ENCRYPTED
    }

    fun inspect(storeDir: File): MatrixStoreMode =
        decide(
            hasStoreFiles = storeDir.exists() && storeDir.listFiles()?.any { it.name != MARKER } == true,
            hasMarker = File(storeDir, MARKER).exists(),
        )

    fun markEncrypted(storeDir: File) {
        storeDir.mkdirs()
        File(storeDir, MARKER).writeText("v1")
    }

    /** Legacy stores keep working; clearing on logout gives the next login a keyed store. */
    fun deleteStore(context: Context) {
        File(context.filesDir, "matrix/sdk-data").deleteRecursively()
        File(context.cacheDir, "matrix/sdk-cache").deleteRecursively()
    }

    fun archiveBrokenStore(context: Context) {
        val store = File(context.filesDir, "matrix/sdk-data")
        if (!store.exists()) return
        val archive = File(
            context.filesDir,
            "matrix/sdk-data-broken-${System.currentTimeMillis()}",
        )
        if (!store.renameTo(archive)) {
            android.util.Log.w("MatrixStoreSecurity", "could not archive broken store at $store")
        }
    }
}

/**
 * Random 32-byte SQLite key, wrapped by the Keystore-backed session cipher and
 * persisted as an encrypted Base64 blob.
 */
class MatrixStoreKeyProvider(
    private val store: MatrixKeyValueStore,
    private val cipher: MatrixSessionCipher,
) {
    fun load(): ByteArray? {
        val existing = store.getString(KEY_STORE_KEY)
        if (existing == null) return null
        cipher.decrypt(existing)?.let { decoded ->
            runCatching { Base64.getDecoder().decode(decoded) }
                .getOrNull()
                ?.takeIf { it.size == KEY_SIZE }
                ?.let { return it }
        }
        return null
    }

    fun getOrCreate(): ByteArray = load() ?: createNew()

    fun createNew(): ByteArray {
        val fresh = ByteArray(KEY_SIZE).also { SecureRandom().nextBytes(it) }
        store.putString(
            KEY_STORE_KEY,
            cipher.encrypt(Base64.getEncoder().encodeToString(fresh)),
        )
        return fresh
    }

    fun clear() {
        store.remove(KEY_STORE_KEY)
    }

    private companion object {
        const val KEY_STORE_KEY = "matrix_store_key_v1"
        const val KEY_SIZE = 32
    }
}
