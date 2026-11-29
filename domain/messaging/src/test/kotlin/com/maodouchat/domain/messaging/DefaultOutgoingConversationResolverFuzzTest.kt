// Fuzz / random-oracle tests for DefaultOutgoingConversationResolver (checklist line
// 931, 235th block). Test-only, zero production changes. The oracle re-implements the
// resolve decision tree from the production file: known-id precedence (active > ctor >
// painted id), painted / cached / fetched fallback, direct peer resolution, bot crypto
// bypass, offline fallback on IOException, session-change cancellation.
package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

private sealed interface ResolveOutcome235 {
    data class Ok(val conversationId: String, val peerUserId: String?) : ResolveOutcome235
    data class Fail(val kind: String, val message: String?) : ResolveOutcome235
}

private data class OracleResult235(
    val outcome: ResolveOutcome235,
    val fetchCount: Int,
    val createCount: Int,
    val cryptoCount: Int,
    val cachedWrites: List<String>,
    val offlineCalls: Int = 0,
)

private fun directPeerId235(chat: Chat, owner: String, contact: String): String? {
    if (chat.isGroup) return null
    return chat.participants.asSequence().map { it.id }
        .firstOrNull { it.isNotBlank() && it != owner }
        ?: contact.takeIf { it.isNotBlank() && it != owner && it != "me" }
}

private fun metadataReady235(chat: Chat, owner: String, contact: String): Boolean =
    chat.isGroup || directPeerId235(chat, owner, contact) != null

private fun prepareOracle235(
    chat: Chat,
    contact: String,
    botIds: Set<String>,
    cryptoReady: Boolean,
    cryptoAlreadyReady: Boolean,
    cryptoCount: Int,
): Pair<ResolveOutcome235, Int> {
    val peer = directPeerId235(chat, "owner", contact)
    if (!chat.isGroup && peer == null) {
        return ResolveOutcome235.Fail("IllegalStateException", "recipient") to cryptoCount
    }
    val requiresCrypto = chat.isGroup || !botIds.contains(peer.orEmpty())
    if (requiresCrypto && !cryptoAlreadyReady) {
        if (!cryptoReady) {
            return ResolveOutcome235.Fail("LocalCryptoNotReadyException", "signal_local_crypto_not_ready") to cryptoCount + 1
        }
        return ResolveOutcome235.Ok(chat.id, peer) to cryptoCount + 1
    }
    return ResolveOutcome235.Ok(chat.id, peer) to cryptoCount
}

private fun knownIdOracle235(active: String, ctor: String, painted: Chat?): String =
    active.takeIf { it.isNotBlank() }
        ?: ctor.takeIf { it.isNotBlank() }
        ?: painted?.id.orEmpty().takeIf { it.isNotBlank() }
        ?: ""

private fun knownPathOracle235(
    active: String,
    ctor: String,
    painted: Chat?,
    cached: Chat?,
    fetched: List<Chat>,
    contact: String,
    botIds: Set<String>,
    cryptoReady: Boolean,
): OracleResult235 {
    val known = knownIdOracle235(active, ctor, painted)
    val paintedOk = painted?.takeIf { it.id == known }
        ?.takeIf { metadataReady235(it, "owner", contact) }
    if (paintedOk != null) {
        val (outcome, crypto) = prepareOracle235(paintedOk, contact, botIds, cryptoReady, false, 0)
        return OracleResult235(outcome, 0, 0, crypto, emptyList())
    }
    // No id check on the cached row here: production takes whatever the port returns.
    val cachedOk = cached?.takeIf { metadataReady235(it, "owner", contact) }
    if (cachedOk != null) {
        val (outcome, crypto) = prepareOracle235(cachedOk, contact, botIds, cryptoReady, false, 0)
        return OracleResult235(outcome, 0, 0, crypto, emptyList())
    }
    val hit = fetched.firstOrNull { it.id == known }
        ?: return OracleResult235(
            ResolveOutcome235.Fail("IllegalStateException", "recipient"), 1, 0, 0, emptyList()
        )
    val (outcome, crypto) = prepareOracle235(hit, contact, botIds, cryptoReady, false, 0)
    return OracleResult235(outcome, 1, 0, crypto, listOf(hit.id))
}

