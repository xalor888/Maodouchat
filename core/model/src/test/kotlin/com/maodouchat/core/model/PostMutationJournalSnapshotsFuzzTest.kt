// Fuzz / random-oracle tests for the MutationSnapshot sealed variants
// (checklist line 931, 224th block). Test-only, zero production changes.
// InMemoryPostMutationJournalFuzzTest only ever builds PostLike; the other five
// variants (CommentLike, PostDeletion, CommentDeletion, PostEdit, CommentEdit)
// had no test coverage. The oracle builds the expected canonical string from
// the raw random inputs at construction time (never by reading the snapshot
// back), and an exhaustive when over the sealed class must reproduce it.
package com.maodouchat.core.model

import java.util.UUID
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private val STR_POOL_224 = listOf(
    "", " ", "hello", "你好世界", "🦊 emoji", "a".repeat(300),
    "line1\nline2", "  padded  ", "tab\there", "quote\"x\"", "back\\slash",
)

private fun randomUser224(r: Random): UserDto = UserDto(
    id = "u${r.nextInt(1000)}",
    name = STR_POOL_224[r.nextInt(STR_POOL_224.size)],
    email = if (r.nextBoolean()) "a${r.nextInt(100)}@x.io" else "",
    avatar = if (r.nextBoolean()) "av${r.nextInt(10)}" else null,
    status = STR_POOL_224[r.nextInt(STR_POOL_224.size)],
    isOnline = r.nextBoolean(),
    isModerator = r.nextBoolean(),
    lastSeen = r.nextLong(0, 2_000_000_000_000L),
    username = if (r.nextBoolean()) "un${r.nextInt(100)}" else null,
)

private fun randomPost224(r: Random): PostDto = PostDto(
    id = "p${r.nextInt(1000)}",
    author = randomUser224(r),
    content = STR_POOL_224[r.nextInt(STR_POOL_224.size)],
    imageUrls = List(r.nextInt(0, 4)) { "https://img.example.com/${r.nextInt(100)}.jpg" },
    visibility = listOf("PUBLIC", "PRIVATE", "FRIENDS", "", "public")[r.nextInt(5)],
    createdAt = r.nextLong(0, 2_000_000_000_000L),
    editedAt = if (r.nextBoolean()) r.nextLong(0, 2_000_000_000_000L) else null,
    likeCount = r.nextInt(-5, 100_000),
    commentCount = r.nextInt(-5, 100_000),
    likedByMe = r.nextBoolean(),
    isMine = r.nextBoolean(),
)

private fun randomComment224(r: Random): PostCommentDto = PostCommentDto(
    id = "c${r.nextInt(1000)}",
    postId = "p${r.nextInt(1000)}",
    author = randomUser224(r),
    content = STR_POOL_224[r.nextInt(STR_POOL_224.size)],
    createdAt = r.nextLong(0, 2_000_000_000_000L),
    isMine = r.nextBoolean(),
    parentId = if (r.nextBoolean()) "c${r.nextInt(1000)}" else null,
    likeCount = r.nextInt(-5, 100_000),
    likedByMe = r.nextBoolean(),
)

// Snapshot + expected canonical string, both built from the same raw inputs;
// the expected string never reads the snapshot back.
private fun randomSnapshot224(r: Random): Pair<MutationSnapshot, String> = when (r.nextInt(6)) {
    0 -> {
        val postId = "p${r.nextInt(1000)}"
        val wasLiked = r.nextBoolean()
        val previousCount = r.nextInt()
        MutationSnapshot.PostLike(postId, wasLiked, previousCount) to
            "PostLike|$postId|$wasLiked|$previousCount"
    }
    1 -> {
        val commentId = "c${r.nextInt(1000)}"
        val postId = "p${r.nextInt(1000)}"
        val wasLiked = r.nextBoolean()
        val previousCount = r.nextInt()
        MutationSnapshot.CommentLike(commentId, postId, wasLiked, previousCount) to
            "CommentLike|$commentId|$postId|$wasLiked|$previousCount"
    }
    2 -> {
        val post = randomPost224(r)
        val originalIndex = r.nextInt()
        MutationSnapshot.PostDeletion(post, originalIndex) to
            "PostDeletion|${post.id}|${post.author.id}|${post.content}|" +
            "${post.likeCount}|${post.commentCount}|$originalIndex"
    }
    3 -> {
        val comment = randomComment224(r)
        val originalIndex = r.nextInt()
        MutationSnapshot.CommentDeletion(comment, originalIndex) to
            "CommentDeletion|${comment.id}|${comment.postId}|${comment.author.id}|" +
            "${comment.content}|${comment.parentId}|$originalIndex"
    }
    4 -> {
        val postId = "p${r.nextInt(1000)}"
        val previousContent = STR_POOL_224[r.nextInt(STR_POOL_224.size)]
        val previousVisibility = listOf("PUBLIC", "PRIVATE", "FRIENDS", "", "public")[r.nextInt(5)]
        MutationSnapshot.PostEdit(postId, previousContent, previousVisibility) to
            "PostEdit|$postId|$previousContent|$previousVisibility"
    }
    else -> {
        val commentId = "c${r.nextInt(1000)}"
        val previousContent = STR_POOL_224[r.nextInt(STR_POOL_224.size)]
        MutationSnapshot.CommentEdit(commentId, previousContent) to
            "CommentEdit|$commentId|$previousContent"
    }
}

