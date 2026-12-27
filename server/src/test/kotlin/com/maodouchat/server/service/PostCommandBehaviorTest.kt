package com.maodouchat.server.service

import com.maodouchat.server.db.CommentLikes
import com.maodouchat.server.db.PostComments
import com.maodouchat.server.db.PostImageClaims
import com.maodouchat.server.db.PostLikes
import com.maodouchat.server.db.Posts
import com.maodouchat.server.db.Reports
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.ExecuteActionResult
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.ReportWorkflow
import com.maodouchat.server.repository.executeActionAfterBusinessSuccess
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 动态写命令与图片占用服务行为安全网：验证切换 `suspend` + `serverTransaction` + `Mutex.withLock` 后，
 * 创建/更新/删除/评论/并发图片占用/举报处置事务内删除与提交后文件清理语义保持不变。
 */
class PostCommandBehaviorTest {

    private fun setupDb() {
        val dbUrl =
            "jdbc:h2:mem:post-cmd-${kotlin.random.Random.nextInt(1_000_000)}-${DB_COUNTER.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
    }

    private fun seedUser(userId: String, name: String = userId) {
        transaction {
            Users.insert {
                it[id] = userId
                it[Users.name] = name
                it[email] = "$userId@test.local"
                it[passwordHash] = "hash"
            }
        }
    }

    private fun createPostImage(userId: String, hexSuffix: String, ageMs: Long = 0L): Pair<String, String> {
        val postsDir = File(storageDir, "posts").apply { mkdirs() }
        val filename = "post_${userId}_${hexSuffix}.jpg"
        val file = File(postsDir, filename)
        file.writeText("stub-image")
        if (ageMs > 0L) {
            file.setLastModified(System.currentTimeMillis() - ageMs)
        }
        val url = "${FileStorageService.baseUrl}/api/files/post-image/$filename"
        return filename to url
    }

    @Test
    fun `create update and delete post enforce ownership and clean up claims comments likes and files`(): Unit = runBlocking {
        setupDb()
        seedUser("alice")
        seedUser("bob")
        val repo = PostRepository()
        val (filename, imageUrl) = createPostImage("alice", "10000001")

        val created = repo.createPost("alice", "hello world", listOf(imageUrl), "PUBLIC")
        assertEquals("hello world", created.content)
        assertEquals(listOf(imageUrl), created.imageUrls)
        assertEquals(created.id, repo.findPostIdByImageFilename(filename))

        assertNull(repo.updatePost(created.id, "bob", "hijack", "PRIVATE"))
        val updated = repo.updatePost(created.id, "alice", "  updated text  ", "PRIVATE")
        assertNotNull(updated)
        assertEquals("updated text", updated.content)
        assertEquals("PRIVATE", updated.visibility)
        assertNotNull(updated.editedAt)

        val comment = repo.addComment(created.id, "alice", "first comment")
        assertNotNull(comment)
        assertTrue(repo.likePost(created.id, "alice"))
        assertEquals(1 to true, repo.likeComment(created.id, comment.id, "alice"))

        assertFalse(repo.deletePost(created.id, "bob"))
        assertTrue(repo.deletePost(created.id, "alice"))
        assertNull(repo.getPostById(created.id, "alice"))
        assertNull(repo.findPostIdByImageFilename(filename))
        assertFalse(File(File(storageDir, "posts"), filename).exists())

        transaction {
            assertTrue(PostImageClaims.selectAll().where { PostImageClaims.filename eq filename }.empty())
            assertTrue(PostComments.selectAll().where { PostComments.postId eq created.id }.empty())
            assertTrue(PostLikes.selectAll().where { PostLikes.postId eq created.id }.empty())
            assertTrue(CommentLikes.selectAll().where { CommentLikes.commentId eq comment.id }.empty())
        }
    }

    @Test
    fun `concurrent createPost calls racing for the same image yield exactly one winner`(): Unit = runBlocking {
        setupDb()
        seedUser("alice")
        val repo = PostRepository()
        val (_, imageUrl) = createPostImage("alice", "10000002")

        val results = (1..6).map { index ->
            async {
                runCatching { repo.createPost("alice", "post-$index", listOf(imageUrl), "PUBLIC") }
            }
        }.awaitAll()

        val successes = results.filter { it.isSuccess }
        val failures = results.filter { it.isFailure }
        assertEquals(1, successes.size, "同一图片并发发帖只允许成功一次")
        assertEquals(5, failures.size)
        assertTrue(failures.all { it.exceptionOrNull() is IllegalArgumentException })
    }

