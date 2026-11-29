// Fuzz / random-oracle tests for SpecialAttachmentMessagePolicy.locationMessage
// (checklist line 931, 221st block). Test-only, zero production changes.
// The oracle decodes the content with the stock kotlinx Json (never the
// production Json call) and checks the LocationPayload fields, the exact
// encoded key set (encodeDefaults=false omits every default), and the
// Message fields locationMessage fills in.
package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class SpecialAttachmentLocationMessageFuzzTest {

    private fun decodePayload221(content: String): LocationPayload =
        Json.decodeFromString(LocationPayload.serializer(), content)

    private fun keySet221(content: String): Set<String> =
        Json.parseToJsonElement(content).jsonObject.keys

    private val latPool221 = doubleArrayOf(
        0.0, -0.0, 1.0, -1.0, 90.0, -90.0, 180.0, -180.0,
        1e308, -1e308, 5e-324, 2.2250738585072014e-308,
        0.1, -0.1, 37.7749, -122.4194, 39.9042, 116.4074
    )

    private val nowPool221 = longArrayOf(
        0L, -1L, 1L, 1_700_000_000_000L, Long.MAX_VALUE, Long.MIN_VALUE,
        2_147_483_647L, -2_147_483_648L
    )

    private fun randomFiniteDouble221(r: Random): Double {
        if (r.nextInt(2) == 0) return latPool221[r.nextInt(latPool221.size)]
        // Finite only: the default Json rejects NaN/Infinity.
        val v = r.nextDouble(-180.0, 180.0)
        return if (v.isFinite()) v else 0.0
    }

    private fun randomNow221(r: Random): Long {
        if (r.nextInt(2) == 0) return nowPool221[r.nextInt(nowPool221.size)]
        return r.nextLong()
    }

    private fun checkLocation221(
        messageId: String,
        conversationId: String,
        ownerUserId: String,
        location: GeoLocation,
        nowMs: Long
    ) {
        val msg = SpecialAttachmentMessagePolicy.locationMessage(
            messageId, conversationId, ownerUserId, location, nowMs
        )
        assertEquals(messageId, msg.id)
        assertEquals(conversationId, msg.chatId)
        assertEquals(ownerUserId, msg.senderId)
        assertEquals(MessageType.LOCATION, msg.type)
        assertEquals(nowMs, msg.timestamp)
        assertEquals(MessageStatus.SENDING, msg.status)
        assertNull(msg.editedAt)
        assertFalse(msg.starred)
        assertEquals(MessageMeta(), msg.meta)
        assertTrue(msg.reactions.isEmpty())
        assertNull(msg.expiresAt)
        assertFalse(msg.sealedSender)

        val payload = decodePayload221(msg.content)
        assertEquals(location.latitude, payload.latitude)
        assertEquals(location.longitude, payload.longitude)
        assertEquals(nowMs, payload.capturedAt)
        assertNull(payload.accuracyMeters)
        assertEquals("", payload.label)
        assertFalse(payload.live)
        assertNull(payload.liveUntil)
        assertNull(payload.sessionId)
        // Only the three non-default fields are encoded.
        assertEquals(
            setOf("latitude", "longitude", "capturedAt"),
            keySet221(msg.content)
        )
    }

    @Test
    fun locationRandom() {
        val r = Random(221)
        repeat(300) {
            checkLocation221(
                messageId = "m$it",
                conversationId = "c${r.nextInt(5)}",
                ownerUserId = "u${r.nextInt(5)}",
                location = GeoLocation(randomFiniteDouble221(r), randomFiniteDouble221(r)),
                nowMs = randomNow221(r)
            )
        }
    }

    @Test
    fun locationEdgeRandom() {
        val r = Random(7)
        repeat(300) {
            checkLocation221(
                messageId = "m$it",
                conversationId = "c",
                ownerUserId = "u",
                location = GeoLocation(
                    latPool221[r.nextInt(latPool221.size)],
                    latPool221[r.nextInt(latPool221.size)]
                ),
                nowMs = nowPool221[r.nextInt(nowPool221.size)]
            )
        }
    }

    @Test
    fun locationPinned() {
        // Exact wire text for one fixed case.
        val msg = SpecialAttachmentMessagePolicy.locationMessage(
            "m1", "c1", "u1", GeoLocation(37.7749, -122.4194), 1_700_000_000_000L
        )
        assertEquals(
            """{"latitude":37.7749,"longitude":-122.4194,"capturedAt":1700000000000}""",
            msg.content
        )
        // -0.0 round-trips as -0.0 and still equals 0.0 numerically.
        val negZero = SpecialAttachmentMessagePolicy.locationMessage(
            "m2", "c1", "u1", GeoLocation(-0.0, 0.0), 0L
        )
        val payload = decodePayload221(negZero.content)
        assertEquals(-0.0, payload.latitude)
        // assertEquals(Double, Double) compares bits, so -0.0 != 0.0 there;
        // numerical equality is what this line pins.
        assertTrue(payload.latitude == 0.0)
        assertEquals(0.0, payload.longitude)
        assertTrue(payload.latitude.toString() == "-0.0")
        // Extreme finite doubles survive the JSON round-trip exactly.
        for ((lat, lng) in listOf(1e308 to -1e308, 5e-324 to 2.2250738585072014e-308)) {
            val m = SpecialAttachmentMessagePolicy.locationMessage(
                "m3", "c1", "u1", GeoLocation(lat, lng), Long.MAX_VALUE
            )
            val p = decodePayload221(m.content)
            assertEquals(lat, p.latitude)
            assertEquals(lng, p.longitude)
            assertEquals(Long.MAX_VALUE, p.capturedAt)
            assertEquals(Long.MAX_VALUE, m.timestamp)
        }
    }

    @Test
    fun locationInvariants() {
        // capturedAt and the message timestamp are the same nowMs, and the
        // builder is deterministic: same args, same content.
        val r = Random(42)
        repeat(200) {
            val lat = randomFiniteDouble221(r)
            val lng = randomFiniteDouble221(r)
            val now = randomNow221(r)
            val a = SpecialAttachmentMessagePolicy.locationMessage(
                "m", "c", "u", GeoLocation(lat, lng), now
            )
            val b = SpecialAttachmentMessagePolicy.locationMessage(
                "m", "c", "u", GeoLocation(lat, lng), now
            )
            assertEquals(a.content, b.content)
            assertEquals(a, b)
            assertEquals(now, decodePayload221(a.content).capturedAt)
            assertEquals(now, a.timestamp)
            // |lat|/|lng| are preserved exactly, including subnormals.
            assertTrue(abs(decodePayload221(a.content).latitude) == abs(lat))
        }
    }
}