// Exhaustive when (no else): the compiler enforces that all six variants are
// handled, and the canonical string must reproduce every field exactly.
private fun describe224(snap: MutationSnapshot): String = when (snap) {
    is MutationSnapshot.PostLike ->
        "PostLike|${snap.postId}|${snap.wasLiked}|${snap.previousCount}"
    is MutationSnapshot.CommentLike ->
        "CommentLike|${snap.commentId}|${snap.postId}|${snap.wasLiked}|${snap.previousCount}"
    is MutationSnapshot.PostDeletion ->
        "PostDeletion|${snap.post.id}|${snap.post.author.id}|${snap.post.content}|" +
            "${snap.post.likeCount}|${snap.post.commentCount}|${snap.originalIndex}"
    is MutationSnapshot.CommentDeletion ->
        "CommentDeletion|${snap.comment.id}|${snap.comment.postId}|${snap.comment.author.id}|" +
            "${snap.comment.content}|${snap.comment.parentId}|${snap.originalIndex}"
    is MutationSnapshot.PostEdit ->
        "PostEdit|${snap.postId}|${snap.previousContent}|${snap.previousVisibility}"
    is MutationSnapshot.CommentEdit ->
        "CommentEdit|${snap.commentId}|${snap.previousContent}"
}

class PostMutationJournalSnapshotsFuzzTest {

    @Test
    fun randomSnapshotsRoundTripEveryField() {
        val r = Random(224321)
        val seen = mutableSetOf<String>()
        repeat(300) {
            val (snap, expected) = randomSnapshot224(r)
            assertEquals(expected, describe224(snap))
            seen.add(snap::class.simpleName ?: "?")
        }
        // All six variants must have been generated.
        assertEquals(
            setOf("PostLike", "CommentLike", "PostDeletion", "CommentDeletion", "PostEdit", "CommentEdit"),
            seen,
        )
    }

    @Test
    fun snapshotEqualityAndCopy() {
        val r = Random(224322)
        repeat(300) {
            val (snap, _) = randomSnapshot224(r)
            // copy() lives on each data-class subclass, not on the sealed base.
            val copied: MutationSnapshot = when (snap) {
                is MutationSnapshot.PostLike -> snap.copy()
                is MutationSnapshot.CommentLike -> snap.copy()
                is MutationSnapshot.PostDeletion -> snap.copy()
                is MutationSnapshot.CommentDeletion -> snap.copy()
                is MutationSnapshot.PostEdit -> snap.copy()
                is MutationSnapshot.CommentEdit -> snap.copy()
            }
            assertEquals(snap, copied)
            assertEquals(snap.hashCode(), copied.hashCode())
            val changed: MutationSnapshot = when (snap) {
                is MutationSnapshot.PostLike -> snap.copy(previousCount = snap.previousCount + 1)
                is MutationSnapshot.CommentLike -> snap.copy(wasLiked = !snap.wasLiked)
                is MutationSnapshot.PostDeletion -> snap.copy(originalIndex = snap.originalIndex + 1)
                is MutationSnapshot.CommentDeletion -> snap.copy(originalIndex = snap.originalIndex + 1)
                is MutationSnapshot.PostEdit -> snap.copy(previousContent = snap.previousContent + "!")
                is MutationSnapshot.CommentEdit -> snap.copy(previousContent = snap.previousContent + "!")
            }
            assertNotEquals(snap, changed)
            assertTrue(snap.toString().contains(snap::class.simpleName ?: "MutationSnapshot"))
        }
    }

    @Test
    fun journalEntryIdAndTimestamp() {
        val r = Random(224323)
        for (type in MutationType.entries) {
            val (snap, _) = randomSnapshot224(r)
            val entry = JournalEntry(
                id = "id-${type.name}",
                type = type,
                targetId = "t-${type.name}",
                snapshot = snap,
                timestamp = 123L,
            )
            assertEquals("id-${type.name}", entry.id)
            assertEquals(type, entry.type)
            assertEquals("t-${type.name}", entry.targetId)
            assertEquals(123L, entry.timestamp)
            assertEquals(snap, entry.snapshot)
        }
        val before = System.currentTimeMillis()
        val auto = JournalEntry(
            type = MutationType.LIKE_POST,
            targetId = "t1",
            snapshot = MutationSnapshot.PostLike("p1", false, 0),
        )
        val after = System.currentTimeMillis()
        // Default id is a fresh UUID; default timestamp is captured at construction.
        UUID.fromString(auto.id)
        assertTrue(auto.timestamp in before..after, "default timestamp must be construction time")
        val auto2 = JournalEntry(
            type = MutationType.LIKE_POST,
            targetId = "t1",
            snapshot = MutationSnapshot.PostLike("p1", false, 0),
        )
        assertNotEquals(auto.id, auto2.id)
        assertEquals(auto, auto.copy())
        assertFalse(auto == auto2)
    }

    @Test
    fun pinnedSnapshotBoundaries() {
        for (count in listOf(Int.MIN_VALUE, -1, 0, 1, Int.MAX_VALUE)) {
            val like = MutationSnapshot.PostLike("p", true, count)
            assertEquals(count, like.previousCount)
            val clike = MutationSnapshot.CommentLike("c", "p", false, count)
            assertEquals(count, clike.previousCount)
        }
        for (index in listOf(-1, 0, Int.MAX_VALUE)) {
            assertEquals(index, MutationSnapshot.PostDeletion(randomPost224(Random(1)), index).originalIndex)
            assertEquals(index, MutationSnapshot.CommentDeletion(randomComment224(Random(2)), index).originalIndex)
        }
        val emptyEdit = MutationSnapshot.PostEdit("p", "", "")
        assertEquals("", emptyEdit.previousContent)
        assertEquals("", emptyEdit.previousVisibility)
        val uniEdit = MutationSnapshot.CommentEdit("c", "🦊\n\ttab")
        assertEquals("🦊\n\ttab", uniEdit.previousContent)
        assertEquals(6, MutationType.entries.size)
    }
}
