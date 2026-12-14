package com.maodouchat.bootstrap

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * P0-10 回归门禁：`:pushdaemon` 子进程不得执行 MaodouchatApp.onCreate() 的主进程 bootstrap。
 *
 * 先于纯函数测试落地：在旧实现上它会因「onCreate 顶部没有进程判断」而红，
 * 修复后再绿，避免只测新函数却漏掉接线。
 */
class PushDaemonProcessGateSourceTest {

    private val repoRoot: File = run {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        checkNotNull(dir) { "找不到仓库根（含 settings.gradle.kts）" }
    }

    @Test
    fun `onCreate gates subprocess before app bootstrap`() {
        val source = File(repoRoot, "app/src/main/java/com/maodouchat/MaodouchatApp.kt").readText()
        val onCreate = source.substringAfter("override fun onCreate()")
        val gate = onCreate.indexOf("shouldRunAppBootstrap(")
        assertTrue(gate >= 0, "onCreate 顶部必须调用 shouldRunAppBootstrap 进程门禁")
        val instance = onCreate.indexOf("instance = this")
        assertTrue(gate < instance, "进程门禁必须早于 instance/DB/Crypto/WS/Runtime 初始化")
        val guard = onCreate.substring(gate, instance)
        assertTrue(guard.contains("return"), "子进程命中门禁后必须立即 return")
        assertTrue(guard.contains("skip bootstrap"), "子进程必须留下可观测的 skip bootstrap 日志")
    }

    @Test
    fun `pushdaemon service stays free of db crypto and runtime`() {
        val source = File(
            repoRoot,
            "app/src/main/java/com/maodouchat/push/PushDaemonService.kt",
        ).readText().replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
        listOf(
            "AppDatabase",
            "SignalProtocol",
            "PersistentSignalProtocolStore",
            "MessagingV2Runtime",
            "WebSocketClient",
            "MaodouchatApp",
        ).forEach { forbidden ->
            assertTrue(
                !source.contains(forbidden),
                "PushDaemonService 运行在 :pushdaemon，不得引用 $forbidden",
            )
        }
    }
}
