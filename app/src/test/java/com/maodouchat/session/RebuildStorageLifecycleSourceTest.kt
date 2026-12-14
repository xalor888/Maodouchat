package com.maodouchat.session

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * P0-09 回归门禁：删库重建后必须重启 V2 runtime，并且不能继续复用持有已关闭库的 lazy 仓库。
 *
 * 先于实现落地：在旧代码上会因 rebuild 不重启 runtime / 三处 by lazy 缓存而红，
 * 修复后再绿，防止只改 runtime 却漏掉仓库与登录钩子。
 */
class RebuildStorageLifecycleSourceTest {

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        checkNotNull(dir) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    private fun read(relativePath: String): String =
        File(repoRoot, relativePath).readText()

    private fun assertNotLazy(source: String, property: String, owner: String) {
        val pattern = Regex("""val\s+$property\s*:[^\n=]*\bby\s+lazy""")
        assertFalse(
            pattern.containsMatchIn(source),
            "$owner.$property 不得 by lazy 缓存——删库重建后会持有已关闭的 DAO",
        )
    }

    @Test
    fun `rebuild delegates to ordered lifecycle that restarts runtime`() {
        val source = read("app/src/main/java/com/maodouchat/MaodouchatApp.kt")
        val rebuild = source
            .substringAfter("fun rebuildLocalStorage()")
            .substringBefore("override fun onLowMemory")
        assertTrue(
            rebuild.contains("rebuildLocalStorageLifecycle()"),
            "rebuildLocalStorage 必须委托给有序生命周期编排（含重新 open DB 与 start runtime）",
        )
    }

    @Test
    fun `app level repositories are not lazy caches over the closed database`() {
        val source = read("app/src/main/java/com/maodouchat/MaodouchatApp.kt")
        assertNotLazy(source, "notificationCenter", "MaodouchatApp")
        assertNotLazy(source, "userRepository", "MaodouchatApp")
        assertNotLazy(source, "chatRepository", "MaodouchatApp")
    }

    @Test
    fun `notification center resolves database provider per operation`() {
        val source = read("app/src/main/java/com/maodouchat/data/repository/NotificationCenterRepository.kt")
        assertFalse(
            Regex("""val\s+database\s*:\s*AppDatabase\s+by\s+lazy""").containsMatchIn(source),
            "NotificationCenterRepository 不得缓存 AppDatabase——重建后必须每次取 databaseProvider()",
        )
    }

    @Test
    fun `login success hook ensures runtime is started`() {
        // P1-UI-07：登录页在 isLoggedIn=true 后立刻被 popUpTo 销毁，钩子必须交给
        // 应用级协调器执行；这里同时锁住「接线」与「钩子本体」两段，防退化回内联 viewModelScope。
        val loginSource = read("app/src/main/java/com/maodouchat/ui/screen/login/LoginViewModel.kt")
        assertTrue(
            loginSource.contains("loginPostAuthInitializer(getApplication()).start()"),
            "登录成功后置初始化必须交给应用级协调器（不能挂在登录页 viewModelScope 上）",
        )
        val initializerSource = read("app/src/main/java/com/maodouchat/login/LoginPostAuthInitializer.kt")
        assertTrue(
            initializerSource.contains("ensureMessagingRuntimeStarted()"),
            "登录成功统一钩子必须在已登录会话上确保 V2 runtime 已 start",
        )
    }
}
