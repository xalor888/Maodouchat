package com.maodouchat.feature.matrix.data

import android.content.Context
import android.system.Os
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.ClientBuilder
import org.matrix.rustcomponents.sdk.CrossProcessLockConfig
import org.matrix.rustcomponents.sdk.LogLevel
import org.matrix.rustcomponents.sdk.Session
import org.matrix.rustcomponents.sdk.SlidingSyncVersion
import org.matrix.rustcomponents.sdk.SlidingSyncVersionBuilder
import org.matrix.rustcomponents.sdk.SqliteStoreBuilder
import org.matrix.rustcomponents.sdk.TracingConfiguration
import org.matrix.rustcomponents.sdk.initPlatform
import com.maodouchat.feature.matrix.domain.MatrixSession

/**
 * One small adapter over the Rust SDK: platform init, login, restore and build.
 *
 * The rest of the feature talks to [HttpMatrixApi] for the public `/sync`
 * flow, so the SDK is confined to this class until the first phase proves the
 * transport and UI. It is still initialized and built here so the dependency
 * and the native runtime are exercised by the real APK.
 */
object MatrixRustSdk {

    @Volatile private var platformInitialized = false
    @Volatile private var androidInitialized = false

    /** Must run once per process before any ClientBuilder is used. */
    fun initializePlatform(context: Context) {
        if (platformInitialized) return
        synchronized(this) {
            if (platformInitialized) return
            if (!androidInitialized) {
                runCatching { org.matrix.rustsdk.Android.init(context.applicationContext) }
                    .onFailure {
                        // Some SDK builds do not expose the JNI init helper; the
                        // library still gets loaded by the uniffi bindings.
                        android.util.Log.w("MatrixRustSdk", "Android.init failed", it)
                    }
                androidInitialized = true
            }
            runCatching {
                initPlatform(
                    TracingConfiguration(
                        logLevel = LogLevel.INFO,
                        traceLogPacks = emptyList(),
                        extraTargets = listOf("maodouchat-matrix"),
                        writeToStdoutOrSystem = true,
                        writeToFiles = null,
                        sentryConfig = null,
                    ),
                    /* useLightweightTokioRuntime = */ false,
                )
            }.onFailure { android.util.Log.w("MatrixRustSdk", "initPlatform failed", it) }
            platformInitialized = true
        }
    }

    suspend fun login(
        context: Context,
        homeserverUrl: String,
        username: String,
        password: String,
    ): MatrixSession = withContext(Dispatchers.IO) {
        initializePlatform(context)
        val base = File(context.filesDir, "matrix").apply { mkdirs() }
        val cache = File(context.cacheDir, "matrix").apply { mkdirs() }
        val client = buildClient(homeserverUrl, base, cache)
        try {
            client.login(
                username = username,
                password = password,
                initialDeviceName = "Maodouchat Matrix",
                deviceId = null,
            )
            val session = client.session()
            MatrixSession(
                homeserverUrl = homeserverUrl,
                userId = session.userId,
                deviceId = session.deviceId,
                accessToken = session.accessToken,
                refreshToken = session.refreshToken?.takeIf { it.isNotBlank() },
            )
        } finally {
            runCatching { client.close() }
        }
    }

    /**
     * Restores a persisted session and waits for one sync, proving the native
     * client can talk to the homeserver. Used by the room list bootstrap.
     */
    suspend fun restoreAndSync(context: Context, session: MatrixSession): Int = withContext(Dispatchers.IO) {
        initializePlatform(context)
        val base = File(context.filesDir, "matrix").apply { mkdirs() }
        val cache = File(context.cacheDir, "matrix").apply { mkdirs() }
        val client = buildClient(session.homeserverUrl, base, cache)
        try {
            client.restoreSession(
                Session(
                    accessToken = session.accessToken,
                    refreshToken = session.refreshToken,
                    userId = session.userId,
                    deviceId = session.deviceId,
                    homeserverUrl = session.homeserverUrl,
                    oauthData = null,
                    slidingSyncVersion = SlidingSyncVersion.NONE,
                ),
            )
            client.rooms().size
        } finally {
            runCatching { client.close() }
        }
    }

    private suspend fun buildClient(homeserverUrl: String, filesDir: File, cacheDir: File): Client {
        Os.setenv("RUST_BACKTRACE", "1", true)
        val sqliteStore = SqliteStoreBuilder(
            dataPath = File(filesDir, "sdk-data").apply { mkdirs() }.absolutePath,
            cachePath = File(cacheDir, "sdk-cache").apply { mkdirs() }.absolutePath,
        )
        return ClientBuilder()
            .homeserverUrl(homeserverUrl)
            .sqliteStore(sqliteStore)
            .slidingSyncVersionBuilder(SlidingSyncVersionBuilder.NONE)
            .crossProcessLockConfig(CrossProcessLockConfig.SingleProcess)
            .build()
    }
}
