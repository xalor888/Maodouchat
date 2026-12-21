package com.maodouchat.feature.matrix

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.feature.matrix.data.MatrixRustSdk
import java.io.File
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.matrix.rustcomponents.sdk.AttachmentKind
import org.matrix.rustcomponents.sdk.Client
import org.matrix.rustcomponents.sdk.ClientBuilder
import org.matrix.rustcomponents.sdk.CreateRoomParameters
import org.matrix.rustcomponents.sdk.CrossProcessLockConfig
import org.matrix.rustcomponents.sdk.EventTimelineItem
import org.matrix.rustcomponents.sdk.ImageInfo
import org.matrix.rustcomponents.sdk.MediaSource
import org.matrix.rustcomponents.sdk.Membership
import org.matrix.rustcomponents.sdk.MessageType
import org.matrix.rustcomponents.sdk.MsgLikeKind
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.RoomPreset
import org.matrix.rustcomponents.sdk.RoomVisibility
import org.matrix.rustcomponents.sdk.SlidingSyncVersionBuilder
import org.matrix.rustcomponents.sdk.SqliteStoreBuilder
import org.matrix.rustcomponents.sdk.SyncListenerV2
import org.matrix.rustcomponents.sdk.SyncResponseV2
import org.matrix.rustcomponents.sdk.SyncSettingsV2
import org.matrix.rustcomponents.sdk.TaskHandle
import org.matrix.rustcomponents.sdk.TextMessageContent
import org.matrix.rustcomponents.sdk.TimelineDiff
import org.matrix.rustcomponents.sdk.TimelineItem
import org.matrix.rustcomponents.sdk.TimelineItemContent
import org.matrix.rustcomponents.sdk.TimelineListener
import org.matrix.rustcomponents.sdk.UploadParameters
import org.matrix.rustcomponents.sdk.UploadSource

/**
 * Real homeserver proof for phase 2.
 *
 * Requires Dendrite at http://127.0.0.1:18008 with open registration and
 * `adb reverse tcp:18008 tcp:18008` (emulator or USB device). Registers two
 * throw-away accounts, creates an encrypted room, sends a text, asserts the
 * receiver's SDK timeline decrypted it, and reads the *raw* server event back
 * through the Client-Server API to prove it is `m.room.encrypted`. Then sends a
 * PNG attachment and downloads it through the receiver's SDK.
 */
@RunWith(AndroidJUnit4::class)
class MatrixE2eeLiveTest {