private fun createPathOracle235(
    contact: String,
    botIds: Set<String>,
    cryptoReady: Boolean,
    createFailure: Throwable?,
    offline: Chat?,
    cachedDirect: Chat?,
    created: Chat,
): OracleResult235 {
    if (contact.isBlank()) {
        return OracleResult235(ResolveOutcome235.Fail("IllegalStateException", "recipient"), 0, 0, 0, emptyList())
    }
    if (contact == "owner" || contact == "me") {
        return OracleResult235(ResolveOutcome235.Fail("IllegalStateException", "self"), 0, 0, 0, emptyList())
    }
    if (cachedDirect != null && metadataReady235(cachedDirect, "owner", contact)) {
        val (outcome, crypto) = prepareOracle235(cachedDirect, contact, botIds, cryptoReady, false, 0)
        return OracleResult235(outcome, 0, 0, crypto, emptyList())
    }
    val isBot = botIds.contains(contact)
    var crypto = 0
    if (!isBot) {
        if (!cryptoReady) {
            // 未就绪也会先调一次 ensure 才抛错，计数为 1。
            return OracleResult235(
                ResolveOutcome235.Fail("LocalCryptoNotReadyException", "signal_local_crypto_not_ready"),
                0, 0, 1, emptyList(),
            )
        }
        crypto = 1
    }
    if (createFailure != null) {
        if (offline != null && createFailure is java.io.IOException) {
            val (outcome, cryptoAfter) = prepareOracle235(offline, contact, botIds, cryptoReady, !isBot, crypto)
            return OracleResult235(outcome, 0, 1, cryptoAfter, listOf(offline.id), offlineCalls = 1)
        }
        return OracleResult235(
            ResolveOutcome235.Fail(createFailure::class.simpleName ?: "Throwable", createFailure.message),
            0, 1, crypto, emptyList(),
        )
    }
    val (outcome, cryptoAfter) = prepareOracle235(created, contact, botIds, cryptoReady, !isBot, crypto)
    return OracleResult235(outcome, 0, 1, cryptoAfter, listOf(created.id))
}

class DefaultOutgoingConversationResolverFuzzTest {

    @Test
    fun randomKnownConversationMatchesOracle() = runTest {
        val r = Random(235101)
        val ids = listOf("c1", "c2", "c3")
        val contacts = listOf("", "alice", "bob", "owner", "me", "bot_x")
        repeat(300) { iter ->
            val active = if (r.nextInt(10) < 7) ids.random(r) else ""
            val ctor = if (r.nextInt(2) == 0) ids.random(r) else ""
            val painted = if (r.nextInt(10) < 6) randomChat235(r, ids + "other") else null
            val cached = if (r.nextInt(10) < 6) randomChat235(r, ids + "other") else null
            val fetched = List(r.nextInt(3)) { randomChat235(r, ids + "other") }
            val contact = contacts.random(r)
            val botIds = if (r.nextBoolean()) setOf("bot_x") else emptySet()
            val cryptoReady = r.nextBoolean()
            if (knownIdOracle235(active, ctor, painted).isBlank()) return@repeat
            val harness = Harness235(
                cached = cached, fetched = fetched, botIds = botIds, cryptoReady = cryptoReady,
            )
            val request = harness.request(
                activeConversationId = active,
                constructorConversationId = ctor,
                paintedConversation = painted,
                activeContactId = contact,
            )
            val expected = knownPathOracle235(
                active, ctor, painted, cached, fetched, contact, botIds, cryptoReady,
            )
            val result = harness.resolver.resolve(request)
            assertOutcome235(expected, result, harness, "known iter=$iter active=$active ctor=$ctor contact=$contact")
        }
    }

