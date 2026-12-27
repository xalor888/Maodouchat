package com.maodouchat.server.service

import com.maodouchat.server.db.BotApps
import com.maodouchat.server.db.BotUpdateInbox
import com.maodouchat.server.db.BotWebhookOutbox
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.BotCreateResult
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.create
import com.maodouchat.server.repository.enqueueUpdates
import java.io.PrintWriter
import java.sql.Connection
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.junit.jupiter.api.AfterEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 第 20 轮守卫：bot 事件 fanout 必须把「逐 bot 串行事务」收成一次批量写，
 * 且每个 bot 拿到的 JSON 与旧路径逐字节一致。
 */
class BotFanoutBatchBehaviorTest {

    private var database: Database? = null
    private var deliveryScope: CoroutineScope? = null

    /**
     * 记录连接与 SQL 的 DataSource：六轮压测口径的「事务次数」探针。
     *
     * Exposed 每个事务恰好取一次连接；这里再按连接记录 prepareStatement 的 SQL，
     * 因此「写事务数」= 记录到 INSERT 的连接数，而不是靠猜测。
     */
    private class RecordingDataSource(private val delegate: DataSource) : DataSource {
        val opened = AtomicInteger(0)
        val sqlByConnection: MutableList<MutableList<String>> = java.util.Collections.synchronizedList(mutableListOf())

        fun mark(): Int = sqlByConnection.size

        fun connectionsSince(mark: Int): Int = sqlByConnection.size - mark

        fun writeTransactionsSince(mark: Int): Int =
            sqlByConnection.subList(mark, sqlByConnection.size).count { sqls ->
                sqls.any { sql ->
                    sql.contains("INSERT", ignoreCase = true) &&
                        (
                            sql.contains("BOT_UPDATE_INBOX", ignoreCase = true) ||
                                sql.contains("BOT_WEBHOOK_OUTBOX", ignoreCase = true)
                            )
                }
            }

        override fun getConnection(): Connection = record(delegate.connection)

        override fun getConnection(username: String?, password: String?): Connection =
            record(delegate.getConnection(username, password))

        private fun record(connection: Connection): Connection {
            opened.incrementAndGet()
            val sqls = mutableListOf<String>()
            sqlByConnection += sqls
            val handler = java.lang.reflect.InvocationHandler { proxy, method, args ->
                when (method.name) {
                    "prepareStatement", "prepareCall" -> {
                        (args?.firstOrNull() as? String)?.let { sqls += it }
                        method.invoke(connection, *args.orEmpty())
                    }
                    "equals" -> proxy === args?.firstOrNull()
                    "hashCode" -> System.identityHashCode(proxy)
                    "toString" -> "RecordingConnection"
                    else -> try {
                        method.invoke(connection, *args.orEmpty())
                    } catch (error: java.lang.reflect.InvocationTargetException) {
                        throw error.targetException
                    }
                }
            }
            return java.lang.reflect.Proxy.newProxyInstance(
                Connection::class.java.classLoader,
                arrayOf(Connection::class.java),
                handler
            ) as Connection
        }

        override fun getLogWriter(): PrintWriter = delegate.logWriter
        override fun setLogWriter(out: PrintWriter?) = delegate.setLogWriter(out)
        override fun setLoginTimeout(seconds: Int) = delegate.setLoginTimeout(seconds)
        override fun getLoginTimeout(): Int = delegate.loginTimeout
        override fun getParentLogger(): java.util.logging.Logger = delegate.parentLogger
        override fun <T : Any?> unwrap(iface: Class<T>?): T = delegate.unwrap(iface)
        override fun isWrapperFor(iface: Class<*>?): Boolean = delegate.isWrapperFor(iface)
    }

    private lateinit var counting: RecordingDataSource

    private fun setupDb(): RecordingDataSource {
        val jdbc = org.h2.jdbcx.JdbcDataSource().apply {
            setURL("jdbc:h2:mem:bot-fanout-batch-${COUNTER.incrementAndGet()};DB_CLOSE_DELAY=-1")
            user = "sa"
            password = ""
        }
        val dataSource = RecordingDataSource(jdbc)
        counting = dataSource
        database = Database.connect(dataSource)
        initDatabase()
        transaction {
            Users.insert {
                it[id] = "u1"
                it[name] = "u1"
                it[email] = "u1@test.local"
                it[passwordHash] = "x"
            }
        }
        return dataSource
    }