    @Test
    fun `comment add update and delete enforce ownership and clear child parentId`(): Unit = runBlocking {
        setupDb()
        seedUser("author")
        seedUser("reader")
        seedUser("other")
        val repo = PostRepository()

        val privatePost = repo.createPost("author", "private", emptyList(), "PRIVATE")
        assertNull(repo.addComment(privatePost.id, "reader", "forbidden"))

        val publicPost = repo.createPost("author", "public", emptyList(), "PUBLIC")
        val root = repo.addComment(publicPost.id, "reader", "root comment")
        assertNotNull(root)
        val child = repo.addComment(publicPost.id, "author", "reply", replyToId = root.id)
        assertNotNull(child)
        assertNull(repo.addComment(privatePost.id, "author", "cross-post reply", replyToId = root.id))

        assertNull(repo.updateCommentForUser(root.id, publicPost.id, "other", "tampered"))
        val edited = repo.updateCommentForUser(root.id, publicPost.id, "reader", "edited comment")
        assertNotNull(edited)
        assertEquals("edited comment", edited.content)

        assertFalse(repo.deleteCommentForUser(publicPost.id, root.id, "other"))
        assertTrue(repo.deleteCommentForUser(publicPost.id, root.id, "reader"))
        assertNull(repo.getComment(root.id, "author"))
        assertNull(repo.getComment(child.id, "author")?.parentId)
    }

    @Test
    fun `moderation delete InTx rolls back cleanly on outer failure and removes file only after commit`(): Unit = runBlocking {
        setupDb()
        seedUser("alice")
        seedUser("reporter")
        seedUser("mod")
        val repo = PostRepository()
        val reportWorkflow = ReportWorkflow()
        val (filename, imageUrl) = createPostImage("alice", "10000003")
        val post = repo.createPost("alice", "reported post", listOf(imageUrl), "PUBLIC")
        val comment = repo.addComment(post.id, "reporter", "comment")!!
        val reply = repo.addComment(post.id, "alice", "reply", replyToId = comment.id)!!
        val imageFile = File(File(storageDir, "posts"), filename)
        assertTrue(imageFile.isFile)

        transaction {
            Reports.insert {
                it[id] = "rep_post_rollback"
                it[reporterId] = "reporter"
                it[targetType] = "POST"
                it[targetId] = post.id
                it[reason] = "SPAM"
                it[status] = "OPEN"
                it[createdAt] = System.currentTimeMillis()
            }
            Reports.insert {
                it[id] = "rep_comment"
                it[reporterId] = "reporter"
                it[targetType] = "COMMENT"
                it[targetId] = comment.id
                it[reason] = "SPAM"
                it[status] = "OPEN"
                it[createdAt] = System.currentTimeMillis()
            }
        }

        var rolledBackImages: Pair<String, List<String>>? = null
        assertFailsWith<IllegalStateException> {
            reportWorkflow.executeActionAfterBusinessSuccess(
                reportId = "rep_post_rollback",
                reviewerId = "mod",
                action = "DELETE_CONTENT",
                resolutionNote = "rollback test",
                businessAction = { pending ->
                    val claimed = repo.deletePostForModerationInTx(pending.targetId)
                    assertNotNull(claimed)
                    rolledBackImages = pending.targetId to claimed
                    throw IllegalStateException("simulated outer failure")
                },
            )
        }
        assertNotNull(rolledBackImages)
        assertNotNull(repo.getPostById(post.id, "alice"), "外层事务回滚后动态必须仍在")
        assertTrue(imageFile.isFile, "提交前不得删除物理图片文件")

        val commentMark = reportWorkflow.executeActionAfterBusinessSuccess(
            reportId = "rep_comment",
            reviewerId = "mod",
            action = "DELETE_CONTENT",
            resolutionNote = "ok",
            businessAction = { pending -> repo.deleteCommentForModerationInTx(pending.targetId) },
        )
        assertTrue(commentMark is ExecuteActionResult.Completed)
        assertNull(repo.getComment(comment.id, "alice"))
        assertNull(repo.getComment(reply.id, "alice")?.parentId)

        var claimedForCleanup: List<String>? = null
        val postMark = reportWorkflow.executeActionAfterBusinessSuccess(
            reportId = "rep_post_rollback",
            reviewerId = "mod",
            action = "DELETE_CONTENT",
            resolutionNote = "approved",
            businessAction = { pending ->
                claimedForCleanup = repo.deletePostForModerationInTx(pending.targetId)
                claimedForCleanup != null
            },
        )
        assertTrue(postMark is ExecuteActionResult.Completed)
        assertNull(repo.getPostById(post.id, "alice"))
        assertTrue(imageFile.isFile, "调用提交后清理前文件仍保留")

        repo.cleanupDeletedPostImages(post.id, claimedForCleanup!!)
        assertFalse(imageFile.exists())
    }