    @Test
    fun randomNewDirectCreateMatchesOracle() = runTest {
        val r = Random(235102)
        val contacts = listOf("", "alice", "bob", "owner", "me", "bot_x")
        repeat(300) { iter ->
            val contact = contacts.random(r)
            val botIds = if (r.nextBoolean()) setOf("bot_x") else emptySet()
            val cryptoReady = r.nextBoolean()
            val failureKind = r.nextInt(4)
            val createFailure: Throwable? = when (failureKind) {
                1 -> java.io.IOException("offline")
                2 -> RuntimeException("500")
                else -> null
            }
            val offline = if (r.nextInt(10) < 4) directChat235("offline-$contact", contact) else null
            val cachedDirect = if (r.nextInt(10) < 4) {
                directChat235("cached-direct-$contact", if (r.nextBoolean()) contact else "someone-else")
            } else {
                null
            }
            val created = directChat235("created-$contact", contact)
            var offlineCalls = 0
            val harness = Harness235(
                created = created,
                botIds = botIds,
                cryptoReady = cryptoReady,
                createFailure = createFailure,
                findCachedDirect = { if (cachedDirect != null && it == contact) cachedDirect else null },
                createOfflineDirect = offline?.let { offlineChat ->
                    { _: String, _: String, _: Boolean ->
                        offlineCalls += 1
                        offlineChat
                    }
                },
            )
            val expected = createPathOracle235(
                contact, botIds, cryptoReady, createFailure, offline, cachedDirect, created,
            )
            val result = harness.resolver.resolve(harness.request(activeContactId = contact))
            assertOutcome235(expected, result, harness, "create iter=$iter contact=$contact", offlineCalls)
        }
    }

    @Test
    fun randomResolveByPeerAccountIdMatchesOracle() = runTest {
        val r = Random(235103)
        val peers = listOf("", "alice", "bob", "owner", "me", "bot_x")
        repeat(300) { iter ->
            val peer = peers.random(r)
            val botIds = if (r.nextBoolean()) setOf("bot_x") else emptySet()
            val cryptoReady = r.nextBoolean()
            val created = directChat235("created-$peer", peer)
            val harness = Harness235(created = created, botIds = botIds, cryptoReady = cryptoReady)
            val expected = createPathOracle235(peer, botIds, cryptoReady, null, null, null, created)
            val actual: ResolveOutcome235 = try {
                val resolved = harness.resolver.resolve(peer)
                ResolveOutcome235.Ok(resolved.conversationId, null)
            } catch (e: Exception) {
                ResolveOutcome235.Fail(e::class.simpleName ?: "Throwable", e.message)
            }
            // The peer entry point always reports crypto ready; only the id is comparable here.
            val expectedOk = expected.outcome as? ResolveOutcome235.Ok
            if (expectedOk != null) {
                val actualOk = actual as? ResolveOutcome235.Ok
                assertEquals(expectedOk.conversationId, actualOk?.conversationId, "peer iter=$iter peer=$peer")
            } else {
                assertEquals(expected.outcome, actual, "peer iter=$iter peer=$peer")
            }
            assertEquals(expected.createCount, harness.createCount, "peer iter=$iter peer=$peer create")
            assertEquals(expected.cryptoCount, harness.cryptoCount, "peer iter=$iter peer=$peer crypto")
            assertEquals(expected.cachedWrites, harness.cachedWrites.map(Chat::id), "peer iter=$iter peer=$peer cache")
        }
    }

