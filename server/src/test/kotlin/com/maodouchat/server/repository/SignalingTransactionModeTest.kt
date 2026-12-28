package com.maodouchat.server.repository

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class SignalingTransactionModeTest {

    @Test
    fun `signaling repository cluster uses suspend serverTransaction without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/SignalingStore.kt",
                entries = listOf(
                    """suspend\s+fun\s+SignalingRepository\.storeMonotonic\(""",
                    """private\s+suspend\s+fun\s+SignalingRepository\.storeMonotonicOnce\(""",
                    """suspend\s+fun\s+SignalingRepository\.latestCursor\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/repository/SignalingConsume.kt",
                entries = listOf(
                    """suspend\s+fun\s+SignalingRepository\.consumeForUser\(""",
                ),
                expectedServerTransactions = 1,
            ),
        )

        var totalSuspended = 0
        targets.forEach { target ->
            val source = stripComments(locate(target.relative).readText())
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
        assertEquals(3, totalSuspended, "Signaling cluster must contain 3 serverTransaction blocks")
    }

    @Test
    fun `signaling helpers eliminate duplication and keep in-tx functions non-suspend`() {
        val store = stripComments(locate("src/main/kotlin/com/maodouchat/server/repository/SignalingStore.kt").readText())
        assertTrue(store.contains("private fun watermarkKeyFilter("))
        assertEquals(2, Regex("""watermarkKeyFilter\(fromUserId, callId, toUserId\)""").findAll(store).count())
        assertTrue(store.contains("private fun SignalingRepository.admitInTx("))
        assertFalse(store.contains("suspend fun SignalingRepository.admitInTx("))
        assertTrue(store.contains("internal fun SignalingRepository.storeInTx("))
        assertFalse(store.contains("suspend fun SignalingRepository.storeInTx("))
        assertTrue(store.contains("isUniqueViolation(error)"))
        assertTrue(store.contains("suspend fun attempt()"))

        val consume = stripComments(locate("src/main/kotlin/com/maodouchat/server/repository/SignalingConsume.kt").readText())
        assertTrue(consume.contains("private fun consumeFilter("))
        assertTrue(consume.contains(".where { consumeFilter(userId, offersOnly) }"))
        assertEquals(1, Regex("""\.forUpdate\(\)""").findAll(consume).count())
        assertEquals(1, Regex("""\.orderBy\(""").findAll(consume).count())

        listOf(
            "src/main/kotlin/com/maodouchat/server/repository/SignalingRetention.kt",
            "src/main/kotlin/com/maodouchat/server/repository/SignalingShared.kt",
        ).forEach { relative ->
            val source = stripComments(locate(relative).readText())
            assertEquals(0, BLOCKING_TRANSACTION.findAll(source).count(), "$relative must not open blocking transactions")
            assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(source).count(), "$relative must not nest serverTransaction")
        }
        val retention = stripComments(locate("src/main/kotlin/com/maodouchat/server/repository/SignalingRetention.kt").readText())
        assertTrue(retention.contains("internal fun SignalingRepository.purgeStaleInTx()"))
        assertTrue(retention.contains("internal fun SignalingRepository.clearForCallExcludingInTx("))
        assertFalse(retention.contains("suspend fun"))
    }

    @Test
    fun `call signaling service and routes use suspend APIs without blocking transactions or IO wrappers`() {
        val validation = stripComments(locate("src/main/kotlin/com/maodouchat/server/service/CallSignalValidation.kt").readText())
        assertTrue(Regex("""internal\s+suspend\s+fun\s+CallSignalingService\.rejectIfStale\(""").containsMatchIn(validation))
        assertTrue(validation.contains("internal fun staleSignalRejected()"))
        assertTrue(validation.contains("RejectStale -> staleSignalRejected()"))

        val send = stripComments(locate("src/main/kotlin/com/maodouchat/server/service/CallSignalSend.kt").readText())
        assertTrue(Regex("""suspend\s+fun\s+CallSignalingService\.pending\(""").containsMatchIn(send))
        assertTrue(Regex("""private\s+suspend\s+fun\s+CallSignalingService\.persistSignal\(""").containsMatchIn(send))
        assertEquals(2, Regex("""persistSignal\(""").findAll(send).count() - 1)
        assertEquals(1, Regex("""storeMonotonic\(""").findAll(send).count())
        assertTrue(send.contains("return staleSignalRejected()"))

        listOf(
            "src/main/kotlin/com/maodouchat/server/service/CallSignalValidation.kt",
            "src/main/kotlin/com/maodouchat/server/service/CallSignalSend.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/call/CallSignalingPendingRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/call/CallSignalingMessageRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/call/CallSignalingIceRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/SocketInbound.kt",
        ).forEach { relative ->
            val source = stripComments(locate(relative).readText())
            assertEquals(0, BLOCKING_TRANSACTION.findAll(source).count(), "$relative must not open blocking transactions")
            assertFalse(source.contains("withContext(Dispatchers.IO)"), "$relative must not wrap suspend calls in Dispatchers.IO")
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
