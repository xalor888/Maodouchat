package com.maodouchat.feature.matrix

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.feature.matrix.data.MatrixRustSdk
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import org.matrix.rustcomponents.sdk.AuthData
import org.matrix.rustcomponents.sdk.AuthDataPasswordDetails
import org.matrix.rustcomponents.sdk.CreateRoomParameters
import org.matrix.rustcomponents.sdk.CrossSigningResetAuthType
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
import org.matrix.rustcomponents.sdk.SessionVerificationControllerDelegate
import org.matrix.rustcomponents.sdk.SessionVerificationController
import org.matrix.rustcomponents.sdk.SessionVerificationData
import org.matrix.rustcomponents.sdk.SessionVerificationRequestDetails
import org.matrix.rustcomponents.sdk.SlidingSyncVersionBuilder
import org.matrix.rustcomponents.sdk.SqliteStoreBuilder
import org.matrix.rustcomponents.sdk.SyncService
import org.matrix.rustcomponents.sdk.TextMessageContent
import org.matrix.rustcomponents.sdk.TimelineDiff
import org.matrix.rustcomponents.sdk.TimelineItemContent
import org.matrix.rustcomponents.sdk.TimelineListener

/**
 * Cross-user proof on Synapse with sliding sync:
 * Bob verifies Alice's user/master identity through SAS, both clients exchange
 * encrypted messages, and each side decrypts the other's plaintext.
 */
@RunWith(AndroidJUnit4::class)
class MatrixCrossUserVerificationTest {

    private val homeserver = "http://127.0.0.1:18009"
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val http = OkHttpClient()
    private val workScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val roomListKeepAlive = mutableListOf<Any>()

