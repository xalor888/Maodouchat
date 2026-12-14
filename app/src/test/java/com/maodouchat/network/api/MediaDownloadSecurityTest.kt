package com.maodouchat.network.api

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.TokenManager
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Field
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * P1-SEC-01：动态图下载只能把 Bearer JWT 发给 API 同源地址，并给响应体设 25MB 上限。
 */
class MediaDownloadSecurityTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val servers = mutableListOf<TestHttpServer>()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val apiBaseField: Field =
        ApiConfig::class.java.getDeclaredField("runtimeBaseUrl").apply { isAccessible = true }
    private val tokenInstanceField: Field =
        TokenManager::class.java.getDeclaredField("INSTANCE").apply { isAccessible = true }

    private var previousApiBase: Any? = null
    private var previousTokenManager: Any? = null

    @Before
    fun setUp() {
        previousApiBase = apiBaseField.get(null)
        previousTokenManager = tokenInstanceField.get(null)
    }

    @After
    fun tearDown() {
        scope.cancel()
        apiBaseField.set(null, previousApiBase)
        tokenInstanceField.set(null, previousTokenManager)
        servers.forEach(TestHttpServer::close)
    }

    @Test
    fun `post image omits bearer token when image origin differs by port`() = runBlocking {
        val apiServer = server { exchange -> exchange.respond(200, "api") }
        val imageServer = server { exchange -> exchange.respond(200, "image-bytes") }
        setApiBase(apiServer.baseUrl)
        installTokenManager()

        val target = File(tempFolder.root, "cross-port.jpg")
        val result = MediaDownloadApiClient.downloadPostImage(
            token = "secret-jwt",
            imageUrl = "${imageServer.baseUrl}/api/files/post-image/1.jpg",
            target = target,
        )

        assertTrue("download should succeed: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals("image-bytes", target.readText())
        assertNull(
            "cross-origin image request must not receive Authorization",
            imageServer.requests.single().authorization,
        )
    }

    @Test
    fun `post image omits bearer token for url with userinfo`() = runBlocking {
        val apiServer = server { exchange -> exchange.respond(200, "api") }
        val imageServer = server { exchange -> exchange.respond(200, "image") }
        setApiBase(apiServer.baseUrl)
        installTokenManager()

        val target = File(tempFolder.root, "userinfo.jpg")
        val result = MediaDownloadApiClient.downloadPostImage(
            token = "secret-jwt",
            imageUrl = "http://user:pass@127.0.0.1:${imageServer.port}/api/files/post-image/2.jpg",
            target = target,
        )

        assertTrue("download should succeed: ${result.exceptionOrNull()}", result.isSuccess)
        assertNull(
            "userinfo URL must never be trusted for Authorization",
            imageServer.requests.single().authorization,
        )
    }

    @Test
    fun `post image keeps bearer token for exact api origin`() = runBlocking {
        val imageServer = server { exchange -> exchange.respond(200, "image") }
        setApiBase(imageServer.baseUrl)
        installTokenManager()

        val target = File(tempFolder.root, "same-origin.jpg")
        val result = MediaDownloadApiClient.downloadPostImage(
            token = "secret-jwt",
            imageUrl = "${imageServer.baseUrl}/api/files/post-image/3.jpg",
            target = target,
        )

        assertTrue("download should succeed: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals("Bearer secret-jwt", imageServer.requests.single().authorization)
    }

    @Test
    fun `post image aborts when declared content length exceeds 25mb`() = runBlocking {
        val imageServer = server { exchange ->
            exchange.sendResponseHeaders(200, MAX_POST_IMAGE_BYTES + 1)
            exchange.responseBody.write(ByteArray(1))
            exchange.responseBody.flush()
        }
        setApiBase("http://127.0.0.1:1")
        installTokenManager()

        val target = File(tempFolder.root, "declared-oversize.jpg")
        val result = MediaDownloadApiClient.downloadPostImage(
            token = "secret-jwt",
            imageUrl = "${imageServer.baseUrl}/api/files/post-image/4.jpg",
            target = target,
        )

        assertOversizeFailure(result, target)
    }

    @Test
    fun `post image aborts while streaming body past 25mb`() = runBlocking {
        val imageServer = server { exchange ->
            exchange.sendResponseHeaders(200, 0)
            val chunk = ByteArray(64 * 1024) { 0x5A }
            var written = 0L
            try {
                exchange.responseBody.use { output ->
                    while (written <= MAX_POST_IMAGE_BYTES) {
                        output.write(chunk)
                        written += chunk.size
                    }
                }
            } catch (_: java.io.IOException) {
                // 客户端超限主动断开是预期路径。
            }
        }
        setApiBase("http://127.0.0.1:1")
        installTokenManager()

        val target = File(tempFolder.root, "streamed-oversize.jpg")
        val result = MediaDownloadApiClient.downloadPostImage(
            token = "secret-jwt",
            imageUrl = "${imageServer.baseUrl}/api/files/post-image/5.jpg",
            target = target,
        )

        assertOversizeFailure(result, target)
    }

    @Test
    fun `post image rethrows cancellation and removes partial file`() = runBlocking {
        val requestStarted = CountDownLatch(1)
        val imageServer = server { exchange ->
            exchange.sendResponseHeaders(200, 0)
            val chunk = ByteArray(64 * 1024) { 0x33 }
            try {
                exchange.responseBody.use { output ->
                    repeat(200) {
                        output.write(chunk)
                        output.flush()
                        requestStarted.countDown()
                        Thread.sleep(25)
                    }
                }
            } catch (_: java.io.IOException) {
                // 取消后客户端断开。
            }
        }
        setApiBase("http://127.0.0.1:1")
        installTokenManager()

        val target = File(tempFolder.root, "cancelled.jpg")
        val download = scope.async {
            MediaDownloadApiClient.downloadPostImage(
                token = "secret-jwt",
                imageUrl = "${imageServer.baseUrl}/api/files/post-image/6.jpg",
                target = target,
            )
        }
        assertTrue("server never saw the request", requestStarted.await(5, TimeUnit.SECONDS))
        val copyStarted = withTimeoutOrNull(5_000) {
            while (!target.isFile || target.length() == 0L) delay(10)
            true
        }
        assertTrue("download body never reached the target file", copyStarted == true)

        download.cancel()
        val joined = withTimeoutOrNull(3_000) {
            download.join()
            true
        }
        try {
            assertTrue("cancellation must abort the body read, not wait for the whole response", joined == true)
            assertTrue(download.isCancelled)
            assertFalse("partial download must be deleted", target.exists())
        } finally {
            withTimeoutOrNull(8_000) { download.join() }
        }
    }

    private fun assertOversizeFailure(result: Result<Unit>, target: File) {
        assertTrue("oversize download must fail", result.isFailure)
        val error = result.exceptionOrNull()
        assertTrue("expected ApiException, got $error", error is ApiException)
        error as ApiException
        assertEquals(ApiFailureKind.INVALID_RESPONSE, error.kind)
        assertEquals("post_image_too_large", error.serverMessage)
        assertFalse("oversize file must be deleted", target.exists())
    }

    private fun setApiBase(url: String) {
        apiBaseField.set(null, url)
    }

    private fun installTokenManager() {
        val manager = mockk<TokenManager>(relaxed = true)
        every { manager.getToken() } returns "secret-jwt"
        every { manager.getUserId() } returns "user-1"
        tokenInstanceField.set(null, manager)
    }

    private fun server(handler: (HttpExchange) -> Unit): TestHttpServer {
        val created = TestHttpServer(handler)
        servers += created
        return created
    }

    private class TestHttpServer(handler: (HttpExchange) -> Unit) : AutoCloseable {
        data class RecordedRequest(val path: String, val authorization: String?)

        val requests = ConcurrentLinkedQueue<RecordedRequest>()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { runnable ->
                Thread(runnable, "media-download-test-server").apply { isDaemon = true }
            }
            createContext("/") { exchange ->
                requests += RecordedRequest(
                    path = exchange.requestURI.toString(),
                    authorization = exchange.requestHeaders["Authorization"]?.firstOrNull(),
                )
                try {
                    handler(exchange)
                } finally {
                    exchange.close()
                }
            }
            start()
        }

        val port: Int get() = server.address.port
        val baseUrl: String get() = "http://127.0.0.1:$port"

        override fun close() {
            server.stop(0)
        }
    }

    private fun HttpExchange.respond(status: Int, body: String) {
        val bytes = body.toByteArray()
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private companion object {
        const val MAX_POST_IMAGE_BYTES = 25L * 1024 * 1024
    }
}
