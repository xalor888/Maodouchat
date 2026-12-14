package com.maodouchat.feature.matrix

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.feature.matrix.data.MatrixRustSdk
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.ClientBuilder
import org.matrix.rustcomponents.sdk.CreateRoomParameters
import org.matrix.rustcomponents.sdk.CrossProcessLockConfig
import org.matrix.rustcomponents.sdk.EnableRecoveryProgress
import org.matrix.rustcomponents.sdk.EnableRecoveryProgressListener
import org.matrix.rustcomponents.sdk.MessageType
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.RoomPreset
import org.matrix.rustcomponents.sdk.RoomListEntriesDynamicFilterKind
import org.matrix.rustcomponents.sdk.RoomListEntriesListener
import org.matrix.rustcomponents.sdk.RoomListEntriesUpdate
import org.matrix.rustcomponents.sdk.RoomVisibility
import org.matrix.rustcomponents.sdk.SlidingSyncVersionBuilder
import org.matrix.rustcomponents.sdk.SqliteStoreBuilder
import org.matrix.rustcomponents.sdk.SyncService
import org.matrix.rustcomponents.sdk.TextMessageContent
import org.matrix.rustcomponents.sdk.TimelineDiff
import org.matrix.rustcomponents.sdk.TimelineItemContent
import org.matrix.rustcomponents.sdk.TimelineListener

/**
 * Bob explicitly pins Alice's master key (manual cross-user trust), then both
 * sides exchange encrypted messages and decrypt each other's plaintext on
 * Synapse with sliding sync enabled.
 */
@RunWith(AndroidJUnit4::class)
class MatrixCrossUserMasterKeyTest {

    private val homeserver = "http://127.0.0.1:18009"
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val http = OkHttpClient()
    private val roomListKeepAlive = mutableListOf<Any>()

    @Test
    @Ignore("Blocked by matrix-rust-components 0.4.59: no bootstrapCrossSigning FFI; enableRecovery leaves fresh users INCOMPLETE on Synapse, so no user identity/master key exists to pin or verify. See docs/matrix-phase2/README.md.")
    fun bob_pins_alice_master_key_then_both_directions_decrypt() = runBlocking {
        MatrixRustSdk.initializePlatform(context)
        val alice = register("alice_pin_${UUID.randomUUID().toString().take(8)}")
        val bob = register("bob_pin_${UUID.randomUUID().toString().take(8)}")
        val clients = mutableListOf<Client>()
        val syncs = mutableListOf<SyncService>()
        try {
            val clientA = buildClient(alice, "alice")
            val clientB = buildClient(bob, "bob")
            clients += clientA
            clients += clientB
            syncs += startSync(clientA)
            syncs += startSync(clientB)
            bootstrapRecovery(clientA, "alice")
            bootstrapRecovery(clientB, "bob")

            val roomId = clientA.createRoom(
                CreateRoomParameters(
                    name = "cross-master-$roomSuffix",
                    roomVersion = null,
                    federate = false,
                    topic = null,
                    isEncrypted = false,
                    isDirect = false,
                    visibility = RoomVisibility.Custom("private"),
                    preset = RoomPreset.PRIVATE_CHAT,
                    invite = listOf(bob.userId),
                    avatar = null,
                    powerLevelContentOverride = null,
                    joinRuleOverride = null,
                    historyVisibilityOverride = null,
                    canonicalAlias = null,
                    isSpace = false,
                ),
            )
            clientA.getRoom(roomId)?.use { it.enableEncryption() }
            assertTrue("bob never joined", waitUntil(30_000) {
                val room = clientB.getRoom(roomId)
                if (room == null) {
                    false
                } else {
                    val ok = runCatching { room.join() }.isSuccess
                    room.close()
                    ok
                }
            })
            assertTrue("room not encrypted", waitUntil(20_000) {
                clientA.getRoom(roomId)?.use { it.isEncrypted() } == true &&
                    clientB.getRoom(roomId)?.use { it.isEncrypted() } == true
            })

            assertTrue("bob could not resolve alice", waitUntil(30_000) {
                runCatching { clientB.encryption().userIdentity(alice.userId, true) }
                    .getOrNull() != null
            })
            val identity = clientB.encryption().userIdentity(alice.userId, true)!!
            identity.pin()
            val verified = identity.isVerified()
            val masterKey = identity.masterKey()
            Log.i(TAG, "alice pinned by bob verified=$verified masterKey=$masterKey")
            assertTrue("pin did not mark Alice's master key verified", verified)
            assertTrue("missing Alice master key", !masterKey.isNullOrBlank())

            val fromA = "alice-master-${System.currentTimeMillis()}"
            val fromB = "bob-master-${System.currentTimeMillis()}"
            val seenByB = CopyOnWriteArrayList<String>()
            val seenByA = CopyOnWriteArrayList<String>()
            val timelineB = clientB.getRoom(roomId)!!.timeline()
            val timelineA = clientA.getRoom(roomId)!!.timeline()
            val taskB = timelineB.addListener(textListener(seenByB))
            val taskA = timelineA.addListener(textListener(seenByA))

            timelineA.send(
                timelineA.createMessageContent(
                    MessageType.Text(TextMessageContent(body = fromA, formatted = null)),
                )!!,
            ).close()
            assertTrue("bob did not decrypt alice", waitUntil(40_000) { seenByB.contains(fromA) })
            timelineB.send(
                timelineB.createMessageContent(
                    MessageType.Text(TextMessageContent(body = fromB, formatted = null)),
                )!!,
            ).close()
            assertTrue("alice did not decrypt bob", waitUntil(40_000) { seenByA.contains(fromB) })

            val evidence = JSONObject()
                .put("homeserver", homeserver)
                .put("alice", alice.userId)
                .put("bob", bob.userId)
                .put("roomId", roomId)
                .put("bobPinnedAlice", verified)
                .put("aliceMasterKey", masterKey)
                .put("aliceToBobDecrypted", seenByB)
                .put("bobToAliceDecrypted", seenByA)
            Log.i(TAG, "MATRIX_CROSS_MASTER_EVIDENCE=$evidence")
            println("MATRIX_CROSS_MASTER_EVIDENCE=$evidence")
            File(context.filesDir, "matrix-cross-master-evidence.json").writeText(evidence.toString(2))

            taskA.cancel(); taskA.close()
            taskB.cancel(); taskB.close()
            timelineA.close(); timelineB.close()
        } finally {
            syncs.forEach { runCatching { it.stop() } }
            clients.forEach { runCatching { it.close() } }
        }
    }

