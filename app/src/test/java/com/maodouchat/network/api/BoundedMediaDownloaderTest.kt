package com.maodouchat.network.api

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BoundedMediaDownloaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `attaches bearer only for exact same origin`() = runTest {
        val seen = mutableListOf<Request>()
        val cases = listOf(
            "https://api.example.com:443/a.m4a" to "Bearer secret",
            "https://cdn.example.com/a.m4a" to null,
            "https://api.example.com:8443/a.m4a" to null,
            "https://user:pass@api.example.com/a.m4a" to null,
        )
        for ((index, case) in cases.withIndex()) {
            val (url, expectedAuth) = case
            val target = File(tempFolder.root, "origin_$index.m4a")
            val result = BoundedMediaDownloader.download(
                url = url,
                token = "secret",
                apiBaseUrl = "https://api.example.com",
                target = target,
                maxBytes = 1024L,
                useAtomicTempFile = true,
                ensureParentDir = true,
                missingBodyMessage = "missing",
                tooLargeMessage = "too_large",
                emptyMessage = "empty",
                executeStreaming = { req ->
                    seen += req
                    okResponse(req, "ok".toByteArray())
                },
                httpError = { resp, _ -> ApiException(ApiFailureKind.HTTP, statusCode = resp.code) },
            )
            assertTrue(result.isSuccess)
            assertEquals("for $url", expectedAuth, seen.last().header("Authorization"))
        }
    }

    @Test
    fun `omits bearer when api base url is blank`() = runTest {
        var seenRequest: Request? = null
        val target = File(tempFolder.root, "blank-base.m4a")
        val result = BoundedMediaDownloader.download(
            url = "https://api.example.com/a.m4a",
            token = "secret",
            apiBaseUrl = "",
            target = target,
            maxBytes = 1024L,
            useAtomicTempFile = true,
            ensureParentDir = true,
            missingBodyMessage = "missing",
            tooLargeMessage = "too_large",
            emptyMessage = "empty",
            executeStreaming = { req ->
                seenRequest = req
                okResponse(req, "ok".toByteArray())
            },
            httpError = { resp, _ -> ApiException(ApiFailureKind.HTTP, statusCode = resp.code) },
        )
        assertTrue(result.isSuccess)
        assertNull(seenRequest?.header("Authorization"))
    }

    @Test
    fun `atomic temp mode supports short filename preserves existing target on failure and cleans tmp`() = runTest {
        val target = File(tempFolder.root, "a")
        target.writeText("previous")

        val failResult = BoundedMediaDownloader.download(
            url = "https://api.example.com/a.m4a",
            token = "tok",
            apiBaseUrl = "https://api.example.com",
            target = target,
            maxBytes = 4L,
            useAtomicTempFile = true,
            ensureParentDir = true,
            serverCode = "TEST_ERR",
            missingBodyMessage = "missing",
            tooLargeMessage = "too_large",
            emptyMessage = "empty",
            executeStreaming = { req -> okResponse(req, "12345".toByteArray(), declaredLength = -1L) },
            httpError = { resp, _ -> ApiException(ApiFailureKind.HTTP, statusCode = resp.code) },
        )
        assertTrue(failResult.isFailure)
        val err = failResult.exceptionOrNull() as ApiException
        assertEquals(ApiFailureKind.INVALID_RESPONSE, err.kind)
        assertEquals("TEST_ERR", err.serverCode)
        assertEquals("too_large", err.serverMessage)
        assertEquals("previous", target.readText())
        assertTrue(tempFolder.root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })

        val exactResult = BoundedMediaDownloader.download(
            url = "https://api.example.com/a.m4a",
            token = "tok",
            apiBaseUrl = "https://api.example.com",
            target = target,
            maxBytes = 4L,
            useAtomicTempFile = true,
            ensureParentDir = true,
            missingBodyMessage = "missing",
            tooLargeMessage = "too_large",
            emptyMessage = "empty",
            executeStreaming = { req -> okResponse(req, "1234".toByteArray()) },
            httpError = { resp, _ -> ApiException(ApiFailureKind.HTTP, statusCode = resp.code) },
        )
        assertTrue(exactResult.isSuccess)
        assertEquals("1234", target.readText())
        assertTrue(tempFolder.root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `direct write mode deletes target on empty missing and declared oversize responses`() = runTest {
        val emptyTarget = File(tempFolder.root, "empty.jpg")
        val emptyResult = BoundedMediaDownloader.download(
            url = "https://api.example.com/e.jpg",
            token = "tok",
            apiBaseUrl = "https://api.example.com",
            target = emptyTarget,
            maxBytes = 10L,
            useAtomicTempFile = false,
            ensureParentDir = false,
            missingBodyMessage = "missing",
            tooLargeMessage = "too_large",
            emptyMessage = "empty",
            executeStreaming = { req -> okResponse(req, ByteArray(0)) },
            httpError = { resp, _ -> ApiException(ApiFailureKind.HTTP, statusCode = resp.code) },
        )
        assertEquals("empty", (emptyResult.exceptionOrNull() as ApiException).serverMessage)
        assertFalse(emptyTarget.exists())

        val defaultEmptyTarget = File(tempFolder.root, "default-empty.jpg")
        val defaultEmptyResult = BoundedMediaDownloader.download(
            url = "https://api.example.com/m.jpg",
            token = "tok",
            apiBaseUrl = "https://api.example.com",
            target = defaultEmptyTarget,
            maxBytes = 10L,
            useAtomicTempFile = false,
            ensureParentDir = false,
            missingBodyMessage = "missing",
            tooLargeMessage = "too_large",
            emptyMessage = "empty",
            executeStreaming = { req ->
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .build()
            },
            httpError = { resp, _ -> ApiException(ApiFailureKind.HTTP, statusCode = resp.code) },
        )
        assertEquals("empty", (defaultEmptyResult.exceptionOrNull() as ApiException).serverMessage)
        assertFalse(defaultEmptyTarget.exists())

        val declaredTarget = File(tempFolder.root, "declared.jpg")
        val declaredResult = BoundedMediaDownloader.download(
            url = "https://api.example.com/d.jpg",
            token = "tok",
            apiBaseUrl = "https://api.example.com",
            target = declaredTarget,
            maxBytes = 10L,
            useAtomicTempFile = false,
            ensureParentDir = false,
            missingBodyMessage = "missing",
            tooLargeMessage = "too_large",
            emptyMessage = "empty",
            executeStreaming = { req -> okResponse(req, "x".toByteArray(), declaredLength = 11L) },
            httpError = { resp, _ -> ApiException(ApiFailureKind.HTTP, statusCode = resp.code) },
        )
        assertEquals("too_large", (declaredResult.exceptionOrNull() as ApiException).serverMessage)
        assertFalse(declaredTarget.exists())
    }

    @Test
    fun `rethrows cancellation and deletes temp file without replacing existing target`() = runTest {
        val target = File(tempFolder.root, "cancel.m4a")
        target.writeText("keep")
        var caughtCancel = false
        try {
            BoundedMediaDownloader.download(
                url = "https://api.example.com/c.m4a",
                token = "tok",
                apiBaseUrl = "https://api.example.com",
                target = target,
                maxBytes = 1024L,
                useAtomicTempFile = true,
                ensureParentDir = true,
                missingBodyMessage = "missing",
                tooLargeMessage = "too_large",
                emptyMessage = "empty",
                executeStreaming = { req ->
                    val body = object : ResponseBody() {
                        override fun contentType(): MediaType? = "audio/mp4".toMediaType()
                        override fun contentLength(): Long = -1L
                        override fun source(): BufferedSource = object : Source {
                            override fun read(sink: Buffer, byteCount: Long): Long {
                                throw CancellationException("cancelled")
                            }
                            override fun timeout(): Timeout = Timeout.NONE
                            override fun close() = Unit
                        }.buffer()
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body)
                        .build()
                },
                httpError = { resp, _ -> ApiException(ApiFailureKind.HTTP, statusCode = resp.code) },
            )
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue(caughtCancel)
        assertEquals("keep", target.readText())
        assertTrue(tempFolder.root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `fails cleanly when parent dir cannot be created`() = runTest {
        val blocker = File(tempFolder.root, "not-a-dir").apply { writeText("file") }
        val target = File(blocker, "voice.m4a")
        val result = BoundedMediaDownloader.download(
            url = "https://api.example.com/v.m4a",
            token = "tok",
            apiBaseUrl = "https://api.example.com",
            target = target,
            maxBytes = 1024L,
            useAtomicTempFile = true,
            ensureParentDir = true,
            parentDirErrorMessage = "failed to create story voice cache dir",
            missingBodyMessage = "missing",
            tooLargeMessage = "too_large",
            emptyMessage = "empty",
            executeStreaming = { error("must not execute") },
            httpError = { resp, _ -> ApiException(ApiFailureKind.HTTP, statusCode = resp.code) },
        )
        assertTrue(result.isFailure)
        assertEquals("failed to create story voice cache dir", result.exceptionOrNull()?.message)
    }

    @Test
    fun `concurrent atomic downloads leave valid target and no orphan temp files`() = runTest {
        val target = File(tempFolder.root, "shared.m4a")
        val results = coroutineScope {
            (1..6).map {
                async {
                    BoundedMediaDownloader.download(
                        url = "https://api.example.com/shared.m4a",
                        token = "tok",
                        apiBaseUrl = "https://api.example.com",
                        target = target,
                        maxBytes = 1024L,
                        useAtomicTempFile = true,
                        ensureParentDir = true,
                        missingBodyMessage = "missing",
                        tooLargeMessage = "too_large",
                        emptyMessage = "empty",
                        executeStreaming = { req -> okResponse(req, "audio-data".toByteArray()) },
                        httpError = { resp, _ -> ApiException(ApiFailureKind.HTTP, statusCode = resp.code) },
                    )
                }
            }.awaitAll()
        }
        assertTrue(results.all { it.isSuccess })
        assertEquals("audio-data", target.readText())
        assertTrue(tempFolder.root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    private fun okResponse(req: Request, bytes: ByteArray, declaredLength: Long = bytes.size.toLong()): Response {
        val body = if (declaredLength == bytes.size.toLong()) {
            bytes.toResponseBody("application/octet-stream".toMediaType())
        } else {
            object : ResponseBody() {
                private val buffer = Buffer().write(bytes)
                override fun contentType(): MediaType? = "application/octet-stream".toMediaType()
                override fun contentLength(): Long = declaredLength
                override fun source(): BufferedSource = buffer
            }
        }
        return Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body)
            .build()
    }
}
