package com.maodouchat.server.repository

import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 资料域（昵称/状态/头像/用户名）从阻塞 `transaction {}` 切到 `serverTransaction` 后的行为安全网。
 * 断言全部走公开 API，覆盖路由层实际依赖的返回值语义（null 表示 400/404、不泄露匿名资料）。
 */
class ProfileServiceTransactionTest {

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:profile-tx-${Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("u1", "u2").forEach { id ->
                Users.insert {
                    it[Users.id] = id
                    it[Users.name] = id
                    it[Users.email] = "$id@test.local"
                    it[Users.passwordHash] = "x"
                }
            }
        }
    }

    @Test
    fun `update profile writes name and status but skips deleted users`() = runBlocking {
        setupDb()
        val repo = UserRepository()

        repo.updateProfile("u1", name = "  新名字  ", status = "忙")
        val updated = repo.getById("u1")
        assertNotNull(updated)
        assertEquals("新名字", updated.name, "昵称应 trim")
        assertEquals("忙", updated.status)

        transaction {
            Users.update({ Users.id eq "u1" }) { it[deletedAt] = System.currentTimeMillis() }
        }
        repo.updateProfile("u1", name = "幽灵")
        assertNull(repo.getById("u1"), "已注销用户不得被资料更新复活")
    }

    @Test
    fun `avatar replacement validates url and tracks previous value`() = runBlocking {
        setupDb()
        val repo = UserRepository()

        assertNull(repo.replaceAvatar("u1", "https://evil.example/a.png"), "非本服头像地址必须拒绝")
        assertNull(repo.replaceAvatar("missing", "/api/files/avatar/a.png"), "不存在的用户返回 null")

        val first = repo.replaceAvatar("u1", "/api/files/avatar/a.png")
        assertNotNull(first)
        assertNull(first.previousUrl)
        assertEquals("/api/files/avatar/a.png", first.currentUrl)
        assertTrue(repo.isCurrentAvatarUrl("/api/files/avatar/a.png"))
        assertFalse(repo.isCurrentAvatarUrl("/api/files/avatar/other.png"))

        val second = repo.replaceAvatar("u1", "/api/files/avatar/b.png")
        assertNotNull(second)
        assertEquals("/api/files/avatar/a.png", second.previousUrl)
        assertEquals("/api/files/avatar/b.png", second.currentUrl)

        val cleared = repo.replaceAvatar("u1", null)
        assertNotNull(cleared)
        assertEquals("/api/files/avatar/b.png", cleared.previousUrl)
        assertNull(cleared.currentUrl)
        assertFalse(repo.isCurrentAvatarUrl("/api/files/avatar/b.png"))
    }

    @Test
    fun `username set is normalized unique and cleared`() = runBlocking {
        setupDb()
        val repo = UserRepository()

        assertEquals("alice_x", repo.setUsername("u1", "@Alice_X"))
        assertEquals("bob", repo.setUsername("u2", "bob"))

        assertNull(repo.setUsername("u1", "bob"), "已被他人占用")
        assertEquals("bob", repo.setUsername("u2", "bob"), "本人重复设置同名应成功")
        assertNull(repo.setUsername("u2", "a"), "过短")
        assertNull(repo.setUsername("u2", "has space"), "非法字符")
        assertNull(repo.setUsername("u2", "   "))

        val found = repo.findByUsername("@ALICE_X")
        assertNotNull(found)
        assertEquals("u1", found.id)
        assertEquals("", found.email, "公开主页不得带邮箱")
        assertEquals("", found.status, "匿名访问隐藏状态")
        assertFalse(found.isOnline)

        assertTrue(repo.clearUsername("u1"))
        assertNull(repo.findByUsername("alice_x"))
        assertNull(repo.findByUsername(""), "空白用户名不查库")
    }
}
