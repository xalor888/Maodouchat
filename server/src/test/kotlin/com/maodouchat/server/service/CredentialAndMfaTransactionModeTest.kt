package com.maodouchat.server.service

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫 B02 凭证与 MFA 服务簇的事务模式：
 * 6 个服务文件共 12 个入口必须全部是 `suspend fun` 且内部使用 11 处 `serverTransaction {`，
 * 阻塞版 `transaction {` 归零；注册引导互斥使用 `Mutex.withLock` 而非 `synchronized`；
 * `UserRepositoryCredentials.kt` 7 个委托与 `OidcCallbackRoutes.kt` / `OidcSessionRoutes.kt` 调用点同步保持无冗余包装的挂起形态。
 */
class CredentialAndMfaTransactionModeTest {

    @Test
    fun `every credential and mfa entry uses a suspended IO transaction`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/CredentialRegistration.kt",
                prefixPattern = "suspend fun CredentialService\\.",
                functions = listOf("register"),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/CredentialLogin.kt",
                prefixPattern = "suspend fun CredentialService\\.",
                functions = listOf("login", "loginWithFactors"),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/CredentialPassword.kt",
                prefixPattern = "suspend fun CredentialService\\.",
                functions = listOf("changePassword", "resetPasswordByEmail", "verifyPassword"),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/CredentialAdminAuth.kt",
                prefixPattern = "suspend fun CredentialService\\.",
                functions = listOf("verifyAdminCredentials"),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/MfaTotpLifecycle.kt",
                prefixPattern = "suspend fun MfaService\\.",
                functions = listOf("beginTotpSetup", "confirmTotpSetup", "disableTotp", "regenerateBackupCodes"),
                expectedServerTransactions = 4,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/service/MfaVerification.kt",
                prefixPattern = "suspend fun MfaService\\.",
                functions = listOf("isTotpEnabled"),
                expectedServerTransactions = 1,
            ),
        )

        var totalSuspended = 0
        targets.forEach { target ->
            val source = locate(target.relative).readText()
            val missingSuspend = target.functions.filterNot { name ->
                Regex("""${target.prefixPattern}$name\(""").containsMatchIn(source)
            }
            assertEquals(emptyList(), missingSuspend, "${target.relative} 缺少 suspend fun：$missingSuspend")
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "${target.relative} 不得再使用阻塞版 transaction {",
            )
            val suspendedCount = SUSPENDED_IO_TRANSACTION.findAll(source).count()
            assertEquals(
                target.expectedServerTransactions,
                suspendedCount,
                "${target.relative} 的 serverTransaction { 数量不符",
            )
            totalSuspended += suspendedCount
        }
        assertEquals(11, totalSuspended, "凭证与 MFA 簇应共含 11 处 serverTransaction {")
    }

    @Test
    fun `first-user admin bootstrap uses coroutine Mutex instead of synchronized`() {
        val credentialService = locate("src/main/kotlin/com/maodouchat/server/service/CredentialService.kt").readText()
        assertTrue(credentialService.contains("internal val registrationMutex = Mutex()"))
        assertFalse(credentialService.contains("registrationLock = Any()"))

        val registration = locate("src/main/kotlin/com/maodouchat/server/service/CredentialRegistration.kt").readText()
        assertTrue(registration.contains("registrationMutex.withLock {"))
        assertFalse(registration.contains("synchronized("))
    }

    @Test
    fun `repository credential delegates remain suspend and oidc drops redundant IO wrappers`() {
        val delegates = locate("src/main/kotlin/com/maodouchat/server/repository/UserRepositoryCredentials.kt").readText()
        val expected = listOf(
            "register",
            "login",
            "loginWithFactors",
            "changePassword",
            "resetPasswordByEmail",
            "verifyPassword",
            "verifyAdminCredentials",
        )
        val missingSuspend = expected.filterNot { name ->
            Regex("""suspend fun UserRepository\.$name\(""").containsMatchIn(delegates)
        }
        assertEquals(emptyList(), missingSuspend, "UserRepositoryCredentials.kt 缺少 suspend fun：$missingSuspend")

        val oidcCallback = locate("src/main/kotlin/com/maodouchat/server/plugins/auth/OidcCallbackRoutes.kt").readText()
        assertTrue(
            oidcCallback.contains("CredentialService().register("),
            "OidcCallbackRoutes.kt 应包含 CredentialService().register( 调用点",
        )
        assertFalse(
            Regex("""withContext\(Dispatchers\.IO\)\s*\{\s*CredentialService\(\)\.register\(""").containsMatchIn(oidcCallback),
            "OidcCallbackRoutes.kt 不应再为已挂起的 CredentialService.register 套 withContext(Dispatchers.IO)",
        )
        val oidcSession = locate("src/main/kotlin/com/maodouchat/server/plugins/auth/OidcSessionRoutes.kt").readText()
        assertTrue(
            oidcSession.contains("MfaService().isTotpEnabled("),
            "OidcSessionRoutes.kt 应包含 MfaService().isTotpEnabled( 调用点",
        )
        assertFalse(
            Regex("""withContext\(Dispatchers\.IO\)\s*\{\s*MfaService\(\)\.isTotpEnabled\(""").containsMatchIn(oidcSession),
            "OidcSessionRoutes.kt 不应再为已挂起的 MfaService.isTotpEnabled 套 withContext(Dispatchers.IO)",
        )
    }

    private data class TargetSpec(
        val relative: String,
        val prefixPattern: String,
        val functions: List<String>,
        val expectedServerTransactions: Int,
    )

    private fun locate(relative: String): File {
        val candidates = listOf(File(relative), File("server", relative))
        return candidates.firstOrNull { candidate -> candidate.isFile }
            ?: fail("找不到源码文件 $relative，尝试路径：${candidates.map { candidate -> candidate.absolutePath }}")
    }

    private companion object {
        val BLOCKING_TRANSACTION = Regex("""(?<![A-Za-z0-9_])transaction\s*(?:\([^)]*\))?\s*\{""")
        val SUSPENDED_IO_TRANSACTION = Regex("""\bserverTransaction\s*\{""")
    }
}
