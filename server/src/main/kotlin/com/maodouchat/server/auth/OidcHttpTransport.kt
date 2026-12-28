package com.maodouchat.server.auth

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Minimal HTTP transport abstraction for [OidcProviderClient] so tests can inject deterministic fakes.
 *
 * Implementations must enforce timeout and response-size limits, disable redirects, and throw
 * [OidcResponseTooLargeException] when a response exceeds the configured byte cap.
 */
interface OidcHttpTransport {
    fun get(url: String): OidcHttpResponse
    fun postForm(url: String, fields: Map<String, String>): OidcHttpResponse
}

class OidcResponseTooLargeException(val maxBytes: Int) : IOException(
    "OIDC provider response exceeded $maxBytes bytes.",
)

/**
 * Default [OidcHttpTransport] backed by JDK 21 `java.net.http.HttpClient`.
 *
 * Redirects are disabled to prevent redirect-based SSRF and HTTPS downgrade attacks.
 */
class JdkOidcHttpTransport(
    private val timeoutMs: Long = DEFAULT_OIDC_HTTP_TIMEOUT_MS,
    private val maxResponseBytes: Int = DEFAULT_OIDC_MAX_RESPONSE_BYTES,
    private val allowLoopbackHttp: Boolean = false,
) : OidcHttpTransport {
    private val timeout: Duration = Duration.ofMillis(timeoutMs)
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(timeout)
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    override fun get(url: String): OidcHttpResponse {
        val uri = validateTargetUri(url)
        val request = HttpRequest.newBuilder(uri)
            .timeout(timeout)
            .header("Accept", "application/json")
            .GET()
            .build()
        return execute(request)
    }

    override fun postForm(url: String, fields: Map<String, String>): OidcHttpResponse {
        val uri = validateTargetUri(url)
        val formBody = encodeFormUrlEncoded(fields)
        val request = HttpRequest.newBuilder(uri)
            .timeout(timeout)
            .header("Accept", "application/json")
            .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            .POST(HttpRequest.BodyPublishers.ofString(formBody, Charsets.UTF_8))
            .build()
        return execute(request)
    }

    private fun validateTargetUri(url: String): URI {
        val uri = when (
            val validation = validateOidcUrl(url, field = "url", allowLoopbackHttp = allowLoopbackHttp, allowQuery = true)
        ) {
            is UrlValidation.Valid -> validation.uri
            is UrlValidation.Invalid -> throw IllegalArgumentException(validation.error.reason)
        }
        validateResolvedOidcHost(uri, allowLoopbackHttp = allowLoopbackHttp)
        return uri
    }

    private fun execute(request: HttpRequest): OidcHttpResponse {
        val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        val contentType = response.headers().firstValue("Content-Type").orElse(null)
        val bodyStream = response.body()
        return bodyStream.use { stream ->
            val declaredLength = response.headers().firstValueAsLong("Content-Length")
            if (declaredLength.isPresent && declaredLength.asLong > maxResponseBytes) {
                throw OidcResponseTooLargeException(maxResponseBytes)
            }
            val bytes = readInputStreamLimited(stream, maxResponseBytes)
            OidcHttpResponse(
                statusCode = response.statusCode(),
                body = bytes,
                contentType = contentType,
            )
        }
    }

    private fun encodeFormUrlEncoded(fields: Map<String, String>): String =
        fields.entries.joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, Charsets.UTF_8)}=${URLEncoder.encode(value, Charsets.UTF_8)}"
        }
}

internal fun readInputStreamLimited(input: InputStream, maxBytes: Int): ByteArray {
    val buffer = ByteArrayOutputStream(minOf(maxBytes, 8192))
    val chunk = ByteArray(8192)
    var total = 0
    while (true) {
        val remaining = maxBytes - total
        val toRead = if (remaining > 0) minOf(chunk.size, remaining) else 1
        val read = input.read(chunk, 0, toRead)
        if (read == -1) break
        if (total + read > maxBytes) {
            throw OidcResponseTooLargeException(maxBytes)
        }
        buffer.write(chunk, 0, read)
        total += read
    }
    return buffer.toByteArray()
}
