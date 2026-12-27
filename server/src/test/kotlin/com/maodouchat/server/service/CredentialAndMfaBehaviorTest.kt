package com.maodouchat.server.service

import com.maodouchat.server.config.AdminAccess
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.changePassword
import com.maodouchat.server.repository.login
import com.maodouchat.server.repository.loginWithFactors
import com.maodouchat.server.repository.register
import com.maodouchat.server.repository.resetPasswordByEmail
import com.maodouchat.server.repository.verifyAdminCredentials
import com.maodouchat.server.repository.verifyPassword
import com.maodouchat.server.testTotpCode
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * B02 凭证与 MFA 服务行为安全网：验证切换 `suspend` + `serverTransaction` 后，
 * 注册/引导互斥/登录/改密/重置/口令校验/管理员二次确认/TOTP 全生命周期语义不变。
 */
class CredentialAndMfaBehaviorTest {

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:cred-mfa-${kotlin.random.Random.nextInt(1_000_000)}-${COUNTER.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
    }

    @Test
    fun `register normalizes email trims name and rejects duplicates`(): Unit = runBlocking {
        setupDb()
        val userRepo = UserRepository()
        val longName = "  " + "A".repeat(80) + "  "
        val created = userRepo.register(longName, "  Alice@Example.COM ", "StrongPass1!")
        assertNotNull(created)
        assertEquals("alice@example.com", created.email)
        assertEquals("A".repeat(50), created.name)

        assertNull(userRepo.register("Alice Duplicate", "ALICE@example.com", "AnotherPass1!"))
        assertFalse(userRepo.verifyPassword(created.id, "wrong-password"))
        assertTrue(userRepo.verifyPassword(created.id, "StrongPass1!"))
    }

    @Test
    fun `bootstrap first user as admin serializes concurrent registrations`(): Unit = runBlocking {
        setupDb()
        val previous = System.getProperty(BOOTSTRAP_PROP)
        System.setProperty(BOOTSTRAP_PROP, "true")
        val createdIds = mutableListOf<String>()
        try {
            val userRepo = UserRepository()
            val results = listOf(
                async { userRepo.register("First", "first@example.com", "StrongPass1!") },
                async { userRepo.register("Second", "second@example.com", "StrongPass1!") },
            ).awaitAll()
            val users = results.filterNotNull()
            assertEquals(2, users.size)
            createdIds.addAll(users.map { user -> user.id })

            val admins = users.filter { user -> AdminAccess.isAdmin(user.id) }
            assertEquals(1, admins.size, "并发首次注册只能授予唯一一个主管理员")
        } finally {
            createdIds.forEach { userId -> AdminAccess.revokeAdmin(userId) }
            if (previous == null) System.clearProperty(BOOTSTRAP_PROP) else System.setProperty(BOOTSTRAP_PROP, previous)
        }
    }

    @Test
    fun `login enforces credentials deleted state suspension and updates lastSeen`(): Unit = runBlocking {
        setupDb()
        val userRepo = UserRepository()
        val user = assertNotNull(userRepo.register("Bob", "bob@example.com", "BobPass1!"))

        val missing = userRepo.loginWithFactors("nobody@example.com", "BobPass1!", null)
        assertFalse(missing.passwordOk)
        assertNull(missing.user)

        val wrong = userRepo.loginWithFactors("bob@example.com", "WrongPass!", null)
        assertFalse(wrong.passwordOk)
        assertNull(wrong.user)

        val ok = userRepo.loginWithFactors("BOB@example.com", "BobPass1!", null)
        assertTrue(ok.passwordOk)
        assertTrue(ok.totpOk)
        assertFalse(ok.totpEnabled)
        assertEquals(user.id, ok.user?.id)
        assertEquals(user.id, userRepo.login("bob@example.com", "BobPass1!")?.id)

        val recordedLastSeen = transaction {
            Users.selectAll().where { Users.id eq user.id }.first()[Users.lastSeen]
        }
        assertTrue(recordedLastSeen > 0L)

        transaction {
            Users.update({ Users.id eq user.id }) { row ->
                row[suspendedUntil] = System.currentTimeMillis() + 60_000L
            }
        }
        assertFalse(userRepo.loginWithFactors("bob@example.com", "BobPass1!", null).passwordOk)
        assertFalse(userRepo.verifyPassword(user.id, "BobPass1!"))

        transaction {
            Users.update({ Users.id eq user.id }) { row ->
                row[suspendedUntil] = 0L
                row[deletedAt] = System.currentTimeMillis()
            }
        }
        assertFalse(userRepo.loginWithFactors("bob@example.com", "BobPass1!", null).passwordOk)
        assertFalse(userRepo.verifyPassword(user.id, "BobPass1!"))
        assertFalse(userRepo.changePassword(user.id, "BobPass1!", "NewBobPass1!"))
        assertNull(userRepo.resetPasswordByEmail("bob@example.com", "NewBobPass1!"))
    }

