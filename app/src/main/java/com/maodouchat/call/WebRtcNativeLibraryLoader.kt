package com.maodouchat.call

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.util.Log
import com.maodouchat.domain.calls.WebRtcNativeDownloadPolicy
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.TokenManager
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.resume

/**
 * WebRTC 原生库加载器。
 *
 * libjingle_peerconnection_so.so 现已直接内置于 APK（按 ABI 过滤：release 为 arm64-v8a，
 * debug 为 arm64-v8a/x86_64），首次通话时 [tryLoadByName] 通过 System.loadLibrary 直接命中。
 * 本地缓存文件与 HTTP 下载逻辑（GET /api/webrtc/lib/{abi}）仅作为历史/兜底路径保留。
 *
 * 进程内只加载一次（[loaded] 标志 + [loadMutex] 串行化），后续通话直接命中。
 */
object WebRtcNativeLibraryLoader {
    private const val TAG = "WebRtcNativeLibraryLoader"
    private const val LIBRARY_NAME = "jingle_peerconnection_so"
    private const val LIBRARY_FILE = "lib$LIBRARY_NAME.so"
    private const val SERVER_ROUTE = "/api/webrtc/lib"
    private const val MAX_LIBRARY_BYTES = 32L * 1024 * 1024

    @Volatile
    private var loaded = false

    // 仅在通过 System.load(absolutePath) 加载缓存/下载文件时非空；
    // 通过 System.loadLibrary 加载内置库时为 null，避免 WebRTCManager 误 load 旧缓存文件导致重复 JNI_OnLoad。
    @Volatile
    private var loadedFromPath: String? = null

    private val loadMutex = Mutex()