    @Test
    @Ignore("Blocked by matrix-rust-components 0.4.59 FFI: in-room verification request is received by crypto but session_verification.rs:330 fails to retrieve it; delegate never fires. See docs/matrix-phase2/README.md.")
    fun bob_verifies_alice_then_both_directions_decrypt() = runBlocking {
        Log.i(TAG, "step: initializePlatform")
        MatrixRustSdk.initializePlatform(context)
        Log.i(TAG, "step: register")
        val alice = register("alice_${UUID.randomUUID().toString().take(8)}")
        val bob = register("bob_${UUID.randomUUID().toString().take(8)}")
        Log.i(TAG, "step: registered")
        val clients = mutableListOf<Client>()
        val syncs = mutableListOf<SyncService>()
        try {
            val clientA = buildClient(alice, "alice")
            val clientB = buildClient(bob, "bob")
            Log.i(TAG, "step: clients built")
            clients += clientA
            clients += clientB
            syncs += startSlidingSync(clientA)
            syncs += startSlidingSync(clientB)

            bootstrapRecovery(clientA, alice)
            bootstrapRecovery(clientB, bob)
            Log.i(TAG, "step: bootstrapped")

            val roomId = clientA.createRoom(
                CreateRoomParameters(
                    name = "cross-user-dm-$roomSuffix",
                    roomVersion = null,
                    federate = false,
                    topic = null,
                    isEncrypted = false,
                    isDirect = true,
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
            assertTrue("bob never joined DM", waitUntil(30_000) {
                val room = clientB.getRoom(roomId)
                if (room == null) {
                    false
                } else {
                    val joined = runCatching { room.join() }.isSuccess
                    room.close()
                    joined
                }
            })
            Log.i(TAG, "step: dm ready")

            val ctrlA = waitForController(clientA, "alice")
            val ctrlB = waitForController(clientB, "bob")
            Log.i(TAG, "step: controllers ready")
            assertTrue(
                "bob could not resolve alice's identity",
                waitForUserIdentity(clientB, alice.userId),
            )
            Log.i(TAG, "step: bob resolved alice identity")
            val dataA = ConcurrentLinkedQueue<String>()
            val dataB = ConcurrentLinkedQueue<String>()
            val doneA = AtomicBoolean(false)
            val doneB = AtomicBoolean(false)
            ctrlA.setDelegate(object : SessionVerificationControllerDelegate {
                override fun didReceiveVerificationRequest(details: SessionVerificationRequestDetails) {
                    Log.i(TAG, "alice: incoming request from ${details.senderProfile.userId}")
                    workScope.launch {
                        runCatching {
                            ctrlA.acknowledgeVerificationRequest(
                                senderId = details.senderProfile.userId,
                                flowId = details.flowId,
                            )
                            ctrlA.acceptVerificationRequest()
                            delay(300)
                            ctrlA.startSasVerification()
                        }.onFailure { Log.w(TAG, "alice verification failed", it) }
                    }
                }

                override fun didAcceptVerificationRequest() {
                    Log.i(TAG, "alice: accepted")
                }
                override fun didStartSasVerification() {
                    Log.i(TAG, "alice: sas started")
                }
                override fun didReceiveVerificationData(data: SessionVerificationData) {
                    Log.i(TAG, "alice: data=${data.values()}")
                    data.values().forEach(dataA::add)
                    workScope.launch {
                        delay(600)
                        runCatching { ctrlA.approveVerification() }
                    }
                }
                override fun didFail() {
                    Log.i(TAG, "alice: failed")
                }
                override fun didCancel() {
                    Log.i(TAG, "alice: cancelled")
                }
                override fun didFinish() {
                    doneA.set(true)
                }
            })
            ctrlB.setDelegate(object : SessionVerificationControllerDelegate {
                override fun didReceiveVerificationRequest(details: SessionVerificationRequestDetails) {
                    Log.i(TAG, "bob: incoming request")
                }
                override fun didAcceptVerificationRequest() {
                    Log.i(TAG, "bob: accepted")
                }
                override fun didStartSasVerification() {
                    Log.i(TAG, "bob: sas started")
                }
                override fun didReceiveVerificationData(data: SessionVerificationData) {
                    Log.i(TAG, "bob: data=${data.values()}")
                    data.values().forEach(dataB::add)
                    workScope.launch {
                        delay(600)
                        runCatching { ctrlB.approveVerification() }
                    }
                }
                override fun didFail() {
                    Log.i(TAG, "bob: failed")
                }
                override fun didCancel() {
                    Log.i(TAG, "bob: cancelled")
                }
                override fun didFinish() {
                    doneB.set(true)
                }
            })

            ctrlB.requestUserVerification(alice.userId)
            assertTrue(
                "SAS data missing (A=$dataA B=$dataB)",
                waitUntil(60_000) { dataA.isNotEmpty() && dataB.isNotEmpty() },
            )
            assertTrue("SAS codes differ: A=$dataA B=$dataB", dataA.toList() == dataB.toList())
            assertTrue("verification did not finish", waitUntil(60_000) {
                doneA.get() && doneB.get()
            })

            val aliceIdentity = clientB.encryption().userIdentity(alice.userId, true)
            val verified = runCatching { aliceIdentity?.isVerified() }.getOrNull() ?: false
            val masterKey = runCatching { aliceIdentity?.masterKey() }.getOrNull()
            Log.i(TAG, "bob sees alice verified=$verified masterKey=$masterKey")

            clientA.getRoom(roomId)?.use { it.enableEncryption() }
            assertTrue("room not encrypted for both", waitUntil(20_000) {
                clientA.getRoom(roomId)?.use { it.isEncrypted() } == true &&
                    clientB.getRoom(roomId)?.use { it.isEncrypted() } == true
            })
            val timelineA = clientA.getRoom(roomId)!!.timeline()
            val timelineB = clientB.getRoom(roomId)!!.timeline()
            val seenByB = CopyOnWriteArrayList<String>()
            val seenByA = CopyOnWriteArrayList<String>()
            val taskB = timelineB.addListener(textListener(seenByB))
            val taskA = timelineA.addListener(textListener(seenByA))
            Log.i(TAG, "step: room ready, timelines subscribed")

            val fromA = "from-alice-${System.currentTimeMillis()}"
            val fromB = "from-bob-${System.currentTimeMillis()}"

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
                .put("bobVerifiedAlice", verified)
                .put("aliceMasterKey", masterKey)
                .put("aliceToBobDecrypted", seenByB)
                .put("bobToAliceDecrypted", seenByA)
            Log.i(TAG, "MATRIX_CROSS_USER_EVIDENCE=$evidence")
            println("MATRIX_CROSS_USER_EVIDENCE=$evidence")
            File(context.filesDir, "matrix-cross-user-evidence.json").writeText(evidence.toString(2))

            assertTrue("Bob did not verify Alice's identity", verified)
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

    private suspend fun bootstrapRecovery(client: Client, account: Account) {
        val reset = runCatching {
            val handle = client.encryption().resetIdentity() ?: error("no reset handle")
            when (val auth = handle.authType()) {
                is CrossSigningResetAuthType.Uiaa -> {
                    handle.reset(
                        AuthData.Password(
                            AuthDataPasswordDetails(
                                identifier = account.userId,
                                password = account.password,
                                session = auth.info.session,
                            ),
                        ),
                    )
                }
                else -> error("unsupported reset auth type: $auth")
            }
        }
        Log.i(TAG, "${account.username} resetIdentity=$reset")
        if (reset.isSuccess) {
            delay(2_000)
        }
        if (reset.isFailure) {
            return enableRecoveryFallback(client, account.username)
        }
        Log.i(TAG, "${account.username} recovery after reset=${runCatching { client.encryption().recoveryState() }.getOrNull()}")
    }

    private suspend fun waitForController(client: Client, who: String): SessionVerificationController {
        client.encryption().waitForE2eeInitializationTasks()
        val deadline = System.currentTimeMillis() + 30_000
        var last: Throwable? = null
        while (System.currentTimeMillis() < deadline) {
            runCatching { client.getSessionVerificationController() }
                .onSuccess {
                    Log.i(TAG, "$who controller ready")
                    return it
                }
                .onFailure {
                    last = it
                    Log.i(TAG, "$who controller retry: ${it.message}")
                }
            delay(1_000)
        }
        throw last ?: IllegalStateException("no verification controller for $who")
    }

    private suspend fun waitForUserIdentity(client: Client, userId: String): Boolean {
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            val identity = runCatching { client.encryption().userIdentity(userId, true) }.getOrNull()
            if (identity != null) {
                runCatching { identity.close() }
                return true
            }
            delay(1_000)
        }
        return false
    }

    private suspend fun enableRecoveryFallback(client: Client, who: String) {
        val result = runCatching {
            client.encryption().enableRecovery(
                waitForBackupsToUpload = false,
                key = null,
                progressListener = object : EnableRecoveryProgressListener {
                    override fun onUpdate(progress: EnableRecoveryProgress) = Unit
                },
            )
        }
        val state = runCatching { client.encryption().recoveryState() }.getOrNull()
        Log.i(TAG, "$who enableRecovery result=$result state=$state")
        if (result.isFailure) {
            throw result.exceptionOrNull()!!
        }
        runCatching { client.encryption().recover(result.getOrThrow()) }
            .onFailure { Log.w(TAG, "$who recover failed", it) }
        Log.i(
            TAG,
            "$who recovery after recover=${runCatching { client.encryption().recoveryState() }.getOrNull()}",
        )
        waitUntil(20_000) {
            runCatching { client.encryption().recoveryState() }.getOrNull()?.name == "ENABLED"
        }
    }

    private suspend fun startSlidingSync(client: Client): SyncService {
        Log.i(TAG, "sync: finish begin")
        val sync = withTimeout(20_000) { client.syncService().finish() }
        Log.i(TAG, "sync: finish done")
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
        val stream = result.entriesStream()
        roomListKeepAlive.add(listOf(allRooms, result, controller, stream))
        Log.i(TAG, "sync: roomListService done")
        withTimeout(20_000) { sync.start() }
        Log.i(TAG, "sync: start done")
        return sync
    }

    private suspend fun buildClient(account: Account, name: String): Client {
        Log.i(TAG, "buildClient($name): begin")
        val data = File(context.cacheDir, "cross/$name/data").apply { mkdirs() }
        val cache = File(context.cacheDir, "cross/$name/cache").apply { mkdirs() }
        val client = withTimeout(20_000) {
            ClientBuilder()
            .homeserverUrl(homeserver)
            .sqliteStore(SqliteStoreBuilder(dataPath = data.absolutePath, cachePath = cache.absolutePath))
            .slidingSyncVersionBuilder(SlidingSyncVersionBuilder.DISCOVER_UNSTABLE)
            .crossProcessLockConfig(CrossProcessLockConfig.SingleProcess)
            .build()
        }
        Log.i(TAG, "buildClient($name): built")
        withTimeout(20_000) {
            client.login(
            username = account.username,
            password = account.password,
            initialDeviceName = "maodouchat-$name",
            deviceId = null,
        )
        }
        Log.i(TAG, "buildClient($name): logged in")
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

    private fun SessionVerificationData.values(): List<String> = when (this) {
        is SessionVerificationData.Emojis -> emojis.map { "${it.symbol()} ${it.description()}" }
        is SessionVerificationData.Decimals -> values.map { it.toString() }
        else -> emptyList()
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
        const val TAG = "MatrixCrossUser"
        val roomSuffix = System.currentTimeMillis()
    }
}