    @Test
    fun pinnedSessionCancellationAndErrorBranches() = runTest {
        // Session invalid before any io.
        run {
            val harness = Harness235(cached = directChat235("cached", "alice"))
            harness.sessionChecksBeforeInvalid = 0
            assertFailsWith<CancellationException> {
                harness.resolver.resolve(harness.request(activeConversationId = "cached"))
            }
            assertEquals(0, harness.fetchCount)
            assertEquals(0, harness.createCount)
            assertEquals(0, harness.cryptoCount)
        }
        // Session flips after fetch: no cache write.
        run {
            val harness = Harness235(fetched = listOf(groupChat235("group", 3)))
            harness.sessionChecksBeforeInvalid = 1
            assertFailsWith<CancellationException> {
                harness.resolver.resolve(harness.request(activeConversationId = "group"))
            }
            assertTrue(harness.cachedWrites.isEmpty())
        }
        // Session flips after create: created but not cached.
        run {
            val harness = Harness235()
            harness.sessionChecksBeforeInvalid = 2
            assertFailsWith<CancellationException> {
                harness.resolver.resolve(harness.request(activeContactId = "alice"))
            }
            assertEquals(1, harness.createCount)
            assertEquals(1, harness.cryptoCount)
            assertTrue(harness.cachedWrites.isEmpty())
        }
        // Crypto not ready: nothing created.
        run {
            val harness = Harness235(cryptoReady = false)
            val failure = harness.resolver.resolve(harness.request(activeContactId = "alice")).exceptionOrNull()
            assertIs<LocalCryptoNotReadyException>(failure)
            assertEquals("signal_local_crypto_not_ready", failure.message)
            assertEquals(0, harness.createCount)
        }
        // Blank token rejected before any io.
        run {
            val harness = Harness235(cached = directChat235("cached", "alice"))
            val failure = harness.resolver.resolve(harness.request(authToken = "")).exceptionOrNull()
            assertIs<IllegalStateException>(failure)
            assertEquals("login", failure.message)
            assertEquals(0, harness.fetchCount)
            assertEquals(0, harness.createCount)
            assertEquals(0, harness.cryptoCount)
        }
        // Fetch without a match fails without caching.
        run {
            val harness = Harness235(fetched = listOf(directChat235("other", "x")))
            val failure = harness.resolver.resolve(harness.request(activeConversationId = "group")).exceptionOrNull()
            assertIs<IllegalStateException>(failure)
            assertEquals("recipient", failure.message)
            assertEquals(1, harness.fetchCount)
            assertTrue(harness.cachedWrites.isEmpty())
        }
        // Non-IO create failure is not masked by the offline fallback.
        run {
            var offlineCalls = 0
            val harness = Harness235(
                createFailure = RuntimeException("500"),
                createOfflineDirect = { _, _, _ ->
                    offlineCalls += 1
                    directChat235("offline", "charlie")
                },
            )
            val failure = harness.resolver.resolve(harness.request(activeContactId = "charlie")).exceptionOrNull()
            assertIs<RuntimeException>(failure)
            assertEquals("500", failure.message)
            assertEquals(0, offlineCalls)
            assertTrue(harness.cachedWrites.isEmpty())
        }
        // IOException on create falls back to the offline direct chat.
        run {
            var offlineCalls = 0
            val harness = Harness235(
                networkErrorOnCreate = true,
                createOfflineDirect = { _, _, _ ->
                    offlineCalls += 1
                    directChat235("offline-direct-charlie", "charlie")
                },
            )
            val resolved = harness.resolver.resolve(harness.request(activeContactId = "charlie")).getOrThrow()
            assertEquals("offline-direct-charlie", resolved.conversation.id)
            assertEquals(1, offlineCalls)
            assertEquals(listOf("offline-direct-charlie"), harness.cachedWrites.map(Chat::id))
        }
    }

    private fun assertOutcome235(
        expected: OracleResult235,
        result: Result<ResolvedOutgoingConversation>,
        harness: Harness235,
        label: String,
        offlineCalls: Int = 0,
    ) {
        val actual: ResolveOutcome235 = result.fold(
            onSuccess = { ResolveOutcome235.Ok(it.conversation.id, it.peerUserId) },
            onFailure = { ResolveOutcome235.Fail(it::class.simpleName ?: "Throwable", it.message) },
        )
        assertEquals(expected.outcome, actual, label)
        assertEquals(expected.fetchCount, harness.fetchCount, "$label fetch")
        assertEquals(expected.createCount, harness.createCount, "$label create")
        assertEquals(expected.cryptoCount, harness.cryptoCount, "$label crypto")
        assertEquals(expected.cachedWrites, harness.cachedWrites.map(Chat::id), "$label cache")
        assertEquals(expected.offlineCalls, offlineCalls, "$label offline")
    }