    @Test
    fun `change and reset password update hash and validate state`(): Unit = runBlocking {
        setupDb()
        val userRepo = UserRepository()
        val user = assertNotNull(userRepo.register("Carol", "carol@example.com", "OldPass1!"))

        assertFalse(userRepo.changePassword(user.id, "WrongOld!", "NewPass1!"))
        assertTrue(userRepo.changePassword(user.id, "OldPass1!", "NewPass1!"))
        assertFalse(userRepo.verifyPassword(user.id, "OldPass1!"))
        assertTrue(userRepo.verifyPassword(user.id, "NewPass1!"))

        assertNull(userRepo.resetPasswordByEmail("missing@example.com", "ResetPass1!"))
        assertEquals(user.id, userRepo.resetPasswordByEmail("  CAROL@example.com ", "ResetPass1!"))
        assertFalse(userRepo.verifyPassword(user.id, "NewPass1!"))
        assertTrue(userRepo.verifyPassword(user.id, "ResetPass1!"))
    }

    @Test
    fun `totp lifecycle enforces replay protection backup code rotation and admin reauth`(): Unit = runBlocking {
        setupDb()
        val userRepo = UserRepository()
        val mfaService = MfaService()
        val user = assertNotNull(userRepo.register("Dana", "dana@example.com", "DanaPass1!"))

        assertFalse(mfaService.isTotpEnabled(user.id))
        assertNull(mfaService.beginTotpSetup("missing-user"))
        assertTrue(userRepo.verifyAdminCredentials(user.id, "DanaPass1!", null).secondFactorOk)
        assertFalse(userRepo.verifyAdminCredentials(user.id, "WrongPass!", null).passwordOk)

        val setup = assertNotNull(mfaService.beginTotpSetup(user.id))
        val secret = setup.first
        assertTrue(setup.second.startsWith("otpauth://"))
        assertNull(mfaService.confirmTotpSetup(user.id, "000000"))
        assertFalse(mfaService.isTotpEnabled(user.id))

        val now = System.currentTimeMillis()
        val currentCode = testTotpCode(secret, now)
        val initialBackupCodes = assertNotNull(mfaService.confirmTotpSetup(user.id, currentCode))
        assertEquals(8, initialBackupCodes.size)
        assertTrue(initialBackupCodes.all { code -> code.length == 8 && code.all(Char::isDigit) })
        assertTrue(mfaService.isTotpEnabled(user.id))

        val storedBackupRaw = transaction {
            Users.selectAll().where { Users.id eq user.id }.first()[Users.totpBackupCodes].orEmpty()
        }
        assertTrue(initialBackupCodes.none { code -> storedBackupRaw.contains(code) })
        assertFailsWith<IllegalArgumentException> { mfaService.beginTotpSetup(user.id) }

        assertNull(userRepo.login("dana@example.com", "DanaPass1!"))
        val replayedLogin = userRepo.loginWithFactors("dana@example.com", "DanaPass1!", currentCode)
        assertTrue(replayedLogin.passwordOk)
        assertTrue(replayedLogin.totpEnabled)
        assertFalse(replayedLogin.totpOk)
        assertNull(replayedLogin.user)

        val adminReauth = userRepo.verifyAdminCredentials(user.id, "DanaPass1!", currentCode)
        assertTrue(adminReauth.passwordOk)
        assertTrue(adminReauth.totpEnabled)
        assertTrue(adminReauth.secondFactorOk)

        val firstBackup = initialBackupCodes.first()
        val backupLogin = userRepo.loginWithFactors("dana@example.com", "DanaPass1!", firstBackup)
        assertTrue(backupLogin.totpOk)
        assertEquals(user.id, backupLogin.user?.id)
        val reusedBackup = userRepo.loginWithFactors("dana@example.com", "DanaPass1!", firstBackup)
        assertFalse(reusedBackup.totpOk)

        val secondBackup = initialBackupCodes[1]
        val adminBackup = userRepo.verifyAdminCredentials(user.id, "DanaPass1!", secondBackup)
        assertTrue(adminBackup.secondFactorOk)
        assertFalse(userRepo.verifyAdminCredentials(user.id, "DanaPass1!", secondBackup).secondFactorOk)

        val nextWindowCode = testTotpCode(secret, now + 30_000L)
        val rotatedCodes = assertNotNull(mfaService.regenerateBackupCodes(user.id, nextWindowCode))
        assertEquals(8, rotatedCodes.size)
        assertNotEquals(initialBackupCodes.toSet(), rotatedCodes.toSet())
        assertFalse(userRepo.loginWithFactors("dana@example.com", "DanaPass1!", initialBackupCodes[2]).totpOk)
        assertTrue(userRepo.loginWithFactors("dana@example.com", "DanaPass1!", rotatedCodes.first()).totpOk)

        assertFalse(mfaService.disableTotp(user.id, "000000"))
        assertTrue(mfaService.isTotpEnabled(user.id))
        assertTrue(mfaService.disableTotp(user.id, testTotpCode(secret, System.currentTimeMillis())))
        assertFalse(mfaService.isTotpEnabled(user.id))
        transaction {
            val row = Users.selectAll().where { Users.id eq user.id }.first()
            assertNull(row[Users.totpSecret])
            assertNull(row[Users.totpBackupCodes])
        }
    }

    private companion object {
        const val BOOTSTRAP_PROP = "BOOTSTRAP_FIRST_USER_AS_ADMIN"
        val COUNTER = AtomicInteger(0)
    }
}