    private val homeserver = "http://127.0.0.1:18008"
    private val http = OkHttpClient()
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun two_accounts_text_and_image_are_encrypted_and_decryptable() = runBlocking {
        MatrixRustSdk.initializePlatform(context)
        val tag = "e2e-${System.currentTimeMillis()}"
        val alice = register("alice_${UUID.randomUUID().toString().take(8)}")
        val bob = register("bob_${UUID.randomUUID().toString().take(8)}")
        val clients = mutableListOf<Client>()
        try {
            val clientA = buildClient(alice, "$tag-a")
            val clientB = buildClient(bob, "$tag-b")
            clients += clientA
            clients += clientB
            val syncA = startClassicSync(clientA)
            val syncB = startClassicSync(clientB)

            val roomId = clientA.createRoom(
                CreateRoomParameters(
                    name = "phase2-e2e-$tag",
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
            val roomA = clientA.getRoom(roomId) ?: error("alice cannot open $roomId")
            roomA.enableEncryption()
            assertTrue("encryption state not visible", waitUntil(20_000) {
                clientA.getRoom(roomId)?.use { it.isEncrypted() } == true
            })

            assertTrue("bob never joined the encrypted room", waitUntil(30_000) {
                val roomB = clientB.getRoom(roomId)
                if (roomB == null) {
                    false
                } else {
                    val joined = runCatching { roomB.join() }.isSuccess &&
                        roomB.membership() == Membership.JOINED
                    roomB.close()
                    joined
                }
            })
            assertTrue("room did not become encrypted for bob", waitUntil(20_000) {
                clientB.getRoom(roomId)?.use { it.isEncrypted() } == true
            })

            val bobMessages = CopyOnWriteArrayList<String>()
            val aliceMessages = CopyOnWriteArrayList<String>()
            val bobUndecryptable = CopyOnWriteArrayList<String>()
            val bobImageSources = CopyOnWriteArrayList<MediaSource>()
            val timelineB = clientB.getRoom(roomId)!!.timeline()
            val listenerB = object : TimelineListener {
                override fun onUpdate(diff: List<TimelineDiff>) {
                    diff.flatMap { it.eventItems() }.forEach { item ->
                        val event = item.asEvent() ?: return@forEach
                        when (val kind = (event.content as? TimelineItemContent.MsgLike)?.content?.kind) {
                            is MsgLikeKind.Message -> {
                                when (val type = kind.content.msgType) {
                                    is MessageType.Text -> if (!event.isOwn) bobMessages += type.content.body
                                    is MessageType.Image -> bobImageSources += type.content.source
                                    else -> Unit
                                }
                            }
                            is MsgLikeKind.UnableToDecrypt -> bobUndecryptable += event.sender
                            else -> Unit
                        }
                    }
                }
            }
            val timelineListener = timelineB.addListener(listenerB)

            val roomATimeline = roomA.timeline()
            val listenerA = object : TimelineListener {
                override fun onUpdate(diff: List<TimelineDiff>) {
                    diff.flatMap { it.eventItems() }.forEach { item ->
                        val event = item.asEvent() ?: return@forEach
                        if (event.isOwn) return@forEach
                        val kind = (event.content as? TimelineItemContent.MsgLike)?.content?.kind
                        if (kind is MsgLikeKind.Message) {
                            val type = kind.content.msgType
                            if (type is MessageType.Text) aliceMessages += type.content.body
                        }
                    }
                }
            }
            val timelineAListener = roomATimeline.addListener(listenerA)
            val hello = "hello"
            val textContent = roomATimeline.createMessageContent(
                MessageType.Text(TextMessageContent(body = hello, formatted = null)),
            ) ?: error("no message content")
            roomATimeline.send(textContent).close()

            assertTrue(
                "bob did not decrypt the text (seen=$bobMessages, undecryptable=$bobUndecryptable)",
                waitUntil(40_000) { bobMessages.contains(hello) },
            )
            assertEquals(listOf(hello), bobMessages)
            assertTrue("bob saw an undecryptable event", bobUndecryptable.isEmpty())

            val reply = "reply-from-bob"
            timelineB.send(
                timelineB.createMessageContent(
                    MessageType.Text(TextMessageContent(body = reply, formatted = null)),
                )!!,
            ).close()
            assertTrue(
                "alice did not decrypt bob's reply (seen=$aliceMessages)",
                waitUntil(40_000) { aliceMessages.contains(reply) },
            )

            val rawText = waitForRawEvent(alice.accessToken, roomId) { event ->
                val content = event.optJSONObject("content")
                event.optString("type") == "m.room.encrypted" &&
                    content?.optString("algorithm")?.startsWith("m.megolm") == true &&
                    content.optString("ciphertext").isNotBlank()
            }
            assertNotNull("no m.room.encrypted event on the server", rawText)
            assertTrue(
                "raw server event leaked plaintext: $rawText",
                !rawText.toString().contains("\"body\":\"$hello\""),
            )

            val png = File(context.cacheDir, "phase2-e2e.png")
            Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.rgb(220, 60, 90))
                png.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
                recycle()
            }
            val uploadParams = UploadParameters(
                source = UploadSource.File(png.absolutePath),
                caption = null,
                formattedCaption = null,
                skipCaptionAutoformat = false,
                mentions = null,
                inReplyTo = null,
                extraContentJson = null,
            )
            val imageKind = AttachmentKind.Image(
                imageInfo = ImageInfo(
                    width = 64u,
                    height = 48u,
                    mimetype = "image/png",
                    size = png.length().toULong(),
                    thumbnailInfo = null,
                    thumbnailSource = null,
                    blurhash = null,
                    isAnimated = false,
                ),
                thumbnailSource = null,
            )
            roomATimeline.sendAttachment(uploadParams, imageKind).join()

            assertTrue("bob did not receive the encrypted image", waitUntil(40_000) {
                bobImageSources.isNotEmpty()
            })
            val imageSource = bobImageSources.first()
            val downloaded = clientB.getMediaContent(imageSource)
            assertTrue("downloaded image is empty", downloaded.isNotEmpty())
            assertEquals(0x89.toByte(), downloaded[0])
            assertEquals('P'.code.toByte(), downloaded[1])

            val encryptedEvents = fetchRawEvents(alice.accessToken, roomId)
                .filter { it.optString("type") == "m.room.encrypted" }
            assertTrue(
                "expected at least the text and image as encrypted events, got ${encryptedEvents.size}",
                encryptedEvents.size >= 2,
            )
            val rawImage = encryptedEvents.first()

            val evidence = JSONObject()
                .put("homeserver", homeserver)
                .put("roomId", roomId)
                .put("alice", alice.userId)
                .put("bob", bob.userId)
                .put("plaintext", hello)
                .put("bobDecryptedText", bobMessages)
                .put("aliceDecryptedText", aliceMessages)
                .put("bobUndecryptableCount", bobUndecryptable.size)
                .put("downloadedImageBytes", downloaded.size)
                .put("rawTextEvent", rawText)
                .put("rawImageEvent", rawImage)
            val line = "MATRIX_E2EE_EVIDENCE=" + evidence.toString()
            Log.i("MatrixE2eeLive", line)
            println(line)
            File(context.filesDir, "matrix-e2ee-evidence.json").writeText(evidence.toString(2))

            timelineListener.cancel()
            timelineListener.close()
            timelineAListener.cancel()
            timelineAListener.close()
            timelineB.close()
            roomATimeline.close()
            roomA.close()
            syncA.cancel()
            syncB.cancel()
        } finally {
            clients.forEach { runCatching { it.close() } }
        }
    }