    private fun randomChat235(r: Random, ids: List<String>): Chat {
        val isGroup = r.nextBoolean()
        val pool = listOf("owner", "alice", "bob", "bot_x", "")
        val participants = List(r.nextInt(4)) { User(pool.random(r), pool.random(r)) }
        return Chat(
            id = ids.random(r),
            participants = participants,
            isGroup = isGroup,
            chatType = if (isGroup) "GROUP" else "DIRECT",
        )
    }

    private class Harness235(
        private val cached: Chat? = null,
        private val fetched: List<Chat> = emptyList(),
        private val created: Chat = directChat235("created", "alice"),
        private val botIds: Set<String> = emptySet(),
        private val networkErrorOnCreate: Boolean = false,
        private val createFailure: Throwable? = null,
        private val cryptoReady: Boolean = true,
        private val findCachedDirect: (suspend (String) -> Chat?)? = null,
        private val createOfflineDirect: (suspend (String, String, Boolean) -> Chat)? = null,
    ) {
        var fetchCount = 0
        var createCount = 0
        var cryptoCount = 0
        var sessionChecksBeforeInvalid = Int.MAX_VALUE
        private var sessionChecks = 0
        val cachedWrites = mutableListOf<Chat>()
        val secretCreateFlags = mutableListOf<Boolean>()

        val resolver = DefaultOutgoingConversationResolver(
            getCachedConversation = { cached },
            fetchConversations = {
                fetchCount += 1
                fetched
            },
            createDirectConversation = { _, _, secret ->
                createCount += 1
                createFailure?.let { throw it }
                if (networkErrorOnCreate) throw java.io.IOException("offline")
                secretCreateFlags += secret
                created
            },
            cacheConversation = { cachedWrites += it },
            ensureLocalCryptoReady = { _, _ ->
                cryptoCount += 1
                cryptoReady
            },
            isBotUserId = botIds::contains,
            isOwnerSessionCurrent = {
                sessionChecks += 1
                sessionChecks <= sessionChecksBeforeInvalid
            },
            errors = OutgoingConversationErrors(
                notLoggedIn = { "login" },
                recipientNotReady = { "recipient" },
                cannotSendToSelf = { "self" },
            ),
            currentOwnerUserId = { "owner" },
            currentAuthToken = { "token" },
            findCachedDirectConversation = findCachedDirect,
            createOfflineDirectConversation = createOfflineDirect,
        )

        fun request(
            activeConversationId: String = "",
            constructorConversationId: String = "",
            paintedConversation: Chat? = null,
            activeContactId: String = "",
            createSecretConversation: Boolean = false,
            authToken: String = "token",
        ) = OutgoingConversationRequest(
            ownerUserId = "owner",
            authToken = authToken,
            activeConversationId = activeConversationId,
            constructorConversationId = constructorConversationId,
            paintedConversation = paintedConversation,
            activeContactId = activeContactId,
            createSecretConversation = createSecretConversation,
        )
    }

    private companion object {
        fun directChat235(id: String, peerId: String, chatType: String = "DIRECT") = Chat(
            id = id,
            participants = listOf(User(id = "owner", name = "Owner"), User(id = peerId, name = peerId)),
            chatType = chatType,
        )

        fun groupChat235(id: String, revision: Long) = Chat(
            id = id,
            participants = listOf(User(id = "owner", name = "Owner")),
            isGroup = true,
            chatType = "GROUP",
            memberRevision = revision,
        )
    }
}
