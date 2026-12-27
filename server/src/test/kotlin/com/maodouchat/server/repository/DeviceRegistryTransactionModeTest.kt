package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class DeviceRegistryTransactionModeTest {

    @Test
    fun `device registry cluster uses suspend serverTransaction without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/DeviceRegistry.kt",
                entries = listOf(
                    """override\s+suspend\s+fun\s+isDeviceConfirmed\(""",
                    """override\s+suspend\s+fun\s+getDeviceIds\(""",
                    """override\s+suspend\s+fun\s+getConfirmedDeviceTargets\(""",
                ),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryConfirmation.kt",
                entries = listOf(
                    """suspend\s+fun\s+DeviceRegistry\.confirmDevice\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryLifecycle.kt",
                entries = listOf(
                    """suspend\s+fun\s+DeviceRegistry\.updateDeviceName\(""",
                    """suspend\s+fun\s+DeviceRegistry\.deleteDeviceAndRevokeSessionsGuarded\(""",
                    """suspend\s+fun\s+DeviceRegistry\.deleteDeviceGuarded\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryQueries.kt",
                entries = listOf(
                    """suspend\s+fun\s+DeviceRegistry\.getDeviceInfos\(""",
                    """suspend\s+fun\s+DeviceRegistry\.isAuthSessionBoundToDevice\(""",
                    """suspend\s+fun\s+DeviceRegistry\.getConfirmedDeviceForAuthSession\(""",
                    """suspend\s+fun\s+DeviceRegistry\.getDeviceIdForAuthSession\(""",
                ),
                expectedServerTransactions = 4,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryRegistration.kt",
                entries = listOf(
                    """suspend\s+fun\s+DeviceRegistry\.touchDevice\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryReset.kt",
                entries = listOf(
                    """suspend\s+fun\s+DeviceRegistry\.resetDeviceIdentity\(""",
                ),
                expectedServerTransactions = 1,
            ),
        )

        var totalSuspended = 0
        targets.forEach { target ->
            val source = locate(target.relative).readText()
            target.entries.forEach { pattern ->
                assertTrue(
                    Regex(pattern).containsMatchIn(source),
                    "${target.relative} missing suspend entry matching: $pattern",
                )
            }
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "${target.relative} must not use blocking transaction",
            )
            assertFalse(
                BLOCKING_SERIALIZATION_RETRY.containsMatchIn(source),
                "${target.relative} must not use blocking withSerializationRetry",
            )
            assertFalse(
                RETURN_AT_TRANSACTION.containsMatchIn(source),
                "${target.relative} must not contain return@transaction",
            )
            val suspendedCount = SUSPENDED_IO_TRANSACTION.findAll(source).count()
            assertEquals(
                target.expectedServerTransactions,
                suspendedCount,
                "${target.relative} serverTransaction count mismatch",
            )
            totalSuspended += suspendedCount
        }
        assertEquals(12, totalSuspended, "DeviceRegistry cluster must contain 12 serverTransaction blocks")
    }

    @Test
    fun `interfaces delegates and in-tx helpers avoid nested transactions`() {
        val directory = locate("src/main/kotlin/com/maodouchat/server/repository/EncryptableDeviceDirectory.kt").readText()
        assertTrue(Regex("""suspend\s+fun\s+getConfirmedDeviceTargets\(""").containsMatchIn(directory))
        assertTrue(Regex("""fun\s+getConfirmedDeviceTargetsInTx\(""").containsMatchIn(directory))
        assertTrue(Regex("""suspend\s+fun\s+getDeviceIds\(""").containsMatchIn(directory))
        assertTrue(Regex("""suspend\s+fun\s+isDeviceConfirmed\(""").containsMatchIn(directory))
        assertTrue(Regex("""fun\s+isDeviceConfirmedInTx\(""").containsMatchIn(directory))

        val registry = locate("src/main/kotlin/com/maodouchat/server/repository/DeviceRegistry.kt").readText()
        assertTrue(registry.contains("::readIdentityKeyInTx"))
        assertTrue(registry.contains("internal fun readIdentityKeyInTx("))
        assertTrue(registry.contains("internal fun getDeviceIdsInTx("))
        assertFalse(registry.contains("suspend fun getDeviceIdsInTx("))
        assertTrue(registry.contains("override fun isDeviceConfirmedInTx("))
        assertTrue(registry.contains("override fun getConfirmedDeviceTargetsInTx("))

        val delegates = locate("src/main/kotlin/com/maodouchat/server/repository/SignalKeyDevices.kt").readText()
        listOf(
            "touchDevice",
            "confirmDevice",
            "updateDeviceName",
            "isAuthSessionBoundToDevice",
            "getDeviceIdForAuthSession",
            "getDeviceInfos",
            "deleteDeviceAndRevokeSessionsGuarded",
            "deleteDeviceGuarded",
        ).forEach { entry ->
            assertTrue(
                Regex("""suspend\s+fun\s+SignalKeyRepository\.$entry\(""").containsMatchIn(delegates),
                "SignalKeyDevices.kt missing suspend delegate: $entry",
            )
        }
        assertEquals(0, BLOCKING_TRANSACTION.findAll(delegates).count())
        assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(delegates).count())

        val lifecycle = locate("src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryLifecycle.kt").readText()
        assertTrue(lifecycle.contains(".purgeRetiredDeviceInTx(userId, deviceId)"))
        assertFalse(lifecycle.contains(".purgeRetiredDevice(userId, deviceId)"))

        val queries = locate("src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryQueries.kt").readText()
        assertTrue(queries.contains("getDeviceIdsInTx(userId, confirmedOnly = false)"))

        val registration = locate("src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryRegistration.kt").readText()
        assertTrue(registration.contains("internal fun DeviceRegistry.initialDeviceStatus("))
        assertFalse(registration.contains("suspend fun DeviceRegistry.initialDeviceStatus("))

        val retention = locate("src/main/kotlin/com/maodouchat/server/messaging/retention/MailboxRetentionService.kt").readText()
        assertTrue(retention.contains("internal fun purgeRetiredDeviceInTx("))

        val snapshotStore = locate("src/main/kotlin/com/maodouchat/server/messaging/v2/ConversationDeviceSnapshotStore.kt").readText()
        assertTrue(snapshotStore.contains("deviceDirectory.isDeviceConfirmedInTx(userId, deviceId)"))
        assertTrue(snapshotStore.contains("deviceDirectory.getConfirmedDeviceTargetsInTx(ids)"))
        assertFalse(snapshotStore.contains("deviceDirectory.isDeviceConfirmed("))
        assertFalse(snapshotStore.contains("deviceDirectory.getConfirmedDeviceTargets("))
    }

    @Test
    fun `lock ordering stays Users before SignalDevices and AuthSessions`() {
        val confirmation = locate("src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryConfirmation.kt").readText()
        val confirmUserLock = confirmation.indexOf("Users.selectAll()")
        val confirmTargetLock = confirmation.indexOf("val target = SignalDevices.selectAll()")
        val confirmApproverLock = confirmation.indexOf("val approver = SignalDevices.selectAll()")
        assertTrue(confirmUserLock in 0 until confirmTargetLock)
        assertTrue(confirmTargetLock < confirmApproverLock)

        val registration = locate("src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryRegistration.kt").readText()
        val touchUserLock = registration.indexOf("Users.selectAll()")
        val touchDeviceLock = registration.indexOf("val existing = SignalDevices.selectAll()")
        assertTrue(touchUserLock in 0 until touchDeviceLock)

        val lifecycle = locate("src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryLifecycle.kt").readText()
        val renameBlock = lifecycle.substringAfter("suspend fun DeviceRegistry.updateDeviceName(")
            .substringBefore("suspend fun DeviceRegistry.deleteDeviceAndRevokeSessionsGuarded(")
        assertTrue(renameBlock.indexOf("Users.selectAll()") in 0 until renameBlock.indexOf("SignalDevices.update"))

        val deleteBlock = lifecycle.substringAfter("suspend fun DeviceRegistry.deleteDeviceAndRevokeSessionsGuarded(")
            .substringBefore("suspend fun DeviceRegistry.deleteDeviceGuarded(")
        val deleteUserLock = deleteBlock.indexOf("Users.selectAll()")
        val deleteSessionLock = deleteBlock.indexOf("val revokedSessionIds = AuthSessions.selectAll()")
        assertTrue(deleteUserLock in 0 until deleteSessionLock)

        val reset = locate("src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryReset.kt").readText()
        val resetUserLock = reset.indexOf("Users.selectAll()")
        val resetSessionLock = reset.indexOf("val boundSessionIds = AuthSessions.selectAll()")
        assertTrue(resetUserLock in 0 until resetSessionLock)
    }

    @Test
    fun `device registry route callers do not open blocking transactions`() {
        listOf(
            "src/main/kotlin/com/maodouchat/server/plugins/signal/SignalKeyFetchRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/signal/SignalSealedSenderRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/signal/SignalKeyDeviceResetRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/signal/SignalKeyDeviceManageRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/signal/SignalKeyDeviceQueryRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/group/GroupAdminAuditLogRoutes.kt",
        ).forEach { relative ->
            val source = locate(relative).readText()
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "$relative must not open blocking transactions",
            )
        }
    }

    private data class TargetSpec(
        val relative: String,
        val entries: List<String>,
        val expectedServerTransactions: Int,
    )

    private fun locate(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf { file -> file.isFile }?.let { file -> return file }
            File(dir, "server/$relative").takeIf { file -> file.isFile }?.let { file -> return file }
            dir = dir.parentFile
        }
        fail("Source file not found: $relative (user.dir=${System.getProperty("user.dir")})")
    }

    private companion object {
        val BLOCKING_TRANSACTION = Regex("""(?<![A-Za-z0-9_])transaction\s*(?:\([^)]*\))?\s*\{""")
        val BLOCKING_SERIALIZATION_RETRY = Regex("""\bwithSerializationRetry\s*(?:\([^)]*\))?\s*\{""")
        val SUSPENDED_IO_TRANSACTION = Regex("""\bserverTransaction\s*\{""")
        val RETURN_AT_TRANSACTION = Regex("""return@transaction\b""")
    }
}