    // MessageDigest 非线程安全，ThreadLocal 每线程复用一个；异常路径走不到 digest()，取用前先 reset。
    private val sha256Digest: ThreadLocal<MessageDigest> =
        ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }

    private val _progress = MutableStateFlow(0)
    val progress: StateFlow<Int> = _progress.asStateFlow()

    private val httpClient by lazy {
        com.maodouchat.network.HttpClients.largeDownload()
    }

    fun isLoaded(): Boolean = loaded

    fun libraryPath(context: Context): String = libraryFile(context).absolutePath

    fun loadedFilePath(): String? = loadedFromPath

    /**
     * 确保 WebRTC 原生库可加载，必须在 PeerConnectionFactory.initialize() 之前调用。
     * 优先级：APK 内置库（System.loadLibrary）→ 本地已下载文件 → 服务器下载兜底。
     */
    suspend fun ensureLoaded(context: Context): Result<Unit> {
        if (loaded) {
            _progress.value = 100
            return Result.success(Unit)
        }
        return loadMutex.withLock {
            if (loaded) {
                _progress.value = 100
                return@withLock Result.success(Unit)
            }
            withContext(Dispatchers.IO) {
                if (tryLoadByName()) return@withContext loaded(abi = "bundled", filePath = null)
                val target = libraryFile(context)
                if (target.isFile && tryLoad(target.absolutePath)) {
                    return@withContext loaded(abi = "cached", bytes = target.length(), filePath = target.absolutePath)
                }
                try {
                    download(target)
                    val abi = WebRtcNativeDownloadPolicy.requestAbi(Build.SUPPORTED_ABIS)
                    if (!tryLoad(target.absolutePath)) {
                        target.delete()
                        throw IllegalStateException("native_library_load_failed")
                    }
                    loaded(abi = abi, bytes = target.length(), sha256 = sha256(target), filePath = target.absolutePath)
                } catch (error: CancellationException) {
                    _progress.value = 0
                    throw error
                } catch (error: Exception) {
                    // cancel() 会让阻塞的 socket 读抛 IOException；协程已取消时优先重抛取消。
                    currentCoroutineContext().ensureActive()
                    Log.w(TAG, "WebRTC native library ensure failed", error)
                    _progress.value = 0
                    Result.failure(error)
                }
            }
        }
    }

    private fun loaded(abi: String, bytes: Long? = null, sha256: String? = null, filePath: String?): Result<Unit> {
        loadedFromPath = filePath
        loaded = true
        _progress.value = 100
        Log.i(
            TAG,
            "WebRTC native library loaded abi=$abi" +
                (bytes?.let { " bytes=$it" } ?: "") +
                (sha256?.let { " sha256=$it" } ?: "")
        )
        return Result.success(Unit)
    }

    private fun tryLoadByName(): Boolean = try {
        System.loadLibrary(LIBRARY_NAME)
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    } catch (_: Exception) {
        false
    }

    @SuppressLint("UnsafeDynamicallyLoadedCode")
    private fun tryLoad(path: String): Boolean = try {
        System.load(path)
        true
    } catch (error: UnsatisfiedLinkError) {
        Log.w(TAG, "dlopen failed for $path: ${error.message}")
        false
    } catch (_: Exception) {
        false
    }

    private fun libraryFile(context: Context): File =
        File(File(context.filesDir, "webrtc").apply { mkdirs() }, LIBRARY_FILE)

    private suspend fun download(target: File) {
        val abi = WebRtcNativeDownloadPolicy.requestAbi(Build.SUPPORTED_ABIS)
        val downloadUrl = "${ApiConfig.BASE_URL}$SERVER_ROUTE/$abi"
        val runtimeHost = WebRtcNativeDownloadPolicy.trustedRuntimeHost(ApiConfig.BASE_URL)
        if (!WebRtcNativeDownloadPolicy.isOriginTrusted(downloadUrl, runtimeHost = runtimeHost)) {
            throw SecurityException("untrusted_webrtc_download_origin")
        }
        Log.i(TAG, "downloading WebRTC native lib abi=$abi url=$downloadUrl")
        _progress.value = 1
        val request = Request.Builder()
            .url(downloadUrl)
            .header("Accept-Encoding", "identity")
            .apply {
                TokenManager.getInstanceOrNull()?.getToken()?.takeIf { it.isNotBlank() }?.let {
                    header("Authorization", "Bearer $it")
                }
            }
            .get()
            .build()
        suspendCancellableCoroutine { continuation ->
            val call = httpClient.newCall(request)
            // 取消协程必须同时 cancel 底层 Call：body 读取是阻塞的，
            // 仅靠 ensureActive() 在服务器静默时会等读超时。
            continuation.invokeOnCancellation { call.cancel() }
            try {
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWith(Result.failure(e))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        try {
                            response.use { resp ->
                                processDownloadResponse(resp, target, runtimeHost, continuation)
                            }
                            if (continuation.isActive) continuation.resume(Unit)
                        } catch (error: Exception) {
                            if (continuation.isActive) continuation.resumeWith(Result.failure(error))
                        }
                    }
                })
            } catch (error: Exception) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(error))
            }
        }
    }

    private fun processDownloadResponse(
        response: Response,
        target: File,
        runtimeHost: String?,
        continuation: CancellableContinuation<Unit>,
    ) {
        if (!continuation.isActive) return
        val finalUrl = response.request.url.toString()
        if (!WebRtcNativeDownloadPolicy.isOriginTrusted(finalUrl, runtimeHost = runtimeHost)) {
            throw SecurityException("untrusted_webrtc_download_redirect")
        }
        if (!response.isSuccessful) {
            throw IllegalStateException("download_failed_http_${response.code}")
        }
        val body = response.body ?: throw IllegalStateException("empty_download_response")
        val expectedSha256 = WebRtcNativeDownloadPolicy.parseChecksum(
            etag = response.header("ETag"),
            contentSha256 = response.header("X-Content-SHA256")
        ) ?: throw IllegalStateException("missing_etag_checksum")
        val contentLength = body.contentLength().takeIf { it > 0L }
        val tmp = File(target.parentFile, target.name + ".part")
        try {
            body.byteStream().use { input ->
                tmp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        if (!continuation.isActive) return
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_LIBRARY_BYTES) throw IllegalStateException("library_too_large")
                        output.write(buffer, 0, read)
                        val pct = if (contentLength != null) {
                            ((total * 99L) / contentLength).toInt().coerceIn(1, 99)
                        } else {
                            50
                        }
                        _progress.value = pct
                    }
                }
            }
            val actualSha256 = sha256(tmp)
            if (!WebRtcNativeDownloadPolicy.verifyIntegrity(actualSha256, expectedSha256)) {
                throw IllegalStateException("sha256_mismatch")
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                if (!target.isFile) throw IllegalStateException("file_write_failed")
                tmp.delete()
            }
            Log.i(TAG, "WebRTC native lib saved ${target.length()} bytes sha256=$actualSha256")
        } finally {
            if (tmp.exists() && !target.isFile) tmp.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = sha256Digest.get().also { it.reset() }
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }
}
