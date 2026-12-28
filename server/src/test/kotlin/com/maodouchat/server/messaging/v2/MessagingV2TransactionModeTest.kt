package com.maodouchat.server.messaging.v2

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class MessagingV2TransactionModeTest {

    @Test
    fun `messaging v2 cluster uses suspend serverTransaction without blocking transactions`() {
        val targets = listOf(
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/messaging/retention/MailboxRetentionService.kt",
                entries = listOf(
                    """suspend\s+fun\s+purgeBatch\(""",
                    """suspend\s+fun\s+purgeRetiredDevice\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/messaging/v2/EnvelopeMailboxStore.kt",
                entries = listOf(
                    """suspend\s+fun\s+pending\(""",
                    """suspend\s+fun\s+acknowledge\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/messaging/v2/MessageMetadataStore.kt",
                entries = listOf(
                    """suspend\s+fun\s+messageMetadata\(""",
                    """suspend\s+fun\s+deleteMessageForModeration\(""",
                ),
                expectedServerTransactions = 2,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/messaging/v2/MessageAdmissionPolicy.kt",
                entries = listOf(
                    """suspend\s+fun\s+send\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/messaging/v2/ServiceMessagePublish.kt",
                entries = listOf(
                    """suspend\s+fun\s+ServiceMessagePublisher\.enqueueServiceMessage\(""",
                ),
                expectedServerTransactions = 1,
            ),
            TargetSpec(
                relative = "src/main/kotlin/com/maodouchat/server/messaging/v2/ServiceMessageEventPublish.kt",
                entries = listOf(
                    """suspend\s+fun\s+ServiceMessagePublisher\.enqueueServiceEvent\(""",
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
        assertEquals(9, totalSuspended, "messaging v2 cluster must contain 9 serverTransaction blocks")
    }

    @Test
    fun `in-tx helpers, facade, and shared service publish avoid nesting and duplication`() {
        val retention = stripComments(
            locate("src/main/kotlin/com/maodouchat/server/messaging/retention/MailboxRetentionService.kt").readText(),
        )
        assertTrue(retention.contains("internal fun purgeRetiredDeviceInTx("))
        assertFalse(retention.contains("suspend fun purgeRetiredDeviceInTx("))
        assertTrue(retention.contains("SignalDevices.userId inList retiredCheckUserIds"))
        val reasonForBody = retention.substringAfter("private fun reasonFor(")
        assertFalse(reasonForBody.contains("SignalDevices."), "reasonFor must use batched activeDevices set")

        val metadata = stripComments(
            locate("src/main/kotlin/com/maodouchat/server/messaging/v2/MessageMetadataStore.kt").readText(),
        )
        assertTrue(metadata.contains("internal fun messageMetadataInTx("))
        assertTrue(metadata.contains("internal fun deleteMessageForModerationInTx("))
        assertFalse(metadata.contains("suspend fun messageMetadataInTx("))
        assertFalse(metadata.contains("suspend fun deleteMessageForModerationInTx("))

        val admission = stripComments(
            locate("src/main/kotlin/com/maodouchat/server/messaging/v2/MessageAdmissionPolicy.kt").readText(),
        )
        assertTrue(admission.contains("withSerializationRetrySuspend {"))
        assertTrue(admission.contains("digestLengthPrefixed {"))
        assertFalse(admission.contains("sha256ThreadLocal"))
        assertTrue(admission.contains("val attachmentScope ="))
        assertTrue(admission.contains("COMMITTABLE_ATTACHMENT_STATUSES"))
        assertTrue(admission.contains("snapshotStore.blockedPeerIds("))
        assertTrue(admission.contains("snapshotStore.confirmedEncryptableDeviceTargets("))
        assertTrue(admission.contains("recordMessageSyncEventsInTx("))
        val digestCallIndex = admission.indexOf("val requestDigest = digest(command)")
        val txOpenIndex = admission.indexOf("withSerializationRetrySuspend {")
        assertTrue(digestCallIndex in 0 until txOpenIndex, "requestDigest must be computed outside retry/transaction")
        val usersLock = admission.indexOf("Users.selectAll()")
        val chatsLock = admission.indexOf("Chats.selectAll()")
        val messagesLock = admission.indexOf("MessagingV2Messages.selectAll()")
        val attachmentsLock = admission.indexOf("EncryptedAttachments.selectAll()")
        assertTrue(usersLock in 0 until chatsLock)
        assertTrue(chatsLock < messagesLock)
        assertTrue(messagesLock < attachmentsLock)

        val servicePublish = stripComments(
            locate("src/main/kotlin/com/maodouchat/server/messaging/v2/ServiceMessagePublish.kt").readText(),
        )
        assertTrue(servicePublish.contains("internal fun ServiceMessagePublisher.enqueueServiceMessageInTransaction("))
        assertTrue(servicePublish.contains("internal fun ServiceMessagePublisher.enqueueServiceRecordInTx("))
        assertFalse(servicePublish.contains("suspend fun ServiceMessagePublisher.enqueueServiceMessageInTransaction("))
        assertFalse(servicePublish.contains("suspend fun ServiceMessagePublisher.enqueueServiceRecordInTx("))
        assertTrue(servicePublish.contains("enqueueServiceRecordInTx("))

        val serviceEventPublish = stripComments(
            locate("src/main/kotlin/com/maodouchat/server/messaging/v2/ServiceMessageEventPublish.kt").readText(),
        )
        assertTrue(serviceEventPublish.contains("enqueueServiceRecordInTx("))
        assertFalse(serviceEventPublish.contains("import org.jetbrains.exposed"))
        listOf("Chats.", "ChatParticipants.", "MessagingV2Messages.", "MessagingV2Envelopes.", "SignalDevices.")
            .forEach { table ->
                assertFalse(
                    serviceEventPublish.contains(table),
                    "ServiceMessageEventPublish.kt must delegate table access ($table) to enqueueServiceRecordInTx",
                )
            }

        val digest = stripComments(
            locate("src/main/kotlin/com/maodouchat/server/messaging/v2/ServiceMessageDigest.kt").readText(),
        )
        assertTrue(digest.contains("internal fun digestLengthPrefixed("))
        assertEquals(0, BLOCKING_TRANSACTION.findAll(digest).count())
        assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(digest).count())

        val facade = stripComments(
            locate("src/main/kotlin/com/maodouchat/server/messaging/v2/MessagingV2Repository.kt").readText(),
        )
        listOf(
            "send",
            "enqueueServiceMessage",
            "enqueueServiceEvent",
            "pending",
            "acknowledge",
            "messageMetadata",
            "deleteMessageForModeration",
        ).forEach { method ->
            assertTrue(
                Regex("""suspend\s+fun\s+$method\(""").containsMatchIn(facade),
                "MessagingV2Repository.kt missing suspend facade method: $method",
            )
        }
        listOf(
            "internal fun enqueueServiceMessageInTransaction(",
            "internal fun messageMetadataInTx(",
            "internal fun deleteMessageForModerationInTx(",
        ).forEach { helper ->
            assertTrue(facade.contains(helper), "MessagingV2Repository.kt missing in-tx delegate: $helper")
        }
        assertEquals(0, BLOCKING_TRANSACTION.findAll(facade).count())
        assertEquals(0, SUSPENDED_IO_TRANSACTION.findAll(facade).count())
    }

    @Test
    fun `route callers remove redundant IO wrappers and avoid nested moderation transactions`() {
        val noIoWrapperRoutes = listOf(
            "src/main/kotlin/com/maodouchat/server/plugins/MessagingV2InboxRoutes.kt",
            "src/main/kotlin/com/maodouchat/server/plugins/MessagingV2SendRoutes.kt",
        )
        noIoWrapperRoutes.forEach { relative ->
            val source = stripComments(locate(relative).readText())
            assertEquals(0, BLOCKING_TRANSACTION.findAll(source).count(), "$relative must not open blocking transactions")
            assertFalse(source.contains("withContext(Dispatchers.IO)"), "$relative must not redundantly wrap suspend calls in Dispatchers.IO")
            assertFalse(source.contains("import kotlinx.coroutines.Dispatchers"), "$relative must not keep unused Dispatchers import")
        }

        val moderationRoute = stripComments(
            locate("src/main/kotlin/com/maodouchat/server/plugins/ModeratorReviewActionRoutes.kt").readText(),
        )
        assertEquals(0, BLOCKING_TRANSACTION.findAll(moderationRoute).count())
        val businessAction = moderationRoute.substringAfter("businessAction = {")
            .substringBefore("is ExecuteActionResult.Failure")
        assertTrue(businessAction.contains("repository.deleteMessageForModerationInTx(messageId)"))
        assertTrue(businessAction.contains("repository.messageMetadataInTx(messageId)"))
        assertFalse(businessAction.contains("repository.deleteMessageForModeration("))
        assertFalse(businessAction.contains("repository.messageMetadata("))

        val attachmentRoute = stripComments(
            locate("src/main/kotlin/com/maodouchat/server/plugins/attachment/AttachmentDirectDownloadRoutes.kt").readText(),
        )
        assertEquals(0, BLOCKING_TRANSACTION.findAll(attachmentRoute).count())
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
