package com.maodouchat.core.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// ---------- oracle ----------

private sealed interface MediaOp216 {
    data class Apply(val transfers: List<AttachmentTransferSnapshot>) : MediaOp216
    data class Begin(val id: String) : MediaOp216
    data class Finish(
        val id: String,
        val uri: String?,
        val failure: String?,
        val mark: Boolean,
    ) : MediaOp216
    data object Consume : MediaOp216
    data class Segment(
        val id: String,
        val completed: Long,
        val total: Long,
        val start: Float,
        val end: Float,
    ) : MediaOp216
}

private data class MediaCase216(
    val base: ChatDetailUiState,
    val op: MediaOp216,
)

private fun oracleUiProgress216a(t: AttachmentTransferSnapshot): Float {
    val ratio = (t.uploadedBytes.toDouble() / t.cipherSize.coerceAtLeast(1L))
        .coerceIn(0.0, 1.0).toFloat()
    return when (t.state) {
        AttachmentTransferState.QUEUED -> 0.35f
        AttachmentTransferState.UPLOADING,
        AttachmentTransferState.PAUSED,
        AttachmentTransferState.FAILED -> 0.35f + ratio * 0.55f
        AttachmentTransferState.READY,
        AttachmentTransferState.SENDING -> 0.92f
        else -> 0f
    }
}

private fun oracleApply216a(
    state: ChatDetailUiState,
    transfers: List<AttachmentTransferSnapshot>,
): ChatDetailUiState {
    // 同 id 取最后一次传输（associateBy 的语义）。
    val byId = mutableMapOf<String, AttachmentTransferSnapshot>()
    for (t in transfers) byId[t.messageId] = t
    // 旧 progress 里已有 state 的键先清掉，再写新值。
    val progress = state.fileTransferProgress
        .filterKeys { it !in state.fileTransferStates }.toMutableMap()
    val states = mutableMapOf<String, String>()
    val errors = mutableMapOf<String, String>()
    for (t in transfers) {
        progress[t.messageId] = oracleUiProgress216a(t)
        states[t.messageId] = t.state
        if (t.lastErrorCode != null) errors[t.messageId] = t.lastErrorCode
    }
    val messages = state.messages.map { m ->
        when (byId[m.id]?.state) {
            AttachmentTransferState.FAILED -> m.copy(status = MessageStatus.FAILED)
            AttachmentTransferState.QUEUED,
            AttachmentTransferState.UPLOADING,
            AttachmentTransferState.READY,
            AttachmentTransferState.SENDING,
            AttachmentTransferState.PAUSED -> m.copy(status = MessageStatus.SENDING)
            else -> m
        }
    }
    return state.copy(
        messages = messages,
        fileTransferProgress = progress,
        fileTransferStates = states,
        fileTransferErrors = errors,
    )
}

private fun oracleBegin216a(state: ChatDetailUiState, id: String): ChatDetailUiState =
    state.copy(
        downloadingFileMessageIds = state.downloadingFileMessageIds + id,
        mediaDownloadErrorMessageIds = state.mediaDownloadErrorMessageIds - id,
        fileTransferProgress = state.fileTransferProgress + (id to 0f),
        groupEncryptionWarning = null,
    )

private fun oracleFinish216a(
    state: ChatDetailUiState,
    id: String,
    uri: String?,
    failure: String?,
    mark: Boolean,
): ChatDetailUiState = state.copy(
    downloadingFileMessageIds = state.downloadingFileMessageIds - id,
    mediaDownloadErrorMessageIds = if (mark) {
        state.mediaDownloadErrorMessageIds + id
    } else {
        state.mediaDownloadErrorMessageIds - id
    },
    fileTransferProgress = state.fileTransferProgress - id,
    fileReadyToOpenUri = uri ?: state.fileReadyToOpenUri,
    groupEncryptionWarning = failure ?: state.groupEncryptionWarning,
)