    private suspend fun buildClient(account: Account, name: String): Client {
        val data = File(context.cacheDir, "e2e/$name/data").apply { mkdirs() }
        val cache = File(context.cacheDir, "e2e/$name/cache").apply { mkdirs() }
        val client = ClientBuilder()
            .homeserverUrl(homeserver)
            .sqliteStore(
                SqliteStoreBuilder(
                    dataPath = data.absolutePath,
                    cachePath = cache.absolutePath,
                ),
            )
            .slidingSyncVersionBuilder(SlidingSyncVersionBuilder.NONE)
            .crossProcessLockConfig(CrossProcessLockConfig.SingleProcess)
            .build()
        client.login(
            username = account.username,
            password = account.password,
            initialDeviceName = "maodouchat-e2e-$name",
            deviceId = null,
        )
        return client
    }

    private fun startClassicSync(client: Client): TaskHandle =
        client.syncV2(
            SyncSettingsV2(timeoutMs = 30_000u, fullState = true),
            object : SyncListenerV2 {
                override fun onUpdate(syncResponse: SyncResponseV2) = Unit
            },
        )

    private fun register(baseUsername: String): Account {
        val password = "Passw0rd-${UUID.randomUUID()}"
        val payload = JSONObject()
            .put("username", baseUsername)
            .put("password", password)
            .put("auth", JSONObject().put("type", "m.login.dummy"))
            .put("initial_device_display_name", "maodouchat-e2e")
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
                accessToken = json.getString("access_token"),
            )
        }
    }

    private fun waitForRawEvent(
        token: String,
        roomId: String,
        predicate: (JSONObject) -> Boolean,
    ): JSONObject? {
        repeat(20) {
            fetchRawEvents(token, roomId).firstOrNull(predicate)?.let { return it }
            Thread.sleep(500)
        }
        return null
    }

    private fun fetchRawEvents(token: String, roomId: String): List<JSONObject> {
        val encoded = URLEncoder.encode(roomId, "UTF-8").replace("+", "%20")
        val request = Request.Builder()
            .url("$homeserver/_matrix/client/v3/rooms/$encoded/messages?dir=b&limit=50")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val chunk = JSONObject(response.body?.string().orEmpty()).optJSONArray("chunk")
            return buildList {
                for (i in 0 until (chunk?.length() ?: 0)) {
                    chunk?.optJSONObject(i)?.let(::add)
                }
            }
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

    private fun TimelineDiff.eventItems(): List<TimelineItem> = when (this) {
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
        val accessToken: String,
    )
}
