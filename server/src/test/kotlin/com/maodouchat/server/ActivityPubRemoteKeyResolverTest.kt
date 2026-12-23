package com.maodouchat.server

import com.maodouchat.server.plugins.ActivityPubRemoteKeyResolver
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ActivityPubRemoteKeyResolverTest {

    private val keyId = "https://b.test/users/bob#main-key"
    private val actorUri = "https://b.test/users/bob"

    private fun actorDoc(
        id: String = keyId,
        owner: String = actorUri,
        pem: String = "-----BEGIN PUBLIC KEY-----\nAAAA\n-----END PUBLIC KEY-----",
    ) = """{"id":"$actorUri","publicKey":{"id":"$id","owner":"$owner","publicKeyPem":"$pem"}}"""

    @Test
    fun `resolves matching key and caches it`() = runBlocking {
        var calls = 0
        var now = 0L
        val resolver = ActivityPubRemoteKeyResolver(
            fetch = { calls++; Result.success(actorDoc()) },
            ttlMs = 1_000L,
            clock = { now },
        )

        val first = resolver.resolve(keyId).getOrThrow()
        val second = resolver.resolve(keyId).getOrThrow()

        assertEquals(actorUri, first.ownerUri)
        assertEquals(first.publicKeyPem, second.publicKeyPem)
        assertEquals(1, calls, "TTL 内应命中缓存，只拉一次")
        now = 1_001L
        resolver.resolve(keyId).getOrThrow()
        assertEquals(2, calls, "过期后应重新拉取")
    }

    @Test
    fun `rejects owner mismatch so one actor cannot claim another key`() = runBlocking {
        val resolver = ActivityPubRemoteKeyResolver(
            fetch = { Result.success(actorDoc(owner = "https://evil.test/users/x")) },
        )

        assertTrue(resolver.resolve(keyId).isFailure, "owner 与 keyId 推导出的 actor 不一致必须拒绝")
    }

    @Test
    fun `rejects mismatched key id missing pem and malformed document`() = runBlocking {
        val mismatched = ActivityPubRemoteKeyResolver(fetch = { Result.success(actorDoc(id = "https://b.test/users/bob#other")) })
        assertTrue(mismatched.resolve(keyId).isFailure)

        val noPem = ActivityPubRemoteKeyResolver(fetch = { Result.success(actorDoc(pem = "not a pem")) })
        assertTrue(noPem.resolve(keyId).isFailure)

        val badJson = ActivityPubRemoteKeyResolver(fetch = { Result.success("not json") })
        assertTrue(badJson.resolve(keyId).isFailure)
    }

    @Test
    fun `propagates fetch failure and does not cache it`() = runBlocking {
        var calls = 0
        val resolver = ActivityPubRemoteKeyResolver(
            fetch = { calls++; Result.failure(IllegalStateException("network down")) },
        )

        assertTrue(resolver.resolve(keyId).isFailure)
        assertTrue(resolver.resolve(keyId).isFailure)
        assertEquals(2, calls, "失败不应被缓存，否则一次抖动会长期拉黑对方")
    }

    @Test
    fun `rejects invalid key id without any fetch`() = runBlocking {
        var calls = 0
        val resolver = ActivityPubRemoteKeyResolver(fetch = { calls++; Result.success(actorDoc()) })

        assertTrue(resolver.resolve("http://b.test/users/bob#main-key").isFailure)
        assertTrue(resolver.resolve("#main-key").isFailure)
        assertEquals(0, calls)
    }
}
