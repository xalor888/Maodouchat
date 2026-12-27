package com.maodouchat.server.repository

import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.ClientPrefsUpdateRequest
import com.maodouchat.server.service.MfaService
import com.maodouchat.server.testTotpCode
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.update
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import com.maodouchat.server.service.beginTotpSetup
import com.maodouchat.server.service.confirmTotpSetup
import com.maodouchat.server.service.isTotpEnabled

/**
 * XAL-29：登录会话轮换/重用、资料更新、TOTP 已启用守卫、推送 token 长度、偏好写入。
 */
class AuthTokenAndProfileFixTest {

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:auth-profile-fix-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            Users.insert {
                it[id] = "u1"
                it[Users.name] = "u1"
                it[Users.email] = "u1@test.local"
                it[Users.passwordHash] = "x"
            }
        }
    }

    @Test
    fun `refresh rotate succeeds then reuse compromises the session`(): Unit = runBlocking {
        setupDb()
        val repo = AuthTokenRepository()
        val issued = repo.issueRefreshToken("u1")
        val first = repo.rotateIfEligible(issued.token)
        assertTrue(first is RotateRefreshResult.Success, first.toString())

        val reuse = repo.rotateIfEligible(issued.token)
        assertTrue(reuse is SessionCompromised, reuse.toString())
        reuse as SessionCompromised
        assertEquals("u1", reuse.userId)
        assertEquals(issued.sessionId, reuse.sessionId)

        val rotated = first as RotateRefreshResult.Success
        val afterCompromise = repo.rotateIfEligible(rotated.refreshToken)
        assertTrue(
            afterCompromise is InvalidToken,
            afterCompromise.toString()
        )
        transaction {
            val session = AuthSessions.selectAll().where { AuthSessions.id eq issued.sessionId }.first()
            assertNotNull(session[AuthSessions.revokedAt])
        }
    }

    @Test
    fun `logout revokes refresh session so rotate fails`(): Unit = runBlocking {
        setupDb()
        val repo = AuthTokenRepository()
        val issued = repo.issueRefreshToken("u1")
        val revoked = repo.revokeAndGetSession(issued.token)
        assertNotNull(revoked)
        assertEquals("u1", revoked.userId)
        assertEquals(issued.sessionId, revoked.sessionId)
        val again = repo.rotateIfEligible(issued.token)
        assertTrue(again is InvalidToken, again.toString())
    }

    @Test
    fun `push token accepts 32 to 512 chars bound to active session only`() = runBlocking {
        setupDb()
        val authRepo = AuthTokenRepository()
        val pushRepo = PushTokenRepository()
        val issued = authRepo.issueRefreshToken("u1")
        val longToken = "A".repeat(400)
        assertTrue(pushRepo.register("u1", "dev-1", longToken, "ANDROID", 480, issued.sessionId))
        assertEquals(1, pushRepo.getForUser("u1").size)
        assertEquals(longToken, pushRepo.getForUser("u1").single().token)

        assertFalse(pushRepo.register("u1", "dev-1", "A".repeat(31), "ANDROID", 480, issued.sessionId))
        assertFalse(pushRepo.register("u1", "dev-1", "A".repeat(513), "ANDROID", 480, issued.sessionId))
        assertFalse(pushRepo.register("u1", "dev-1", "A".repeat(256), "ANDROID", 480, "missing-session"))

        assertTrue(authRepo.revokeSession("u1", issued.sessionId))
        assertFalse(pushRepo.register("u1", "dev-1", "B".repeat(256), "ANDROID", 480, issued.sessionId))
        assertTrue(pushRepo.getForUser("u1").isEmpty())
    }

    @Test
    fun `beginTotpSetup refuses to disable already enabled totp`(): Unit = runBlocking {
        setupDb()
        val mfaService = MfaService()
        val setup = mfaService.beginTotpSetup("u1")
        assertNotNull(setup)
        val secret = setup.first
        val now = System.currentTimeMillis()
        val codes = mfaService.confirmTotpSetup("u1", testTotpCode(secret, now))
        assertNotNull(codes)
        assertTrue(mfaService.isTotpEnabled("u1"))

        assertFailsWith<IllegalArgumentException> { mfaService.beginTotpSetup("u1") }
        assertTrue(mfaService.isTotpEnabled("u1"))
    }

    @Test
    fun `updateProfile skips deleted users and client prefs reject missing user`() {
        setupDb()
        val userRepo = UserRepository()
        runBlocking { userRepo.updateProfile("u1", name = "新名字", status = "忙") }
        val updated = runBlocking { userRepo.getById("u1") }
        assertNotNull(updated)
        assertEquals("新名字", updated.name)
        assertEquals("忙", updated.status)

        val prefs = ClientPrefsRepository()
        val saved = runBlocking { prefs.update("u1", ClientPrefsUpdateRequest(themeMode = "dark")) }
        assertEquals("dark", saved.themeMode)
        assertEquals("dark", runBlocking { prefs.get("u1") }.themeMode)

        assertFailsWith<IllegalArgumentException> {
            runBlocking { prefs.update("missing-user", ClientPrefsUpdateRequest(themeMode = "light")) }
        }

        transaction {
            Users.update({ Users.id eq "u1" }) {
                it[deletedAt] = System.currentTimeMillis()
            }
        }
        runBlocking { userRepo.updateProfile("u1", name = "幽灵") }
        assertNull(runBlocking { userRepo.getById("u1") })
        assertFailsWith<IllegalArgumentException> {
            runBlocking { prefs.update("u1", ClientPrefsUpdateRequest(themeMode = "light")) }
        }
    }
}

