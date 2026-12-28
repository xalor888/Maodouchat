package com.maodouchat.bootstrap

import com.maodouchat.perf.ImageMemoryPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppImageLoaderFactoryTest {

    @Test
    fun `memoryCachePercentForHeap uses low memory ratio at and below threshold`() {
        assertEquals(
            ImageMemoryPolicy.MEMORY_CACHE_PERCENT_LOW,
            AppImageLoaderFactory.memoryCachePercentForHeap(
                ImageMemoryPolicy.LOW_MEMORY_HEAP_THRESHOLD_BYTES,
            ),
        )
        assertEquals(
            ImageMemoryPolicy.MEMORY_CACHE_PERCENT_LOW,
            AppImageLoaderFactory.memoryCachePercentForHeap(
                ImageMemoryPolicy.LOW_MEMORY_HEAP_THRESHOLD_BYTES - 1L,
            ),
        )
        assertEquals(
            ImageMemoryPolicy.MEMORY_CACHE_PERCENT_NORMAL,
            AppImageLoaderFactory.memoryCachePercentForHeap(
                ImageMemoryPolicy.LOW_MEMORY_HEAP_THRESHOLD_BYTES + 1L,
            ),
        )
    }

    @Test
    fun `isProtectedAppImageUrl attaches auth only for same-host file and avatar paths`() {
        assertTrue(
            AppImageLoaderFactory.isProtectedAppImageUrl(
                apiHost = "chat.example.com",
                urlHost = "chat.example.com",
                encodedPath = "/api/files/abc123",
            ),
        )
        assertTrue(
            AppImageLoaderFactory.isProtectedAppImageUrl(
                apiHost = "chat.example.com",
                urlHost = "chat.example.com",
                encodedPath = "/api/users/u1/avatar/file/v2",
            ),
        )
        assertFalse(
            AppImageLoaderFactory.isProtectedAppImageUrl(
                apiHost = "chat.example.com",
                urlHost = "cdn.example.com",
                encodedPath = "/api/files/abc123",
            ),
        )
        assertFalse(
            AppImageLoaderFactory.isProtectedAppImageUrl(
                apiHost = "chat.example.com",
                urlHost = "chat.example.com.evil.com",
                encodedPath = "/api/files/abc123",
            ),
        )
        assertFalse(
            AppImageLoaderFactory.isProtectedAppImageUrl(
                apiHost = null,
                urlHost = "chat.example.com",
                encodedPath = "/api/files/abc123",
            ),
        )
        assertFalse(
            AppImageLoaderFactory.isProtectedAppImageUrl(
                apiHost = "chat.example.com",
                urlHost = "chat.example.com",
                encodedPath = "/public/logo.png",
            ),
        )
    }
}