// mapSegmentProgress 的独立转录：0.01f 的 Double 值必须与生产一致。
private fun oracleMapSegment216a(
    completed: Long,
    total: Long,
    start: Float,
    end: Float,
    previous: Float,
): Float? {
    if (total <= 0L) return null
    val s = start.coerceIn(0f, 1f)
    val e = end.coerceIn(s, 1f)
    val ratio = (completed.toDouble() / total.toDouble()).coerceIn(0.0, 1.0)
    val value = (s.toDouble() + ratio * (e - s)).coerceIn(0.0, 1.0)
    val progress = value.toFloat()
    val prev = if (previous < 0f) -1f else previous.coerceIn(0f, 1f)
    if (prev >= 0f && kotlin.math.abs(prev.toDouble() - value) < 0.01f.toDouble() && progress < 1f) {
        return null
    }
    return progress
}

private fun oracleSegment216a(
    state: ChatDetailUiState,
    id: String,
    completed: Long,
    total: Long,
    start: Float,
    end: Float,
): ChatDetailUiState {
    val progress = oracleMapSegment216a(
        completed, total, start, end,
        state.fileTransferProgress[id] ?: -1f,
    ) ?: return state
    return state.copy(fileTransferProgress = state.fileTransferProgress + (id to progress))
}

private val mediaController216a = ChatMediaStateController()

private fun mediaOracle216a(c: MediaCase216): ChatDetailUiState = when (val op = c.op) {
    is MediaOp216.Apply -> oracleApply216a(c.base, op.transfers)
    is MediaOp216.Begin -> oracleBegin216a(c.base, op.id)
    is MediaOp216.Finish -> oracleFinish216a(c.base, op.id, op.uri, op.failure, op.mark)
    MediaOp216.Consume -> c.base.copy(fileReadyToOpenUri = null)
    is MediaOp216.Segment -> oracleSegment216a(c.base, op.id, op.completed, op.total, op.start, op.end)
}

private fun mediaProd216a(c: MediaCase216): ChatDetailUiState = when (val op = c.op) {
    is MediaOp216.Apply -> mediaController216a.applyTransfers(c.base, op.transfers)
    is MediaOp216.Begin -> mediaController216a.beginDownload(c.base, op.id)
    is MediaOp216.Finish -> mediaController216a.finishDownload(c.base, op.id, op.uri, op.failure, op.mark)
    MediaOp216.Consume -> mediaController216a.consumeReadyFile(c.base)
    is MediaOp216.Segment -> mediaController216a.updateSegmentProgress(
        c.base, op.id, op.completed, op.total, op.start, op.end,
    )
}

// ---------- generators ----------

private val MEDIA_IDS216 = listOf("m1", "m2", "m3", "m4", "ghost")
private val MEDIA_STATES216 = listOf(
    AttachmentTransferState.PREPARING,
    AttachmentTransferState.QUEUED,
    AttachmentTransferState.UPLOADING,
    AttachmentTransferState.READY,
    AttachmentTransferState.SENDING,
    AttachmentTransferState.PAUSED,
    AttachmentTransferState.FAILED,
    "BOGUS",
    "",
)
private val MEDIA_STATUSES216 = listOf(
    MessageStatus.SENDING, MessageStatus.SENT, MessageStatus.DELIVERED,
    MessageStatus.READ, MessageStatus.FAILED,
)

private fun randomTransfer216a(r: Random): AttachmentTransferSnapshot =
    AttachmentTransferSnapshot(
        messageId = MEDIA_IDS216[r.nextInt(MEDIA_IDS216.size)],
        state = MEDIA_STATES216[r.nextInt(MEDIA_STATES216.size)],
        uploadedBytes = r.nextLong(-100L, 10_001L),
        cipherSize = r.nextLong(-10L, 10_001L),
        lastErrorCode = if (r.nextInt(3) == 0) "E${r.nextInt(0, 5)}" else null,
    )

