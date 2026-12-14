package com.maodouchat.server.plugins

import io.lettuce.core.RedisClient
import io.lettuce.core.RedisURI
import io.lettuce.core.api.StatefulRedisConnection
import io.lettuce.core.pubsub.RedisPubSubAdapter
import io.lettuce.core.pubsub.RedisPubSubListener
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

/**
 * B08：跨节点实时 fanout。发布侧把 `(userId, message)` 编码后 PUBLISH 到 Redis 频道；
 * 每个节点订阅同一频道，并把收到的消息投递到**本节点**的连接注册表。
 *
 * 语义说明：
 * - Redis pub/sub 会把消息送给所有订阅者（包括发布者自己），因此发布路径不做本地直投，
 *   统一等待订阅回环，保证多节点行为一致；无本地会话的节点收到后自然丢弃。
 * - 实时事件是 best-effort：Redis 短暂不可用时发布失败只记日志，不回滚业务事务；
 *   客户端重连后的 pull 同步（mailbox 为真相源）负责收敛。
 * - Lettuce 默认 auto-reconnect 并自动恢复订阅，节点恢复后无需重启应用。
 */
class RedisRealtimeBus(
    redisUrl: String,
    val channel: String = DEFAULT_CHANNEL,
    private val deliverLocal: suspend (userId: String, message: String) -> Unit = { userId, message ->
        LocalRealtimeBus.deliverToLocalSessions(userId, message)
    },
) : RealtimeBus, AutoCloseable {

    private val logger = LoggerFactory.getLogger(RedisRealtimeBus::class.java)
    private val redisUri = RedisURI.create(redisUrl)
    private val client = RedisClient.create(redisUri)
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val inbox = Channel<RealtimeFrame>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var commands: StatefulRedisConnection<String, String>? = null

    @Volatile
    private var subscription: StatefulRedisPubSubConnection<String, String>? = null

    @Volatile
    private var consumer: Job? = null

    private val listener: RedisPubSubListener<String, String> =
        object : RedisPubSubAdapter<String, String>() {
            override fun message(channel: String, message: String) {
                if (channel != this@RedisRealtimeBus.channel) return
                val frame = try {
                    json.decodeFromString<RealtimeFrame>(message)
                } catch (_: Exception) {
                    // 不记录原始 payload：里面可能含用户消息内容。
                    logger.warn("Ignoring malformed realtime frame on channel {}", channel)
                    return
                }
                if (inbox.trySend(frame).isFailure) {
                    logger.debug("Realtime inbox is closed; dropping frame for user {}", frame.userId)
                }
            }
        }

    init {
        require(redisUrl.isNotBlank()) { "REDIS_URL must not be blank" }
        require(channel.isNotBlank()) { "REDIS_CHANNEL must not be blank" }
    }

    /** 建立命令连接与订阅连接；订阅 ack 返回后才认为节点可接收跨节点事件。 */
    fun start() {
        check(!closed.get()) { "RedisRealtimeBus is already closed" }
        check(started.compareAndSet(false, true)) { "RedisRealtimeBus is already started" }
        try {
            commands = client.connect()
            val subscriptionConnection = client.connectPubSub()
            subscription = subscriptionConnection
            subscriptionConnection.addListener(listener)
            subscriptionConnection.sync().subscribe(channel)
            consumer = scope.launch {
                for (frame in inbox) {
                    try {
                        deliverLocal(frame.userId, frame.message)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        logger.warn("Local realtime delivery failed for user {}", frame.userId, e)
                    }
                }
            }
            logger.info(
                "Redis realtime bus connected: host={} port={} database={} channel={}",
                redisUri.host,
                redisUri.port,
                redisUri.database,
                channel,
            )
        } catch (e: Exception) {
            started.set(false)
            closeConnections()
            throw e
        }
    }

    override suspend fun publish(userId: String, message: String) {
        val connection = commands
            ?: throw IllegalStateException("RedisRealtimeBus is not started")
        val payload = json.encodeToString(RealtimeFrame(userId, message))
        try {
            connection.async().publish(channel, payload).whenComplete { subscribers, error ->
                when {
                    error != null -> logger.warn("Redis realtime publish failed on channel {}", channel, error)
                    subscribers == 0L -> logger.debug("No subscribers for realtime channel {}", channel)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 实时事件不阻塞业务：业务事务已提交，客户端重连后以 mailbox pull 收敛。
            logger.warn("Redis realtime publish failed on channel {}", channel, e)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        started.set(false)
        inbox.close()
        scope.cancel()
        closeConnections()
    }

    private fun closeConnections() {
        quietly { subscription?.removeListener(listener) }
        quietly { subscription?.async()?.unsubscribe(channel) }
        quietly { subscription?.close() }
        quietly { commands?.close() }
        quietly { client.shutdown() }
        subscription = null
        commands = null
        consumer?.cancel()
        consumer = null
    }

    private fun quietly(action: () -> Unit) {
        try {
            action()
        } catch (_: Exception) {
        }
    }

    @Serializable
    private data class RealtimeFrame(val userId: String, val message: String)

    companion object {
        const val DEFAULT_CHANNEL = "maodouchat:realtime"

        private val json = Json { ignoreUnknownKeys = true }
    }
}

/** 配置选择：空 REDIS_URL 返回 null，调用方继续使用单机 [LocalRealtimeBus]。 */
object RealtimeBusFactory {
    fun create(redisUrl: String, channel: String = RedisRealtimeBus.DEFAULT_CHANNEL): RedisRealtimeBus? =
        redisUrl.trim().takeIf(String::isNotEmpty)?.let { url ->
            RedisRealtimeBus(url, channel.trim().ifBlank { RedisRealtimeBus.DEFAULT_CHANNEL })
        }
}
