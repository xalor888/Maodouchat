package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubKeyFetcher
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ActivityPubKeyFetcherTest {

    private val uri = "https://b.test/users/bob"

    @Test
    fun `returns body for 2xx https`() = runBlocking {
        val fetcher = ActivityPubKeyFetcher(get = { 200 to """{"id":"$uri"}""" })
        assertEquals("""{"id":"$uri"}""", fetcher.fetch(uri).getOrThrow())
    }

    @Test
    fun `rejects non https without calling the transport`() = runBlocking {
        var called = false
        val fetcher = ActivityPubKeyFetcher(get = { called = true; 200 to "x" })
        assertTrue(fetcher.fetch("http://b.test/users/bob").isFailure)
        assertTrue(!called, "非 https 不应发出请求")
    }

    @Test
    fun `rejects redirects empty oversize and transport errors`() = runBlocking {
        assertTrue(ActivityPubKeyFetcher(get = { 302 to "x" }).fetch(uri).isFailure, "3xx 不得静默跟随")
        assertTrue(ActivityPubKeyFetcher(get = { 404 to "x" }).fetch(uri).isFailure)
        assertTrue(ActivityPubKeyFetcher(get = { 200 to "  " }).fetch(uri).isFailure)
        assertTrue(
            ActivityPubKeyFetcher(get = { 200 to "x".repeat(50) }, maxBodyChars = 10).fetch(uri).isFailure,
            "超限文档必须拒绝，避免被恶意膨胀拖垮",
        )
        assertTrue(ActivityPubKeyFetcher(get = { error("reset") }).fetch(uri).isFailure)
    }
}