private fun randomBaseState216a(r: Random): ChatDetailUiState {
    val ids = MEDIA_IDS216.shuffled(r).take(r.nextInt(0, 4))
    val messages = ids.map { id ->
        Message(
            id = id, chatId = "c1", senderId = "u1", content = "hi",
            status = MEDIA_STATUSES216[r.nextInt(MEDIA_STATUSES216.size)],
        )
    }
    val progress = ids.associateWith { r.nextFloat() }
    val states = ids.associateWith { MEDIA_STATES216[r.nextInt(MEDIA_STATES216.size)] }
    return ChatDetailUiState(
        messages = messages,
        fileTransferProgress = progress,
        fileTransferStates = states,
        fileTransferErrors = ids.filter { r.nextInt(3) == 0 }
            .associateWith { "E${r.nextInt(0, 3)}" },
        downloadingFileMessageIds = ids.filter { r.nextInt(3) == 0 }.toSet(),
        mediaDownloadErrorMessageIds = ids.filter { r.nextInt(3) == 0 }.toSet(),
        fileReadyToOpenUri = if (r.nextInt(3) == 0) "content://ready" else null,
        groupEncryptionWarning = if (r.nextInt(3) == 0) "warn" else null,
    )
}

private fun randomMediaOp216a(r: Random): MediaOp216 = when (r.nextInt(5)) {
    0 -> MediaOp216.Apply(List(r.nextInt(0, 5)) { randomTransfer216a(r) })
    1 -> MediaOp216.Begin(MEDIA_IDS216[r.nextInt(MEDIA_IDS216.size)])
    2 -> MediaOp216.Finish(
        MEDIA_IDS216[r.nextInt(MEDIA_IDS216.size)],
        if (r.nextInt(2) == 0) "content://local" else null,
        if (r.nextInt(2) == 0) "fail-msg" else null,
        r.nextBoolean(),
    )
    3 -> MediaOp216.Consume
    else -> MediaOp216.Segment(
        MEDIA_IDS216[r.nextInt(MEDIA_IDS216.size)],
        r.nextLong(-100L, 2_001L),
        r.nextLong(-10L, 2_001L),
        r.nextFloat() * 2f - 0.5f,
        r.nextFloat() * 2f - 0.5f,
    )
}

private fun randomMediaCase216a(r: Random): MediaCase216 =
    MediaCase216(randomBaseState216a(r), randomMediaOp216a(r))

private fun boundaryMediaCase216a(r: Random): MediaCase216 {
    val base = ChatDetailUiState(
        messages = listOf(
            Message(id = "m1", chatId = "c1", senderId = "u1", content = "a",
                status = MessageStatus.SENT),
            Message(id = "m2", chatId = "c1", senderId = "u1", content = "b",
                status = MessageStatus.READ),
        ),
        fileTransferProgress = mapOf("m1" to 0.5f, "stale" to 0.9f),
        fileTransferStates = mapOf("m1" to AttachmentTransferState.UPLOADING),
    )
    return when (r.nextInt(20)) {
        0 -> MediaCase216(base, MediaOp216.Apply(emptyList()))
        1 -> MediaCase216(
            base, MediaOp216.Apply(listOf(
                AttachmentTransferSnapshot("m1", AttachmentTransferState.FAILED, 0L, 0L, "E1"),
            )),
        )
        2 -> MediaCase216(
            base, MediaOp216.Apply(listOf(
                AttachmentTransferSnapshot("m1", AttachmentTransferState.UPLOADING, 0L, 0L, null),
            )),
        )
        3 -> MediaCase216(
            base, MediaOp216.Apply(listOf(
                AttachmentTransferSnapshot("m1", AttachmentTransferState.UPLOADING, 5_000L, 1_000L, null),
            )),
        )
        4 -> MediaCase216(
            base, MediaOp216.Apply(listOf(
                AttachmentTransferSnapshot("m1", AttachmentTransferState.PREPARING, 100L, 100L, null),
            )),
        )
        5 -> MediaCase216(
            base, MediaOp216.Apply(listOf(
                AttachmentTransferSnapshot("m1", "BOGUS", 100L, 100L, null),
            )),
        )
        6 -> MediaCase216(
            base, MediaOp216.Apply(listOf(
                AttachmentTransferSnapshot("m1", AttachmentTransferState.UPLOADING, -50L, 100L, null),
                AttachmentTransferSnapshot("m1", AttachmentTransferState.READY, 0L, 0L, null),
            )),
        )
        7 -> MediaCase216(
            base, MediaOp216.Apply(listOf(
                AttachmentTransferSnapshot("ghost", AttachmentTransferState.FAILED, 0L, 0L, "E9"),
            )),
        )
        8 -> MediaCase216(base, MediaOp216.Begin("m1"))
        9 -> MediaCase216(base, MediaOp216.Finish("m1", null, null, false))
        10 -> MediaCase216(base, MediaOp216.Finish("m1", "content://x", "boom", true))
        11 -> MediaCase216(base, MediaOp216.Consume)
        12 -> MediaCase216(base, MediaOp216.Segment("m1", 501L, 1_000L, 0f, 1f))
        13 -> MediaCase216(base, MediaOp216.Segment("m1", 509L, 1_000L, 0f, 1f))
        14 -> MediaCase216(base, MediaOp216.Segment("m1", 510L, 1_000L, 0f, 1f))
        15 -> MediaCase216(base, MediaOp216.Segment("m1", 1_000L, 1_000L, 0f, 1f))
        16 -> MediaCase216(base, MediaOp216.Segment("m1", 100L, 0L, 0f, 1f))
        17 -> MediaCase216(base, MediaOp216.Segment("m1", 100L, -5L, 0f, 1f))
        18 -> MediaCase216(base, MediaOp216.Segment("m1", 50L, 100L, 0.8f, 0.2f))
        else -> MediaCase216(base, MediaOp216.Segment("ghost", 50L, 100L, -0.5f, 1.5f))
    }
}

