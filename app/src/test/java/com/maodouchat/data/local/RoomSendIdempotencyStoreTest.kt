package com.maodouchat.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.SendIdempotencyClaim
import com.maodouchat.domain.messaging.SendIdempotencyRecord
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomSendIdempotencyStoreTest {

    private lateinit var database: AppDatabase
    private lateinit var store: RoomSendIdempotencyStore

    @BeforeTest
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
        ).build()
        store = RoomSendIdempotencyStore(database.sendIdempotencyDao())
    }

    @AfterTest
    fun tearDown() {
        database.close()
    }

    @Test
    fun `concurrent same-key claims have exactly one owner`() = runTest {
        val claims = coroutineScope {
            (1..20).map { index ->
                async { store.claim(record("same-key", "m-$index")) }
            }.awaitAll()
        }

        assertEquals(1, claims.count { it is SendIdempotencyClaim.Owned })
        assertEquals(19, claims.count { it is SendIdempotencyClaim.Existing })
        assertEquals(
            1,
            claims.map {
                when (it) {
                    is SendIdempotencyClaim.Owned -> it.record.localMessageId
                    is SendIdempotencyClaim.Existing -> it.record.localMessageId
                }
            }.toSet().size,
        )
    }

    @Test
    fun `claim is isolated by owner and release allows retry`() = runTest {
        val first = store.claim(record("key-1", "m-1", owner = "owner-1"))
        val otherOwner = store.claim(record("key-1", "m-2", owner = "owner-2"))

        assertTrue(first is SendIdempotencyClaim.Owned)
        assertTrue(otherOwner is SendIdempotencyClaim.Owned)
        assertNotNull(database.sendIdempotencyDao().get("owner-1", "key-1"))

        store.release("owner-1", "key-1")
        assertNull(database.sendIdempotencyDao().get("owner-1", "key-1"))
        assertTrue(store.claim(record("key-1", "m-3", owner = "owner-1")) is SendIdempotencyClaim.Owned)
    }

    @Test
    fun `prune keeps only newest rows per owner`() = runTest {
        store.claim(record("old", "m-old", createdAt = 1L))
        store.claim(record("mid", "m-mid", createdAt = 2L))
        store.claim(record("new", "m-new", createdAt = 3L))

        store.prune("owner-1", keep = 2)

        assertNull(database.sendIdempotencyDao().get("owner-1", "old"))
        assertNotNull(database.sendIdempotencyDao().get("owner-1", "mid"))
        assertNotNull(database.sendIdempotencyDao().get("owner-1", "new"))
    }

    private fun record(
        key: String,
        messageId: String,
        owner: String = "owner-1",
        createdAt: Long = 1L,
    ) = SendIdempotencyRecord(
        ownerUserId = owner,
        idempotencyKey = key,
        localMessageId = messageId,
        conversationId = "c1",
        body = "hello",
        type = MessageType.TEXT,
        createdAt = createdAt,
    )
}