    /**
     * 装一个「只收不投」的投递运行时：webhook 投递 lambda 进队列后无人消费，
     * 保证断言期间不会被异步 DEAD 回退回写 inbox 干扰。
     */
    private fun installNonDrainingRuntime() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        deliveryScope = scope
        BotWebhookService.runtime = Runtime(scope, Channel(capacity = 1024))
        BotWebhookService.lifecycleState = LifecycleState.RUNNING
    }

    @AfterEach
    fun tearDown() {
        deliveryScope?.cancel()
        deliveryScope = null
        BotWebhookService.runtime = null
        BotWebhookService.lifecycleState = LifecycleState.STOPPED
        database?.let(TransactionManager::closeAndUnregister)
        database = null
    }

    private fun createBot(username: String): String {
        val created = runBlocking { BotRepository.create("u1", "Bot $username", username, null) }
        assertIs<BotCreateResult.Success>(created)
        return created.bot.id
    }

    private fun seedChat(chatId: String, vararg bots: String) {
        transaction {
            Chats.insert {
                it[Chats.id] = chatId
                it[Chats.isGroup] = true
                it[Chats.chatType] = "GROUP"
            }
            ChatParticipants.insert {
                it[ChatParticipants.chatId] = chatId
                it[ChatParticipants.userId] = "u1"
                it[ChatParticipants.role] = "OWNER"
                it[ChatParticipants.joinedAt] = 1_000L
            }
            bots.forEach { botId ->
                ChatParticipants.insert {
                    it[ChatParticipants.chatId] = chatId
                    it[ChatParticipants.userId] = botId
                    it[ChatParticipants.role] = "MEMBER"
                    it[ChatParticipants.joinedAt] = 1_000L
                }
            }
        }
    }

    private fun setWebhook(botId: String, url: String?) {
        transaction {
            BotApps.update({ BotApps.id eq botId }) { it[BotApps.webhookUrl] = url }
        }
    }

    private fun expectedBody(chatId: String, messageId: String, senderId: String, text: String, ts: Long): String =
        buildJsonObject {
            put("event", "bot_message")
            put("chatId", chatId)
            put("messageId", messageId)
            put("senderId", senderId)
            put("type", "TEXT")
            put("text", text)
            put("ts", ts)
        }.toString()

    @Test
    fun `mixed fanout writes exactly one inbox or outbox row per bot with identical body`() = runBlocking {
        setupDb()
        installNonDrainingRuntime()
        val bots = listOf("fan_a", "fan_b", "fan_c", "fan_d", "fan_e").map(::createBot)
        val sender = "u1"
        val inboxBots = bots.subList(0, 3)
        val webhookBots = bots.subList(3, 5)
        seedChat("cfan", *bots.toTypedArray())
        webhookBots.forEachIndexed { index, botId ->
            setWebhook(botId, "https://hooks.example.invalid/$index")
        }

        val mark = counting.mark()
        BotWebhookService.notifyChatEvent(
            chatId = "cfan",
            event = "bot_message",
            messageId = "svc_1",
            senderId = sender,
            type = "TEXT",
            textPreview = "hello fanout",
        )
        assertEquals(
            2,
            counting.writeTransactionsSince(mark),
            "3 inbox + 2 outbox 的混合 fanout 分两段落库（outbox 1 + inbox 1）",
        )

        val inbox = transaction {
            BotUpdateInbox.selectAll()
                .where { BotUpdateInbox.botId inList bots }
                .map { it[BotUpdateInbox.botId] to it[BotUpdateInbox.updateJson] }
        }
        val outbox = transaction {
            BotWebhookOutbox.selectAll()
                .where { BotWebhookOutbox.botId inList bots }
                .map { it[BotWebhookOutbox.botId] to it[BotWebhookOutbox.body] }
        }

        assertEquals(emptySet(), inbox.map { it.first }.toSet() - inboxBots.toSet(), "只有无 webhook 的 bot 入 inbox")
        assertEquals(emptySet(), outbox.map { it.first }.toSet() - webhookBots.toSet(), "只有配置 webhook 的 bot 入 outbox")
        assertEquals(3, inbox.size, "3 个无 webhook 的 bot 各 1 条 inbox")
        assertEquals(2, outbox.size, "2 个有 webhook 的 bot 各 1 条 outbox")
        assertEquals(inboxBots.toSet(), inbox.map { it.first }.toSet())
        assertEquals(webhookBots.toSet(), outbox.map { it.first }.toSet())
        assertTrue(sender !in inbox.map { it.first } && sender !in outbox.map { it.first }, "发送者自己不得收到回声")

        val bodies = (inbox + outbox).map { it.second }
        assertEquals(1, bodies.distinct().size, "同一次 fanout 的 5 个 bot 必须拿到同一份 body：$bodies")
        val parsed = Json.parseToJsonElement(bodies.first()).jsonObject
        val ts = parsed.getValue("ts").jsonPrimitive.long
        assertEquals(
            expectedBody("cfan", "svc_1", sender, "hello fanout", ts),
            bodies.first(),
            "批量写入的 body 必须与逐个投递路径逐字节一致",
        )
        assertEquals("hello fanout", parsed.getValue("text").toString().trim('"'))
    }

    @Test
    fun `five inbox targets open one write transaction not five`() = runBlocking {
        setupDb()
        installNonDrainingRuntime()
        val bots = listOf("tx_a", "tx_b", "tx_c", "tx_d", "tx_e").map(::createBot)
        val single = createBot("tx_single")
        seedChat("ctx5", *bots.toTypedArray())
        seedChat("ctx1", single)

        // 预热一次，避免首个事务的元数据/方言初始化混入计数。
        val warmMark = counting.mark()
        BotWebhookService.notifyChatEvent("ctx1", "bot_message", "warm", bots[0], "TEXT", "warm")
        val singleBotCost = counting.connectionsSince(warmMark)
        val singleWrite = counting.writeTransactionsSince(warmMark)
        assertEquals(1, singleWrite, "单 bot fanout 应只有 1 个写事务，实际 $singleWrite")

        val batchMark = counting.mark()
        BotWebhookService.notifyChatEvent(
            chatId = "ctx5",
            event = "bot_message",
            messageId = "svc_5",
            senderId = "u_other_sender",
            type = "TEXT",
            textPreview = "batch fanout",
        )
        val fiveBotCost = counting.connectionsSince(batchMark)
        val fiveWrites = counting.writeTransactionsSince(batchMark)

        // 1 次目标解析（读）+ 1 次批量写；旧实现是 1 + 5 次连接。
        assertEquals(2, singleBotCost, "单 bot fanout 应为 1 读 + 1 写：$singleBotCost")
        assertEquals(2, fiveBotCost, "5 个 bot 也必须只有 1 写事务（总连接 1 读 + 1 写），实际 $fiveBotCost")
        assertEquals(1, fiveWrites, "5 个 bot 的写事务数必须为 1，实际 $fiveWrites")

        val inboxCount = transaction {
            BotUpdateInbox.selectAll().where { BotUpdateInbox.botId inList bots }.count()
        }
        assertEquals(5, inboxCount, "5 个 bot 各写 1 条 inbox")
    }

    @Test
    fun `seventeen inbox targets open two chunk transactions`() = runBlocking {
        setupDb()
        installNonDrainingRuntime()
        val bots = (0 until 17).map { createBot("chunk_$it") }
        seedChat("cthunk17", *bots.toTypedArray())
        val mark = counting.mark()
        BotWebhookService.notifyChatEvent(
            chatId = "cthunk17",
            event = "bot_message",
            messageId = "svc_chunk17",
            senderId = "u_other_sender",
            type = "TEXT",
            textPreview = "chunked fanout",
        )
        assertEquals(
            2,
            counting.writeTransactionsSince(mark),
            "17 个 inbox 目标必须按 16-bot 分片：16 + 1 共 2 个写事务",
        )
        val inboxCount = transaction {
            BotUpdateInbox.selectAll().where { BotUpdateInbox.botId inList bots }.count()
        }
        assertEquals(17, inboxCount, "17 个 bot 各写 1 条 inbox")
    }

    @Test
    fun `direct notify writes only the webhook outbox row for webhook bots`() = runBlocking {
        setupDb()
        installNonDrainingRuntime()
        val webhookBot = createBot("direct_hook")
        val plainBot = createBot("direct_plain")
        setWebhook(webhookBot, "https://hooks.example.invalid/direct")
        val body = """{"event":"callback","botId":"$webhookBot"}"""

        BotWebhookService.notifyBotDirect(webhookBot, body)
        BotWebhookService.notifyBotDirect(plainBot, body)

        val outbox = transaction {
            BotWebhookOutbox.selectAll().where { BotWebhookOutbox.botId inList listOf(webhookBot, plainBot) }
                .map { it[BotWebhookOutbox.botId] to it[BotWebhookOutbox.body] }
        }
        assertEquals(listOf(webhookBot to body), outbox, "webhook bot 落 1 条 outbox，无 webhook bot 不落")
        val inbox = transaction {
            BotUpdateInbox.selectAll()
                .where { BotUpdateInbox.botId inList listOf(webhookBot, plainBot) }
                .count()
        }
        assertEquals(0, inbox, "notifyBotDirect 的 inbox 由调用方负责，此处不得补写")
    }

    @Test
    fun `batch enqueue keeps the 500 row FIFO cap unchanged`() = runBlocking {
        setupDb()
        val bot = createBot("batch_cap")
        transaction {
            repeat(500) { seq ->
                BotUpdateInbox.insert {
                    it[BotUpdateInbox.botId] = bot
                    it[BotUpdateInbox.updateJson] = """{"seq":$seq}"""
                    it[BotUpdateInbox.createdAt] = 1_000L + seq
                }
            }
        }

        BotRepository.enqueueUpdates(listOf(bot to """{"seq":500}"""))
        BotRepository.enqueueUpdates(listOf(bot to """{"seq":501}"""))

        val rows = transaction {
            BotUpdateInbox.selectAll()
                .where { BotUpdateInbox.botId eq bot }
                .orderBy(BotUpdateInbox.id to org.jetbrains.exposed.sql.SortOrder.ASC)
                .map { it[BotUpdateInbox.updateJson] }
        }
        assertEquals(500, rows.size, "批量入口也必须守住 500 条封顶")
        assertEquals("""{"seq":2}""", rows.first(), "FIFO 淘汰最旧的两条")
        assertEquals("""{"seq":501}""", rows.last())
    }

    /**
     * 第 21 轮守卫：批量入队与「bot 被停用」并发时，允许这批写入或跳过，但不得写坏数据
     * （不得给 disabled bot 留半行、不得越界 500、不得丢已存在行）。
     */
    @Test
    fun `concurrent disable during batch enqueue never corrupts the inbox`() = runBlocking {
        setupDb()
        val bots = (0 until 16).map { createBot("race_$it") }
        // 每个 bot 先积压到 500，触发淘汰分支与停用竞争。
        transaction {
            bots.forEach { bot ->
                repeat(500) { seq ->
                    BotUpdateInbox.insert {
                        it[BotUpdateInbox.botId] = bot
                        it[BotUpdateInbox.updateJson] = """{"seed":$seq}"""
                        it[BotUpdateInbox.createdAt] = 1_000L + seq
                    }
                }
            }
        }

        val start = java.util.concurrent.CountDownLatch(1)
        val enqueued = kotlinx.coroutines.CompletableDeferred<Unit>()
        val enqueueJob = async(Dispatchers.IO) {
            start.await()
            BotRepository.enqueueUpdates(bots.map { it to """{"event":"race"}""" })
            enqueued.complete(Unit)
        }
        val disableJob = async(Dispatchers.IO) {
            start.await()
            bots.take(8).forEach { botId ->
                transaction {
                    BotApps.update({ BotApps.id eq botId }) { it[BotApps.enabled] = false }
                }
            }
        }
        start.countDown()
        val (_, _) = awaitAll(enqueueJob, disableJob)
        enqueued.await()

        val rows = transaction {
            bots.associateWith { bot ->
                BotUpdateInbox.selectAll()
                    .where { BotUpdateInbox.botId eq bot }
                    .orderBy(BotUpdateInbox.id to org.jetbrains.exposed.sql.SortOrder.ASC)
                    .map { it[BotUpdateInbox.updateJson] }
            }
        }
        bots.forEach { bot ->
            val body = rows.getValue(bot)
            assertTrue(body.size <= 500, "任何 bot 都不得超过 500 条（${bot}: ${body.size}）")
            assertTrue(body.isNotEmpty(), "已存在行不得被整批写坏/清空（$bot）")
        }
        // 被停用的 bot：要么这批事件没写入（body 全为 seed），要么写入 1 条且仍守 500。
        val disabledBodies = bots.take(8).map { rows.getValue(it) }
        disabledBodies.forEach { body ->
            val raceRows = body.count { it == """{"event":"race"}""" }
            assertTrue(raceRows <= 1, "停用竞争下同一 bot 至多 1 条新事件：$raceRows")
        }
        // JSON 全部可解析、无截断。
        rows.values.flatten().forEach { raw ->
            assertTrue(runCatching { Json.parseToJsonElement(raw) }.isSuccess, "损坏的 JSON 行：$raw")
        }
        assertEquals(
            bots.size * 500,
            rows.values.sumOf { it.size },
            "16 bot × 500 总行数必须守恒（允许新事件替换最旧行，不允许膨胀或丢批）",
        )
    }

    companion object {
        private val COUNTER = AtomicInteger(0)
    }
}