// ---------- tests ----------

class ChatMediaStateControllerFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(216201)
        repeat(300) {
            val c = randomMediaCase216a(r)
            assertEquals(mediaOracle216a(c), mediaProd216a(c))
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(216202)
        repeat(200) {
            val c = boundaryMediaCase216a(r)
            assertEquals(mediaOracle216a(c), mediaProd216a(c))
        }
    }

    @Test
    fun pinnedCases() {
        val base = ChatDetailUiState(
            messages = listOf(
                Message(id = "m1", chatId = "c1", senderId = "u1", content = "a",
                    status = MessageStatus.SENT),
            ),
            fileReadyToOpenUri = "content://prev",
            groupEncryptionWarning = "old-warn",
        )
        val cases = listOf(
            MediaCase216(base, MediaOp216.Begin("m1")),
            MediaCase216(base, MediaOp216.Finish("m1", "content://new", null, false)),
            MediaCase216(base, MediaOp216.Finish("m1", null, "dl-failed", true)),
            MediaCase216(base, MediaOp216.Consume),
            MediaCase216(
                base, MediaOp216.Apply(listOf(
                    AttachmentTransferSnapshot("m1", AttachmentTransferState.QUEUED, 0L, 100L, null),
                )),
            ),
            MediaCase216(
                base, MediaOp216.Apply(listOf(
                    AttachmentTransferSnapshot("m1", AttachmentTransferState.UPLOADING, 50L, 100L, null),
                )),
            ),
            MediaCase216(
                base, MediaOp216.Apply(listOf(
                    AttachmentTransferSnapshot("m1", AttachmentTransferState.READY, 0L, 0L, null),
                )),
            ),
            MediaCase216(
                base, MediaOp216.Apply(listOf(
                    AttachmentTransferSnapshot("m1", AttachmentTransferState.FAILED, 0L, 0L, "E2"),
                )),
            ),
            MediaCase216(base, MediaOp216.Segment("m1", 0L, 100L, 0f, 1f)),
            MediaCase216(base, MediaOp216.Segment("m1", 100L, 100L, 0.25f, 0.75f)),
            MediaCase216(base, MediaOp216.Segment("m1", 1L, 100L, 0f, 1f)),
            MediaCase216(base, MediaOp216.Segment("m1", 99L, 100L, 0f, 1f)),
        )
        for (c in cases) {
            assertEquals(mediaOracle216a(c), mediaProd216a(c))
        }
    }
}
