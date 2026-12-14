package com.maodouchat.call

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.maodouchat.network.ApiConfig
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.lang.reflect.Field
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * P1-SEC-01：P0-21（#2511）已补初始/最终 URL 校验；这里锁定仍然存在的取消缺口：
 * 取消必须调用 Call.cancel() 中断下载，并把 CancellationException 重抛给调用方。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WebRtcNativeLibraryLoaderCancellationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val apiBaseField: Field =
        ApiConfig::class.java.getDeclaredField("runtimeBaseUrl").apply { isAccessible = true }
    private val servers = mutableListOf<HttpServer>()
    private var previousApiBase: Any? = null

    @Before
    fun setUp() {
        previousApiBase = apiBaseField.get(null)
    }

    @After
    fun tearDown() {
        apiBaseField.set(null, previousApiBase)
        servers.forEach { it.stop(0) }
    }

    @Test
    fun `redirect to untrusted final origin is rejected`() = runBlocking {
        val untrusted = startServer("::1") { exchange ->
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { it.write(ByteArray(1024)) }
        }
        val trusted = startServer("127.0.0.1") { exchange ->
            exchange.responseHeaders.add("Location", "http://[::1]:${untrusted.address.port}/lib")
            exchange.sendResponseHeaders(302, -1)
        }
        apiBaseField.set(null, "http://127.0.0.1:${trusted.address.port}")

        val result = WebRtcNativeLibraryLoader.ensureLoaded(context)

        assertTrue("redirect to untrusted origin must fail", result.isFailure)
        val error = result.exceptionOrNull()
        assertTrue("expected SecurityException, got $error", error is SecurityException)
        assertEquals("untrusted_webrtc_download_redirect", error?.message)
    }

    @Test
    fun `cancelling ensureLoaded aborts the in-flight download call`() = runBlocking {
        val requestSeen = CountDownLatch(1)
        val releaseBody = CountDownLatch(1)
        val server = startServer("127.0.0.1") { exchange ->
            requestSeen.countDown()
            exchange.responseHeaders.add("ETag", "0".repeat(64))
            exchange.sendResponseHeaders(200, 0)
            val chunk = ByteArray(64 * 1024) { 0x41 }
            try {
                exchange.responseBody.use { output ->
                    output.write(chunk)
                    output.flush()
                    // 之后服务器保持静默：只有 Call.cancel() 能唤醒阻塞的 socket 读。
                    releaseBody.await(6, TimeUnit.SECONDS)
                    output.write(byteArrayOf(1))
                    output.flush()
                }
            } catch (_: IOException) {
                // 取消后客户端断开，写第二个字节失败。
            }
        }
        apiBaseField.set(null, "http://127.0.0.1:${server.address.port}")

        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val download = scope.async { WebRtcNativeLibraryLoader.ensureLoaded(context) }
        try {
            assertTrue("server never saw the download request", requestSeen.await(5, TimeUnit.SECONDS))

            download.cancel()
            val joined = withTimeoutOrNull(3_000) {
                download.join()
                true
            }

            assertTrue("cancellation must abort the body read, not wait for the whole response", joined == true)
            assertTrue(download.isCancelled)
        } finally {
            releaseBody.countDown()
            download.cancel()
            withTimeoutOrNull(8_000) { download.join() }
            scope.cancel()
        }
    }

    private fun startServer(
        bindHost: String,
        handler: (HttpExchange) -> Unit,
    ): HttpServer {
        val server = HttpServer.create(InetSocketAddress(bindHost, 0), 0).apply {
            executor = Executors.newCachedThreadPool { runnable ->
                Thread(runnable, "webrtc-loader-test-server").apply { isDaemon = true }
            }
            createContext("/") { exchange ->
                try {
                    handler(exchange)
                } finally {
                    exchange.close()
                }
            }
            start()
        }
        servers += server
        return server
    }
}