    private fun textListener(target: MutableList<String>) = object : TimelineListener {
        override fun onUpdate(diff: List<TimelineDiff>) {
            diff.flatMap { it.items() }.forEach { item ->
                val event = item.asEvent() ?: return@forEach
                val kind = (event.content as? TimelineItemContent.MsgLike)?.content?.kind
                if (kind is MsgLikeKind.Message) {
                    val type = kind.content.msgType
                    if (type is MessageType.Text) target += type.content.body
                }
            }
        }
    }

    private suspend fun bootstrapRecovery(client: Client, who: String) {
        client.encryption().waitForE2eeInitializationTasks()
        var last: Result<String>? = null
        repeat(3) {
            if (runCatching { client.encryption().recoveryState() }.getOrNull()?.name == "ENABLED") return
            last = runCatching {
                client.encryption().enableRecovery(
                    waitForBackupsToUpload = false,
                    key = null,
                    progressListener = object : EnableRecoveryProgressListener {
                        override fun onUpdate(status: EnableRecoveryProgress) = Unit
                    },
                )
            }
            Log.i(TAG, "$who recovery=$last state=${runCatching { client.encryption().recoveryState() }.getOrNull()}")
            if (last!!.isFailure) throw last!!.exceptionOrNull()!!
            runCatching { client.encryption().recover(last!!.getOrThrow()) }
                .onFailure { Log.w(TAG, "$who recover failed", it) }
            runCatching { client.encryption().enableBackups() }
                .onFailure { Log.w(TAG, "$who enableBackups failed", it) }
            waitUntil(20_000) {
                runCatching { client.encryption().recoveryState() }.getOrNull()?.name == "ENABLED"
            }
            if (runCatching { client.encryption().recoveryState() }.getOrNull()?.name == "ENABLED") return
            delay(1_000)
        }
        Log.w(TAG, "$who recovery stayed ${runCatching { client.encryption().recoveryState() }.getOrNull()}")
    }

    private suspend fun startSync(client: Client): SyncService {
        val sync = client.syncService().finish()
        val roomListService = sync.roomListService()
        val allRooms = roomListService.allRooms()
        val result = allRooms.entriesWithDynamicAdapters(
            pageSize = 100u,
            listener = object : RoomListEntriesListener {
                override fun onUpdate(roomEntriesUpdate: List<RoomListEntriesUpdate>) = Unit
            },
        )
        val controller = result.controller().also {
            it.setFilter(RoomListEntriesDynamicFilterKind.NonLeft)
        }
        roomListKeepAlive.add(listOf(allRooms, result, controller, result.entriesStream()))
        sync.start()
        return sync
    }

    private suspend fun buildClient(account: Account, name: String): Client {
        val data = File(context.cacheDir, "cross-master/$name/data").apply { mkdirs() }
        val cache = File(context.cacheDir, "cross-master/$name/cache").apply { mkdirs() }
        val client = ClientBuilder()
            .homeserverUrl(homeserver)
            .sqliteStore(SqliteStoreBuilder(dataPath = data.absolutePath, cachePath = cache.absolutePath))
            .slidingSyncVersionBuilder(SlidingSyncVersionBuilder.DISCOVER_UNSTABLE)
            .crossProcessLockConfig(CrossProcessLockConfig.SingleProcess)
            .build()
        client.login(
            username = account.username,
            password = account.password,
            initialDeviceName = "maodouchat-$name",
            deviceId = null,
        )
        return client
    }

    private fun register(baseUsername: String): Account {
        val password = "Passw0rd-${UUID.randomUUID()}"
        val payload = JSONObject()
            .put("username", baseUsername)
            .put("password", password)
            .put("auth", JSONObject().put("type", "m.login.dummy"))
            .toString()
        val request = Request.Builder()
            .url("$homeserver/_matrix/client/v3/register")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            check(response.isSuccessful) { "register failed: ${response.code} $body" }
            val json = JSONObject(body)
            return Account(
                username = baseUsername,
                password = password,
                userId = json.getString("user_id"),
            )
        }
    }

    private suspend fun waitUntil(timeoutMs: Long, block: suspend () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (block()) return true
            delay(500)
        }
        return false
    }

    private fun TimelineDiff.items() = when (this) {
        is TimelineDiff.Append -> values
        is TimelineDiff.PushBack -> listOf(value)
        is TimelineDiff.PushFront -> listOf(value)
        is TimelineDiff.Insert -> listOf(value)
        is TimelineDiff.Set -> listOf(value)
        is TimelineDiff.Reset -> values
        else -> emptyList()
    }

    private data class Account(
        val username: String,
        val password: String,
        val userId: String,
    )

    private companion object {
        const val TAG = "MatrixCrossMaster"
        val roomSuffix = System.currentTimeMillis()
    }
}
