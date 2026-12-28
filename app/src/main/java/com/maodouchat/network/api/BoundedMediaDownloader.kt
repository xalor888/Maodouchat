package com.maodouchat.network.api

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.File
import java.io.FileOutputStream

internal object BoundedMediaDownloader {
    private const val TEMP_SUFFIX = ".tmp"

    suspend fun download(
        url: String,
        token: String,
        apiBaseUrl: String,
        target: File,
        maxBytes: Long,
        useAtomicTempFile: Boolean,
        ensureParentDir: Boolean,
        parentDirErrorMessage: String = "failed to create download dir",
        serverCode: String? = null,
        missingBodyMessage: String,
        tooLargeMessage: String,
        emptyMessage: String,
        executeStreaming: suspend (Request) -> Response,
        httpError: (Response, String) -> ApiException,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val parentDir = target.parentFile ?: target.absoluteFile.parentFile
        if (ensureParentDir) {
            if (parentDir != null && !parentDir.isDirectory && !parentDir.mkdirs()) {
                return@withContext Result.failure(IllegalStateException(parentDirErrorMessage))
            }
        } else {
            parentDir?.mkdirs()
        }
        var writeFile: File? = null
        try {
            writeFile = if (useAtomicTempFile) {
                val prefix = "dl_${target.name}."
                File.createTempFile(prefix, TEMP_SUFFIX, parentDir)
            } else {
                runCatching { target.delete() }
                target
            }
            val request = buildDownloadRequest(url = url, token = token, apiBaseUrl = apiBaseUrl)
            executeStreaming(request).use { response ->
                if (!response.isSuccessful) {
                    throw httpError(response, readErrorBodySafely(response))
                }
                val body = response.body ?: throw ApiException(
                    kind = ApiFailureKind.INVALID_RESPONSE,
                    serverCode = serverCode,
                    serverMessage = missingBodyMessage,
                )
                copyBounded(
                    body = body,
                    destination = writeFile,
                    maxBytes = maxBytes,
                    serverCode = serverCode,
                    tooLargeMessage = tooLargeMessage,
                    emptyMessage = emptyMessage,
                )
            }
            if (useAtomicTempFile) {
                commitTempFile(tempFile = writeFile, target = target)
            } else if (!target.exists() || target.length() == 0L) {
                throw ApiException(
                    kind = ApiFailureKind.INVALID_RESPONSE,
                    serverCode = serverCode,
                    serverMessage = emptyMessage,
                )
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            writeFile?.let { runCatching { it.delete() } }
            throw cancelled
        } catch (failure: Exception) {
            writeFile?.let { runCatching { it.delete() } }
            Result.failure(failure)
        }
    }

    private fun buildDownloadRequest(url: String, token: String, apiBaseUrl: String): Request {
        val requestBuilder = Request.Builder()
            .url(url)
            .get()
        if (token.isNotBlank() && MediaDownloadOriginPolicy.shouldAttachBearer(url, apiBaseUrl)) {
            requestBuilder.addHeader("Authorization", "Bearer $token")
        }
        return requestBuilder.build()
    }

    private fun readErrorBodySafely(response: Response): String = try {
        response.body?.string().orEmpty()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        ""
    }

    private suspend fun copyBounded(
        body: ResponseBody,
        destination: File,
        maxBytes: Long,
        serverCode: String?,
        tooLargeMessage: String,
        emptyMessage: String,
    ) {
        if (body.contentLength() > maxBytes) {
            throw ApiException(
                kind = ApiFailureKind.INVALID_RESPONSE,
                serverCode = serverCode,
                serverMessage = tooLargeMessage,
            )
        }
        var copied = 0L
        body.byteStream().use { input ->
            FileOutputStream(destination).use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    copied += read
                    if (copied > maxBytes) {
                        throw ApiException(
                            kind = ApiFailureKind.INVALID_RESPONSE,
                            serverCode = serverCode,
                            serverMessage = tooLargeMessage,
                        )
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
        if (copied <= 0L) {
            throw ApiException(
                kind = ApiFailureKind.INVALID_RESPONSE,
                serverCode = serverCode,
                serverMessage = emptyMessage,
            )
        }
    }

    private fun commitTempFile(tempFile: File, target: File) {
        if (tempFile.renameTo(target)) return
        if (target.exists()) runCatching { target.delete() }
        if (tempFile.renameTo(target)) return
        tempFile.copyTo(target, overwrite = true)
        runCatching { tempFile.delete() }
    }
}
