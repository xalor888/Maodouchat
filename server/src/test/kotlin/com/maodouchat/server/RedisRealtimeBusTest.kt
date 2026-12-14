package com.maodouchat.server

import com.maodouchat.server.plugins.RedisRealtimeBus
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * B08：两个 [RedisRealtimeBus] 实例模拟两个服务节点，连同一个真实 Redis。
 *
 * 不用 H2/内存替身：Redis pub/sub 的跨连接投递、频道隔离与重连行为只有真 Redis 能覆盖。
 * CI 用 Server job 的 redis service，并设置 REDIS_TEST_URL；本地无该变量时用 docker run
 * 起一个临时 redis:7-alpine（随机宿主端口，测试后强制删除）。
 */
@Tag("redis")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RedisRealtimeBusTest {

    private lateinit var redisUrl: String
    private var containerName: String? = null
    private val shutdownHook = Thread { removeContainer() }

    @BeforeAll
    fun startRedis() {
        val configured = System.getenv("REDIS_TEST_URL")?.trim().orEmpty()
        if (configured.isNotEmpty()) {
            redisUrl = configured
            return
        }

        val name = "maodou-redis-it-${UUID.randomUUID().toString().replace("-", "").take(10)}"
        val (exit, output) = runCommand(
            180,
            "docker", "run", "--rm", "-d", "--name", name,
            "-p", "127.0.0.1::6379", "redis:7-alpine",
        )
        check(exit == 0) { "docker run redis:7-alpine failed (exit=$exit): $output" }
        containerName = name
        try {
            Runtime.getRuntime().addShutdownHook(shutdownHook)
        } catch (_: IllegalStateException) {
            // JVM 已经在关闭；@AfterAll 仍会尝试清理。
        }

        val (portExit, portOutput) = runCommand(30, "docker", "port", name, "6379/tcp")
        check(portExit == 0) { "docker port failed (exit=$portExit): $portOutput" }
        val port = portOutput.trim().substringAfterLast(':').toIntOrNull()
            ?: error("unexpected docker port output: $portOutput")
        redisUrl = "redis://127.0.0.1:$port/0"
        waitUntilRedisAnswers(name)
    }

    @AfterAll
    fun stopRedis() {
        removeContainer()
        try {
            Runtime.getRuntime().removeShutdownHook(shutdownHook)
        } catch (_: IllegalStateException) {
        }
    }

    @Test
    fun `publish from node A reaches node B and each node only delivers to its own users`() = runBlocking {
        val channel = "maodouchat:test:${UUID.randomUUID().toString().replace("-", "")}"
        val usersOnA = setOf("user-a")
        val usersOnB = setOf("user-b")
        val receivedOnA = Channel<Pair<String, String>>(Channel.UNLIMITED)
        val receivedOnB = Channel<Pair<String, String>>(Channel.UNLIMITED)

        val nodeA = RedisRealtimeBus(redisUrl, channel) { userId, message ->
            if (userId in usersOnA) receivedOnA.send(userId to message)
        }
        val nodeB = RedisRealtimeBus(redisUrl, channel) { userId, message ->
            if (userId in usersOnB) receivedOnB.send(userId to message)
        }
        try {
            nodeA.start()
            nodeB.start()

            val aToB = """{"type":"WAKEUP","text":"hello \"B\"","nested":"中文"}"""
            nodeA.publish("user-b", aToB)
            val deliveredToB = withTimeout(15_000) { receivedOnB.receive() }
            assertEquals("user-b", deliveredToB.first)
            assertEquals(aToB, deliveredToB.second)

            // 发布节点自己也订阅了频道，但 user-b 不在 A 的本地注册表里，不能被投递。
            delay(300)
            assertTrue(receivedOnA.tryReceive().isFailure, "node A must not deliver user-b locally")

            val bToA = """{"type":"TYPING","text":"reply from B"}"""
            nodeB.publish("user-a", bToA)
            val deliveredToA = withTimeout(15_000) { receivedOnA.receive() }
            assertEquals("user-a", deliveredToA.first)
            assertEquals(bToA, deliveredToA.second)

            delay(300)
            assertTrue(receivedOnB.tryReceive().isFailure, "node B must not deliver user-a locally")
        } finally {
            nodeA.close()
            nodeB.close()
            receivedOnA.close()
            receivedOnB.close()
        }
    }

    private fun waitUntilRedisAnswers(name: String) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        var lastOutput = ""
        while (System.nanoTime() < deadline) {
            val (exit, output) = runCommand(5, "docker", "exec", name, "redis-cli", "ping")
            lastOutput = output.trim()
            if (exit == 0 && lastOutput == "PONG") return
            Thread.sleep(200)
        }
        error("redis did not answer PING within 30s (last=$lastOutput)")
    }

    private fun removeContainer() {
        val name = synchronized(this) {
            val current = containerName
            containerName = null
            current
        } ?: return
        runCommand(30, "docker", "rm", "-f", name)
    }

    private fun runCommand(timeoutSeconds: Long, vararg command: String): Pair<Int, String> {
        val outputFile = Files.createTempFile("maodou-redis-it", ".log").toFile()
        return try {
            val process = try {
                ProcessBuilder(*command)
                    .redirectErrorStream(true)
                    .redirectOutput(outputFile)
                    .start()
            } catch (e: IOException) {
                error("cannot run ${command.joinToString(" ")}: ${e.message}")
            }
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                error("command timed out after ${timeoutSeconds}s: ${command.joinToString(" ")}")
            }
            process.exitValue() to outputFile.readText()
        } finally {
            outputFile.delete()
        }
    }
}
