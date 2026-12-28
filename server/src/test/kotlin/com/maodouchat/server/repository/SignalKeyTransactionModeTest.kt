package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class SignalKeyTransactionModeTest {

    @Test
    fun `signal key cluster uses suspend serverTransaction without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/IdentityAndSignedKeyStore.kt",
                entries = listOf(
                    """suspend\s+fun\s+getIdentityKey\(""",
                    """suspend\s+fun\s+getDeviceId\(""",
                    """suspend\s+fun\s+getSignedPreKey\(""",
                    """suspend\s+fun\s+getSignedPreKeySignature\(""",
                ),
                expectedServerTransactions = 4,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/PreKeyStore.kt",
                entries = listOf(
                    """suspend\s+fun\s+consumePreKey\(""",
                    """suspend\s+fun\s+peekPreKey\(""",
                    """suspend\s+fun\s+purgeConsumedPreKeys\(""",
                ),
                expectedServerTransactions = 3,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/SignalKeyBundleRead.kt",
                entries = listOf(
                    """suspend\s+fun\s+SignalKeyRepository\.getBundle\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/SignalKeyPackageUploading.kt",
                entries = listOf(
                    """suspend\s+fun\s+SignalKeyRepository\.uploadKeyPackage\(""",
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
        assertEquals(9, totalSuspended, "SignalKey cluster must contain 9 serverTransaction blocks")
    }

    @Test
    fun `in-tx helpers and delegates avoid nested transactions and duplicate device touch`() {
        val identityAndSigned = locate("src/main/kotlin/com/maodouchat/server/repository/IdentityAndSignedKeyStore.kt").readText()
        listOf(
            "getIdentityKeyInTx",
            "getDeviceIdInTx",
            "getSignedPreKeyInTx",
            "getSignedPreKeySignatureInTx",
        ).forEach { helper ->
            assertTrue(identityAndSigned.contains("internal fun $helper("))
            assertFalse(identityAndSigned.contains("suspend fun $helper("))
        }

        val preKeyStore = locate("src/main/kotlin/com/maodouchat/server/repository/PreKeyStore.kt").readText()
        listOf(
            "internal fun consumePreKeyInTx(",
            "internal fun peekPreKeyInTx(",
            "fun uploadPreKeyInTx(",
        ).forEach { helper ->
            assertTrue(preKeyStore.contains(helper))
        }
        assertFalse(preKeyStore.contains("suspend fun consumePreKeyInTx("))
        assertFalse(preKeyStore.contains("suspend fun peekPreKeyInTx("))
        assertFalse(preKeyStore.contains("suspend fun uploadPreKeyInTx("))

        val bundleRead = locate("src/main/kotlin/com/maodouchat/server/repository/SignalKeyBundleRead.kt").readText()
        listOf(
            "lockUserRow(userId)",
            "identityKeyStore.getIdentityKeyInTx(userId, deviceId)",
            "readSingleKeyDataInTx(userId, deviceId, KEY_TYPE_REGISTRATION_ID)",
            "identityKeyStore.getDeviceIdInTx(userId, deviceId)",
            "signedPreKeyStore.getSignedPreKeyInTx(userId, deviceId)",
            "signedPreKeyStore.getSignedPreKeySignatureInTx(userId, deviceId)",
            "preKeyStore.consumePreKeyInTx(userId, deviceId)",
            "preKeyStore.peekPreKeyInTx(userId, deviceId)",
        ).forEach { call ->
            assertTrue(bundleRead.contains(call), "SignalKeyBundleRead.kt missing in-tx call: $call")
        }
        listOf(
            ".getIdentityKey(",
            ".getDeviceId(",
            ".getSignedPreKey(",
            ".getSignedPreKeySignature(",
            ".consumePreKey(",
            ".peekPreKey(",
        ).forEach { forbidden ->
            assertFalse(bundleRead.contains(forbidden), "SignalKeyBundleRead.kt must not nest transaction via $forbidden")
        }

        val uploading = locate("src/main/kotlin/com/maodouchat/server/repository/SignalKeyPackageUploading.kt").readText()
        assertTrue(uploading.contains("lockUserRow(userId)"))
        assertTrue(uploading.contains("preKeyStore.uploadPreKeyInTx(userId, deviceId, it)"))
        assertTrue(uploading.contains("deviceRegistry.touchDeviceInTx(userId, deviceId, deviceName)"))
        assertTrue(uploading.contains("resetIdentityMismatchCountInTx(authSessionId)"))
        assertFalse(uploading.contains("deviceRegistry.touchDevice("))

        val packageStore = locate("src/main/kotlin/com/maodouchat/server/repository/SignalKeyPackageStore.kt").readText()
        assertTrue(packageStore.contains("internal fun readSingleKeyDataInTx("))
        assertTrue(packageStore.contains("internal fun lockUserRow(userId: String): Boolean"))
        assertFalse(packageStore.contains("fun touchDeviceInTx("))
        assertFalse(packageStore.contains("fun initialDeviceStatus("))
        assertEquals(0, BLOCKING_TRANSACTION.findAll(packageStore).count())
        assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(packageStore).count())

        val registration = locate("src/main/kotlin/com/maodouchat/server/repository/DeviceRegistryRegistration.kt").readText()
        assertTrue(registration.contains("internal fun DeviceRegistry.touchDeviceInTx("))
        assertFalse(registration.contains("suspend fun DeviceRegistry.touchDeviceInTx("))

        val delegates = locate("src/main/kotlin/com/maodouchat/server/repository/SignalKeyDevices.kt").readText()
        listOf("getIdentityKey", "getDeviceId", "purgeConsumedPreKeys").forEach { entry ->
            assertTrue(
                Regex("""suspend\s+fun\s+SignalKeyRepository\.$entry\(""").containsMatchIn(delegates),
                "SignalKeyDevices.kt missing suspend delegate: $entry",
            )
        }
        assertEquals(0, BLOCKING_TRANSACTION.findAll(delegates).count())
        assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(delegates).count())
    }

    @Test
    fun `lock ordering stays Users before AuthSessions, SignalDevices, and SignalKeys`() {
        val bundleRead = locate("src/main/kotlin/com/maodouchat/server/repository/SignalKeyBundleRead.kt").readText()
        val bundleUserLock = bundleRead.indexOf("lockUserRow(userId)")
        val bundleDeviceLock = bundleRead.indexOf("SignalDevices.selectAll()")
        assertTrue(bundleUserLock in 0 until bundleDeviceLock)

        val uploading = locate("src/main/kotlin/com/maodouchat/server/repository/SignalKeyPackageUploading.kt").readText()
        val uploadUserLock = uploading.indexOf("lockUserRow(userId)")
        val uploadSessionLock = uploading.indexOf("AuthSessions.selectAll()")
        val uploadKeyLock = uploading.indexOf("readSingleKeyDataInTx(userId, deviceId, KEY_TYPE_IDENTITY, forUpdate = true)")
        val uploadTouchDevice = uploading.indexOf("deviceRegistry.touchDeviceInTx(userId, deviceId, deviceName)")
        assertTrue(uploadUserLock in 0 until uploadSessionLock)
        assertTrue(uploadSessionLock < uploadKeyLock)
        assertTrue(uploadKeyLock < uploadTouchDevice)
    }

    @Test
    fun `signal key route and runner callers do not open blocking transactions`() {
        listOf(
            "src/main/kotlin/com/maodouchat/server/plugins/signal/SignalKeyFetchRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/signal/SignalKeyUploadRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/service/MaintenanceRunner.kt",
        ).forEach { relative ->
            val source = stripComments(locate(relative).readText())
            assertEquals(
                0,
                BLOCKING_TRANSACTION.findAll(source).count(),
                "$relative must not open blocking transactions",
            )
        }
    }

    private fun stripComments(text: String): String {
        val out = StringBuilder(text.length)
        var state = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val n = if (i + 1 < text.length) text[i + 1] else ' '
            when (state) {
                0 -> when {
                    c == '/' && n == '/' -> { state = 1; i++ }
                    c == '/' && n == '*' -> { state = 2; i++ }
                    c == '"' -> { state = 3; out.append(c) }
                    c == '\'' -> { state = 4; out.append(c) }
                    else -> out.append(c)
                }
                1 -> if (c == '\n') { state = 0; out.append(c) }
                2 -> if (c == '*' && n == '/') { state = 0; i++ }
                3 -> {
                    out.append(c)
                    if (c == '\\') { out.append(n); i++ } else if (c == '"') state = 0
                }
                4 -> {
                    out.append(c)
                    if (c == '\\') { out.append(n); i++ } else if (c == '\'') state = 0
                }
            }
            i++
        }
        return out.toString()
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
