package com.maodouchat.network.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.URLEncoder

internal class StoryApiTransport(
    private val baseUrl: () -> String,
    private val execute: suspend (Request) -> Result<String>,
) {
    fun normalizedBaseUrl(): String = baseUrl().trimEnd('/')

    suspend fun <ResultValue> run(
        token: String,
        block: suspend StoryRequestScope.() -> ResultValue,
    ): Result<ResultValue> {
        val base = normalizedBaseUrl()
        if (base.isBlank()) return Result.failure(IllegalStateException("blank baseUrl"))
        val scope = StoryRequestScope(base = base, token = token, execute = execute)
        return withContext(Dispatchers.IO) {
            try {
                Result.success(scope.block())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
        }
    }

    internal companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

internal class StoryRequestScope(
    private val base: String,
    private val token: String,
    private val execute: suspend (Request) -> Result<String>,
) {
    fun encodeSegment(value: String, label: String = "storyId"): String {
        require(value.isNotBlank()) { "blank $label" }
        return URLEncoder.encode(value.trim(), Charsets.UTF_8.name())
    }

    suspend fun <ResponseValue> get(
        path: String,
        responseSerializer: KSerializer<ResponseValue>,
    ): ResponseValue {
        val body = send(path = path, method = "GET", requestBody = null)
        return storyApiJson.decodeFromString(responseSerializer, body)
    }

    suspend fun <RequestValue, ResponseValue> postJson(
        path: String,
        body: RequestValue,
        requestSerializer: KSerializer<RequestValue>,
        responseSerializer: KSerializer<ResponseValue>,
    ): ResponseValue = sendJson(
        path = path,
        method = "POST",
        body = body,
        requestSerializer = requestSerializer,
        responseSerializer = responseSerializer,
    )

    suspend fun <RequestValue, ResponseValue> putJson(
        path: String,
        body: RequestValue,
        requestSerializer: KSerializer<RequestValue>,
        responseSerializer: KSerializer<ResponseValue>,
    ): ResponseValue = sendJson(
        path = path,
        method = "PUT",
        body = body,
        requestSerializer = requestSerializer,
        responseSerializer = responseSerializer,
    )

    suspend fun <ResponseValue> postRawJson(
        path: String,
        rawJson: String,
        responseSerializer: KSerializer<ResponseValue>,
    ): ResponseValue {
        val body = send(
            path = path,
            method = "POST",
            requestBody = rawJson.toRequestBody(StoryApiTransport.JSON_MEDIA_TYPE),
        )
        return storyApiJson.decodeFromString(responseSerializer, body)
    }

    suspend fun <ResponseValue> postFile(
        path: String,
        file: File,
        contentType: MediaType,
        responseSerializer: KSerializer<ResponseValue>,
    ): ResponseValue {
        val body = send(
            path = path,
            method = "POST",
            requestBody = file.asRequestBody(contentType),
        )
        return storyApiJson.decodeFromString(responseSerializer, body)
    }

    suspend fun <ResponseValue> delete(
        path: String,
        responseSerializer: KSerializer<ResponseValue>,
    ): ResponseValue {
        val body = send(path = path, method = "DELETE", requestBody = null)
        return storyApiJson.decodeFromString(responseSerializer, body)
    }

    suspend fun deleteUnit(path: String) {
        send(path = path, method = "DELETE", requestBody = null)
    }

    private suspend fun <RequestValue, ResponseValue> sendJson(
        path: String,
        method: String,
        body: RequestValue,
        requestSerializer: KSerializer<RequestValue>,
        responseSerializer: KSerializer<ResponseValue>,
    ): ResponseValue {
        val payload = storyApiJson.encodeToString(requestSerializer, body)
        val responseText = send(
            path = path,
            method = method,
            requestBody = payload.toRequestBody(StoryApiTransport.JSON_MEDIA_TYPE),
        )
        return storyApiJson.decodeFromString(responseSerializer, responseText)
    }

    private suspend fun send(
        path: String,
        method: String,
        requestBody: RequestBody?,
    ): String {
        val request = Request.Builder()
            .url("$base$path")
            .header("Authorization", "Bearer $token")
            .method(method, requestBody)
            .build()
        return execute(request).getOrThrow()
    }
}
