package com.maodouchat.server.repository

import com.maodouchat.server.auth.OidcSecretCipher
import com.maodouchat.server.auth.oidcGenerateCodeVerifier
import com.maodouchat.server.auth.oidcGenerateNonce
import com.maodouchat.server.auth.oidcGenerateState
import com.maodouchat.server.auth.oidcSha256Hex
import com.maodouchat.server.db.OauthIdentities
import com.maodouchat.server.db.OidcLoginStates
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OidcAuthRepositoryTest {
    private val cipher = OidcSecretCipher("test-oidc-repo-master-secret-0123456789abcdef")
    private val repo = OidcAuthRepository(cipher)

    @BeforeTest
    fun setUp() {
        Database.connect(
            url = "jdbc:h2:mem:oidc_auth_repo_${counter.incrementAndGet()};DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver",
            user = "sa",
            password = "",
        )
        initDatabase()
        transaction {
            insertUser("u1", "alice@example.com")
            insertUser("u2", "bob@example.com")
            insertUser("u_deleted", "deleted@example.com", deletedAt = 1_000L)
        }
    }

    @Test
    fun `create and consume login state round trips secrets without plaintext persistence`() = runBlocking {
        val stateHash = oidcSha256Hex(oidcGenerateState())
        val verifier = oidcGenerateCodeVerifier()
        val nonce = oidcGenerateNonce()
        val now = 1_700_000_000_000L

        repo.createLoginState(
            stateHash = stateHash,
            codeVerifier = verifier,
            nonce = nonce,
            mode = OidcLoginMode.LINK,
            linkUserId = "u1",
            redirectTo = "/settings?tab=security",
            nowMs = now,
        )

        val stored = transaction {
            OidcLoginStates.selectAll().where { OidcLoginStates.stateHash eq stateHash }.single()
        }
        assertFalse(stored[OidcLoginStates.codeVerifierEnc].contains(verifier))
        assertFalse(stored[OidcLoginStates.codeVerifierEnc].contains(nonce))
        assertEquals(oidcSha256Hex(nonce), stored[OidcLoginStates.nonceHash])
        assertEquals("link", stored[OidcLoginStates.mode])
        assertEquals("u1", stored[OidcLoginStates.linkUserId])
        assertEquals("/settings?tab=security", stored[OidcLoginStates.redirectTo])
        assertEquals(now + OidcAuthRepository.DEFAULT_STATE_TTL_MS, stored[OidcLoginStates.expiresAt])

        val consumed = repo.consumeLoginState(stateHash, nowMs = now + 100L)
        assertNotNull(consumed)
        assertEquals(verifier, consumed.codeVerifier)
        assertEquals(nonce, consumed.nonce)
        assertEquals(OidcLoginMode.LINK, consumed.mode)
        assertEquals("u1", consumed.linkUserId)
        assertEquals("/settings?tab=security", consumed.redirectTo)

        // 二次消费必须返回 null 且行已删除
        assertNull(repo.consumeLoginState(stateHash, nowMs = now + 200L))
        assertEquals(0L, transaction { OidcLoginStates.selectAll().count() })
    }

    @Test
    fun `create sanitizes redirectTo and validates inputs`() = runBlocking {
        val stateHash = oidcSha256Hex(oidcGenerateState())
        repo.createLoginState(
            stateHash = stateHash,
            codeVerifier = oidcGenerateCodeVerifier(),
            nonce = oidcGenerateNonce(),
            mode = OidcLoginMode.LOGIN,
            linkUserId = "ignored",
            redirectTo = "https://evil.example/steal",
            nowMs = 1_000L,
        )
        val consumed = repo.consumeLoginState(stateHash, nowMs = 1_001L)
        assertNotNull(consumed)
        assertEquals("/", consumed.redirectTo)
        assertNull(consumed.linkUserId)

        assertFailsWith<IllegalArgumentException> {
            repo.createLoginState(
                stateHash = "not-a-sha256",
                codeVerifier = oidcGenerateCodeVerifier(),
                nonce = oidcGenerateNonce(),
                mode = OidcLoginMode.LOGIN,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            repo.createLoginState(
                stateHash = oidcSha256Hex(oidcGenerateState()),
                codeVerifier = oidcGenerateCodeVerifier(),
                nonce = oidcGenerateNonce(),
                mode = OidcLoginMode.LINK,
                linkUserId = null,
            )
        }
    }

    @Test
    fun `expired state returns null and deletes row`() = runBlocking {
        val stateHash = oidcSha256Hex(oidcGenerateState())
        repo.createLoginState(
            stateHash = stateHash,
            codeVerifier = oidcGenerateCodeVerifier(),
            nonce = oidcGenerateNonce(),
            mode = OidcLoginMode.LOGIN,
            nowMs = 10_000L,
            ttlMs = 5_000L,
        )

        assertNull(repo.consumeLoginState(stateHash, nowMs = 15_000L))
        assertEquals(0L, transaction { OidcLoginStates.selectAll().count() })
    }

    @Test
    fun `deleteExpiredLoginStates removes only expired rows`() = runBlocking {
        val expiredHash = oidcSha256Hex(oidcGenerateState())
        val activeHash = oidcSha256Hex(oidcGenerateState())
        repo.createLoginState(
            stateHash = expiredHash,
            codeVerifier = oidcGenerateCodeVerifier(),
            nonce = oidcGenerateNonce(),
            mode = OidcLoginMode.LOGIN,
            nowMs = 1_000L,
            ttlMs = 1_000L,
        )
        repo.createLoginState(
            stateHash = activeHash,
            codeVerifier = oidcGenerateCodeVerifier(),
            nonce = oidcGenerateNonce(),
            mode = OidcLoginMode.LOGIN,
            nowMs = 1_000L,
            ttlMs = 10_000L,
        )

        assertEquals(1, repo.deleteExpiredLoginStates(nowMs = 2_000L))
        assertNotNull(repo.consumeLoginState(activeHash, nowMs = 2_000L))
        assertNull(repo.consumeLoginState(expiredHash, nowMs = 2_000L))
    }

    @Test
    fun `tampered nonce hash or ciphertext returns null and deletes row`() = runBlocking {
        val hash1 = oidcSha256Hex(oidcGenerateState())
        val hash2 = oidcSha256Hex(oidcGenerateState())
        repo.createLoginState(hash1, oidcGenerateCodeVerifier(), oidcGenerateNonce(), OidcLoginMode.LOGIN, nowMs = 100L)
        repo.createLoginState(hash2, oidcGenerateCodeVerifier(), oidcGenerateNonce(), OidcLoginMode.LOGIN, nowMs = 100L)
        transaction {
            OidcLoginStates.update({ OidcLoginStates.stateHash eq hash1 }) {
                it[nonceHash] = "0".repeat(64)
            }
            OidcLoginStates.update({ OidcLoginStates.stateHash eq hash2 }) {
                it[codeVerifierEnc] = "tampered-ciphertext"
            }
        }
        assertNull(repo.consumeLoginState(hash1, nowMs = 101L))
        assertNull(repo.consumeLoginState(hash2, nowMs = 101L))
        assertEquals(0L, transaction { OidcLoginStates.selectAll().count() })
    }

    @Test
    fun `concurrent consumeLoginState succeeds exactly once`() = runBlocking {
        val stateHash = oidcSha256Hex(oidcGenerateState())
        val verifier = oidcGenerateCodeVerifier()
        val nonce = oidcGenerateNonce()
        repo.createLoginState(
            stateHash = stateHash,
            codeVerifier = verifier,
            nonce = nonce,
            mode = OidcLoginMode.LOGIN,
            nowMs = 1_000L,
        )

        val workers = 8
        val startGate = CountDownLatch(1)
        val readyLatch = CountDownLatch(workers)
        val jobs = (1..workers).map {
            async(Dispatchers.IO) {
                readyLatch.countDown()
                startGate.await()
                repo.consumeLoginState(stateHash, nowMs = 1_100L)
            }
        }
        readyLatch.await()
        startGate.countDown()
        val results = jobs.awaitAll()
        val successes = results.filterNotNull()
        assertEquals(1, successes.size, "并发消费同一 state 只能成功一次")
        assertEquals(verifier, successes.single().codeVerifier)
        assertEquals(nonce, successes.single().nonce)
    }

    @Test
    fun `bind find list and unlink identity enforce constraints and user lifecycle`() = runBlocking {
        // 不存在或已注销用户
        assertEquals(
            BindIdentityResult.UserNotFound,
            repo.bindIdentity("authentik", "sub-missing", "no-such-user", "x@example.com", nowMs = 10L),
        )
        assertEquals(
            BindIdentityResult.UserNotFound,
            repo.bindIdentity("authentik", "sub-deleted", "u_deleted", "deleted@example.com", nowMs = 10L),
        )

        // 正常绑定与查询
        assertEquals(
            BindIdentityResult.Ok,
            repo.bindIdentity("authentik", "sub-1", "u1", "Alice@Example.com", nowMs = 100L),
        )
        val found = repo.findIdentity("authentik", "sub-1")
        assertNotNull(found)
        assertEquals("u1", found.userId)
        assertEquals("alice@example.com", found.email)
        assertEquals(100L, found.createdAt)

        // 幂等重复绑定同一用户（同步更新 email）
        assertEquals(
            BindIdentityResult.Ok,
            repo.bindIdentity("authentik", "sub-1", "u1", "alice.new@example.com", nowMs = 200L),
        )
        assertEquals("alice.new@example.com", repo.findIdentity("authentik", "sub-1")?.email)

        // 同一 (provider, subject) 绑定到其他用户 -> 冲突
        assertEquals(
            BindIdentityResult.AlreadyBoundToOtherUser,
            repo.bindIdentity("authentik", "sub-1", "u2", "bob@example.com", nowMs = 300L),
        )

        // 同一用户在同一 provider 绑定不同 subject -> 冲突
        assertEquals(
            BindIdentityResult.UserAlreadyHasDifferentSubject,
            repo.bindIdentity("authentik", "sub-2", "u1", "alice@example.com", nowMs = 300L),
        )

        // 同一用户可绑定不同 provider
        assertEquals(
            BindIdentityResult.Ok,
            repo.bindIdentity("keycloak", "kc-sub-1", "u1", "alice@example.com", nowMs = 400L),
        )
        assertEquals(2, repo.listIdentities("u1").size)

        // 解绑仅影响指定 provider
        assertTrue(repo.unlinkIdentity("authentik", "u1"))
        assertFalse(repo.unlinkIdentity("authentik", "u1"))
        assertNull(repo.findIdentity("authentik", "sub-1"))
        assertNotNull(repo.findIdentity("keycloak", "kc-sub-1"))
        assertEquals(1L, transaction { OauthIdentities.selectAll().count() })
    }

    @Test
    fun `findUserByVerifiedEmail returns only active user`() = runBlocking {
        val active = repo.findUserByVerifiedEmail("  ALICE@Example.com ")
        assertNotNull(active)
        assertEquals("u1", active.id)
        assertNull(repo.findUserByVerifiedEmail("deleted@example.com"))
        assertNull(repo.findUserByVerifiedEmail("unknown@example.com"))
    }

    private fun insertUser(id: String, email: String, deletedAt: Long? = null) {
        Users.insert {
            it[Users.id] = id
            it[Users.name] = id
            it[Users.email] = email
            it[Users.passwordHash] = "hash"
            it[Users.deletedAt] = deletedAt
        }
    }

    companion object {
        private val counter = AtomicInteger()
    }
}
