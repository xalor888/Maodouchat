package com.maodouchat.bootstrap

import android.content.Context
import android.os.Build
import coil.Coil
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.decode.VideoFrameDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.maodouchat.domain.messaging.PublicNetworkDns
import com.maodouchat.network.HttpClients
import com.maodouchat.perf.ImageMemoryPolicy
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Coil `ImageLoader` 构建与缓存清理入口，复用 [ImageMemoryPolicy] 预算常量。
 */
internal object AppImageLoaderFactory {

    internal fun memoryCachePercentForHeap(maxMemoryBytes: Long): Double =
        if (maxMemoryBytes <= ImageMemoryPolicy.LOW_MEMORY_HEAP_THRESHOLD_BYTES) {
            ImageMemoryPolicy.MEMORY_CACHE_PERCENT_LOW
        } else {
            ImageMemoryPolicy.MEMORY_CACHE_PERCENT_NORMAL
        }

    internal fun isProtectedAppImageUrl(
        apiHost: String?,
        urlHost: String,
        encodedPath: String,
    ): Boolean = apiHost != null &&
        urlHost == apiHost &&
        (encodedPath.startsWith("/api/files/") || encodedPath.contains("/avatar/file/"))

    fun build(
        context: Context,
        apiBaseUrlProvider: () -> String,
        tokenProvider: () -> String?,
        maxMemoryBytes: Long = Runtime.getRuntime().maxMemory(),
    ): ImageLoader {
        val memoryCachePercent = memoryCachePercentForHeap(maxMemoryBytes)
        return ImageLoader.Builder(context)
            .okHttpClient {
                val apiHost = apiBaseUrlProvider().toHttpUrlOrNull()?.host
                HttpClients.imageLoader()
                    .dns(PublicNetworkDns.create(setOfNotNull(apiHost)))
                    .addInterceptor { chain ->
                        val request = chain.request()
                        val shouldAttachAuth = isProtectedAppImageUrl(
                            apiHost = apiHost,
                            urlHost = request.url.host,
                            encodedPath = request.url.encodedPath,
                        )
                        val token = if (shouldAttachAuth) tokenProvider() else null
                        val nextRequest = if (token.isNullOrBlank()) {
                            request
                        } else {
                            request.newBuilder()
                                .header("Authorization", "Bearer $token")
                                .build()
                        }
                        chain.proceed(nextRequest)
                    }
                    .build()
            }
            .memoryCache {
                MemoryCache.Builder(context)
                    .maxSizePercent(memoryCachePercent)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("image_cache"))
                    .maxSizeBytes(ImageMemoryPolicy.DISK_CACHE_BYTES)
                    .build()
            }
            .crossfade(true)
            .components {
                add(VideoFrameDecoder.Factory())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .build()
    }

    @OptIn(ExperimentalCoilApi::class)
    fun clearCaches(context: Context) {
        val loader = Coil.imageLoader(context)
        loader.memoryCache?.clear()
        loader.diskCache?.clear()
    }

    fun clearMemoryCache(context: Context) {
        try {
            Coil.imageLoader(context).memoryCache?.clear()
        } catch (_: Throwable) {
        }
    }
}