    @Test
    fun `unclaimed and stale image cleanup respect claims without nested transaction deadlocks`(): Unit = runBlocking {
        setupDb()
        seedUser("alice")
        seedUser("bob")
        val repo = PostRepository()
        val (claimedName, claimedUrl) = createPostImage("alice", "10000004", ageMs = 60_000L)
        val (unclaimedName, _) = createPostImage("alice", "10000005")
        val (staleName, _) = createPostImage("alice", "10000006", ageMs = 60_000L)

        val post = repo.createPost("alice", "keeps image", listOf(claimedUrl), "PUBLIC")
        assertEquals(setOf(claimedName), repo.allReferencedImageFilenames())

        assertFalse(repo.deleteUnclaimedPostImage(claimedName, "alice"), "已被动态引用的图片不得删除")
        assertFalse(repo.deleteUnclaimedPostImage(unclaimedName, "bob"), "非本人图片不得删除")
        assertTrue(repo.deleteUnclaimedPostImage(unclaimedName, "alice"))
        assertFalse(File(File(storageDir, "posts"), unclaimedName).exists())

        val deletedStale = repo.deleteStaleUnreferencedImages(olderThan = System.currentTimeMillis() - 10_000L)
        assertEquals(1, deletedStale)
        assertFalse(File(File(storageDir, "posts"), staleName).exists())
        assertTrue(File(File(storageDir, "posts"), claimedName).isFile)

        assertEquals(1, repo.deleteAllPostsForAuthor("alice"))
        assertNull(repo.getPostById(post.id, "alice"))
        assertFalse(File(File(storageDir, "posts"), claimedName).exists())
    }

    @Test
    fun `deleteAllPostsForAuthor preserves other authors posts and deletes own moderation post cleanly`(): Unit = runBlocking {
        setupDb()
        seedUser("alice")
        seedUser("bob")
        val repo = PostRepository()
        val (aliceImg, aliceUrl) = createPostImage("alice", "10000007")
        val (bobImg, bobUrl) = createPostImage("bob", "10000008")

        val alicePost1 = repo.createPost("alice", "a1", listOf(aliceUrl), "PUBLIC")
        val alicePost2 = repo.createPost("alice", "a2", emptyList(), "PUBLIC")
        val bobPost = repo.createPost("bob", "b1", listOf(bobUrl), "PUBLIC")

        assertEquals(2, repo.deleteAllPostsForAuthor("alice"))
        assertNull(repo.getPostById(alicePost1.id, "bob"))
        assertNull(repo.getPostById(alicePost2.id, "bob"))
        assertFalse(File(File(storageDir, "posts"), aliceImg).exists())

        assertNotNull(repo.getPostById(bobPost.id, "bob"))
        assertTrue(repo.deletePostForModeration(bobPost.id))
        assertFalse(repo.deletePostForModeration(bobPost.id))
        assertFalse(File(File(storageDir, "posts"), bobImg).exists())
    }

    private companion object {
        val DB_COUNTER = AtomicInteger()
        val storageDir: File = Files.createTempDirectory("maodou-post-cmd-behavior").toFile().also { dir ->
            System.setProperty("STORAGE_DIR", dir.absolutePath)
            java.lang.Runtime.getRuntime().addShutdownHook(Thread { dir.deleteRecursively() })
        }
    }
}
