package com.maodouchat.network

import com.maodouchat.core.model.HttpResult
import com.maodouchat.domain.messaging.ApiHttpErrors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/** `executeForText` 的纯 HTTP 结果映射：非 2xx 统一转 ApiException，不直抛原始 body。 */
internal object ApiTextRequests {
    suspend fun execute(
        req: Request,
        @Suppress("UNUSED_PARAMETER") errorPrefix: String,
        execute: suspend (Request) -> HttpResult,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val result = execute(req)
            if (!result.isSuccessful) {
                return@withContext Result.failure(
                    ApiHttpErrors.apiExceptionFromHttp(
                        statusCode = result.code,
                        body = result.body,
                        url = req.url.toString(),
                    )
                )
            }
            Result.success(result.body)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
}
