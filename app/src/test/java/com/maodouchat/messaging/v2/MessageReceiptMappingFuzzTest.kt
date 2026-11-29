// Fuzz / random-oracle tests for MessageReceiptMapping (checklist line 931,
// 232nd block). Test-only, zero production changes. Oracle is hand-written:
// the same 8 fields copied by name, in the same order as the production file,
// so a dropped or swapped field shows up as a mismatch.
package com.maodouchat.messaging.v2

import com.maodouchat.core.model.MessageReceipt
import com.maodouchat.data.local.entity.MessagingV2ReceiptEntity
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

private val STR_POOL_232A = arrayOf(
    "", "u1", "u-2", "chat-1", "msg_42", "a b", "a.b", "x".repeat(100),
    "消息", "😀", "user@example", "id/with/slash", "UPPER", "0", "-"
)

private val EDGE_LONGS_232A = longArrayOf(
    0L, 1L, -1L, 2_147_483_647L, -2_147_483_648L,
    1L shl 62, -(1L shl 62), Long.MIN_VALUE, Long.MAX_VALUE,
    1_234_567_890_123_456_789L
)

private fun randomString232a(r: Random): String {
    if (r.nextInt(10) < 3) return STR_POOL_232A[r.nextInt(STR_POOL_232A.size)]
    val alphabet = "abcXYZ019-_ .@"
    return buildString {
        repeat(r.nextInt(0, 25)) { append(alphabet[r.nextInt(alphabet.length)]) }
    }
}

private fun randomLong232a(r: Random): Long =
    if (r.nextInt(10) < 3) EDGE_LONGS_232A[r.nextInt(EDGE_LONGS_232A.size)]
    else r.nextLong(-1_000_000L, 1_000_001L)

private fun randomNullableLong232a(r: Random): Long? =
    if (r.nextInt(3) == 0) null else randomLong232a(r)

private fun randomEntity232a(r: Random) = MessagingV2ReceiptEntity(
    ownerUserId = randomString232a(r),
    messageId = randomString232a(r),
    conversationId = randomString232a(r),
    recipientUserId = randomString232a(r),
    deliveredAt = randomNullableLong232a(r),
    readAt = randomNullableLong232a(r),
    playedAt = randomNullableLong232a(r),
    updatedAt = randomLong232a(r)
)

private fun randomReceipt232a(r: Random) = MessageReceipt(
    ownerUserId = randomString232a(r),
    messageId = randomString232a(r),
    conversationId = randomString232a(r),
    recipientUserId = randomString232a(r),
    deliveredAt = randomNullableLong232a(r),
    readAt = randomNullableLong232a(r),
    playedAt = randomNullableLong232a(r),
    updatedAt = randomLong232a(r)
)

private fun entityToReceiptOracle232a(e: MessagingV2ReceiptEntity) = MessageReceipt(
    ownerUserId = e.ownerUserId,
    messageId = e.messageId,
    conversationId = e.conversationId,
    recipientUserId = e.recipientUserId,
    deliveredAt = e.deliveredAt,
    readAt = e.readAt,
    playedAt = e.playedAt,
    updatedAt = e.updatedAt
)

private fun receiptToEntityOracle232a(m: MessageReceipt) = MessagingV2ReceiptEntity(
    ownerUserId = m.ownerUserId,
    messageId = m.messageId,
    conversationId = m.conversationId,
    recipientUserId = m.recipientUserId,
    deliveredAt = m.deliveredAt,
    readAt = m.readAt,
    playedAt = m.playedAt,
    updatedAt = m.updatedAt
)

class MessageReceiptMappingFuzzTest {

    @Test
    fun randomEntityToReceiptMatchesOracle() {
        val r = Random(232101)
        repeat(300) {
            val entity = randomEntity232a(r)
            assertEquals(entityToReceiptOracle232a(entity), entity.toMessageReceipt())
        }
    }

    @Test
    fun randomReceiptToEntityMatchesOracle() {
        val r = Random(232102)
        repeat(300) {
            val receipt = randomReceipt232a(r)
            assertEquals(receiptToEntityOracle232a(receipt), receipt.toReceiptEntity())
        }
    }

    @Test
    fun roundTripsAreIdentity() {
        val r = Random(232103)
        repeat(300) {
            val entity = randomEntity232a(r)
            assertEquals(entity, entity.toMessageReceipt().toReceiptEntity())
            val receipt = randomReceipt232a(r)
            assertEquals(receipt, receipt.toReceiptEntity().toMessageReceipt())
        }
    }

    @Test
    fun boundaryReceipts() {
        val allNull = MessagingV2ReceiptEntity(
            ownerUserId = "", messageId = "", conversationId = "",
            recipientUserId = "", deliveredAt = null, readAt = null,
            playedAt = null, updatedAt = 0L
        )
        assertEquals(
            MessageReceipt("", "", "", "", null, null, null, 0L),
            allNull.toMessageReceipt()
        )
        assertEquals(allNull, allNull.toMessageReceipt().toReceiptEntity())
        val extremes = MessagingV2ReceiptEntity(
            ownerUserId = "😀消息", messageId = "x".repeat(200),
            conversationId = "id/with/slash", recipientUserId = "UPPER",
            deliveredAt = Long.MAX_VALUE, readAt = Long.MIN_VALUE,
            playedAt = 0L, updatedAt = Long.MAX_VALUE
        )
        assertEquals(extremes, extremes.toMessageReceipt().toReceiptEntity())
        // updatedAt has no default on the model side: the exact value survives.
        val receipt = MessageReceipt(
            "u1", "m1", "c1", "u2", null, null, null, Long.MIN_VALUE
        )
        assertEquals(Long.MIN_VALUE, receipt.toReceiptEntity().updatedAt)
        assertEquals(receipt, receipt.toReceiptEntity().toMessageReceipt())
    }
}
