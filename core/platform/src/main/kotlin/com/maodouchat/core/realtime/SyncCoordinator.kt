package com.maodouchat.core.realtime

import com.maodouchat.core.network.SyncApi
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 统一事件流消费监听器。
 *
 * 本切片仅负责记录/分发服务端事件指针，不直接写入消息库或修改 UI 状态。
 */
fun interface SyncEventListener {
    suspend fun onEvent(event: SyncEvent)

    companion object {
        val NO_OP: SyncEventListener = SyncEventListener { }
    }
}

/**
 * 单次 [SyncCoordinator.syncOnce] 的执行摘要。
 */
data class SyncOutcome(
    val pagesFetched: Int,
    val eventsProcessed: Int,
    val finalPts: Long,
    val hasMoreRemaining: Boolean,
)

/**
 * Phase 4 统一事件流同步协调器。
 *
 * 单页语义严格按以下顺序执行：
 * 1. 读取本地游标 `cursor`；
 * 2. 调用 [SyncApi.fetchSync] 拉取 `since = cursor` 的增量页；
 * 3. 按顺序将 `page.events` 分发给 [listener]；
 * 4. 仅在分发全部成功且 `page.nextPts > cursor` 时调用 [SyncApi.ackSync]；
 * 5. 仅在 ACK 成功后调用 [SyncCursorStore.write] 推进本地水位。
 *
 * 任一步骤失败均立即停止，不推进本地水位（事件可重放）。
 * 当 `page.hasMore == true` 时继续分页拉取，直到 `hasMore == false` 或达到 [maxPages] 上限
 * （或游标未推进以防异常响应死循环）。
 */
class SyncCoordinator(
    private val api: SyncApi,
    private val cursorStore: SyncCursorStore,
    private val listener: SyncEventListener = SyncEventListener.NO_OP,
    private val pageSize: Int = SyncApi.DEFAULT_LIMIT,
    private val maxPages: Int = DEFAULT_MAX_PAGES,
) {
    private val mutex = Mutex()
    private val latestServerPtsHint = AtomicLong(NO_SERVER_PTS_HINT)

    init {
        require(pageSize in 1..SyncApi.MAX_LIMIT) {
            "pageSize must be in 1..${SyncApi.MAX_LIMIT}"
        }
        require(maxPages >= 1) {
            "maxPages must be >= 1"
        }
    }

    /**
     * 记录唤醒帧携带的服务端最新可见 `pts` 只读提示（仅单调取大，绝不回退）。
     *
     * **语义警告：服务端 `pts` ≠ 客户端已消费水位！**
     * - 服务端 `pts`（来自 `INBOX_AVAILABLE_V2` 的 `pts` 字段，即 `UserSyncRepository.currentPts(userId)`）
     *   仅表示「服务端至少已产生到该序号的事件」，**不是**本设备已拉取并消费的事件边界；
     * - 客户端已消费水位存储在 [cursorStore]，仅能在 [syncOnce] 完成事件分发且 ACK 成功后推进；
     * - **严禁**将此提示值作为 `GET /api/v2/sync?since=...` 的参数，也**严禁**写入 [cursorStore]，
     *   否则会跳过所有尚未消费的历史事件。
     */
    fun recordServerPtsHint(pts: Long) {
        if (pts < 0L) return
        latestServerPtsHint.updateAndGet { current -> maxOf(current, pts) }
    }

    /**
     * 返回当前已知的服务端最新可见 `pts` 只读提示；尚未收到任何有效提示时返回 `null`。
     *
     * 仅供日志、观测指标或启发式检查使用，不得替代 [cursorStore] 的已消费水位。
     */
    fun latestKnownServerPts(): Long? = latestServerPtsHint.get().takeIf { it >= 0L }

    suspend fun syncOnce(token: String): Result<SyncOutcome> = mutex.withLock {
        var cursor = cursorStore.read().coerceAtLeast(0L)
        var pagesFetched = 0
        var eventsProcessed = 0
        var hasMoreRemaining = false

        while (pagesFetched < maxPages) {
            val previousCursor = cursor
            val page = api.fetchSync(
                token = token,
                since = cursor,
                limit = pageSize,
                conversationId = null,
            ).getOrElse { error ->
                if (error is CancellationException) throw error
                return@withLock Result.failure(error)
            }
            pagesFetched++

            try {
                for (event in page.events) {
                    listener.onEvent(event)
                    eventsProcessed++
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                return@withLock Result.failure(error)
            }

            if (page.nextPts > previousCursor) {
                api.ackSync(token = token, pts = page.nextPts).getOrElse { error ->
                    if (error is CancellationException) throw error
                    return@withLock Result.failure(error)
                }
                cursorStore.write(page.nextPts)
                cursor = page.nextPts
            }

            if (!page.hasMore) {
                hasMoreRemaining = false
                break
            }

            if (page.nextPts <= previousCursor) {
                // 服务端声明 hasMore 但游标未推进时立即停止，防止无效死循环。
                hasMoreRemaining = true
                break
            }

            hasMoreRemaining = pagesFetched >= maxPages
        }

        Result.success(
            SyncOutcome(
                pagesFetched = pagesFetched,
                eventsProcessed = eventsProcessed,
                finalPts = cursor,
                hasMoreRemaining = hasMoreRemaining,
            ),
        )
    }

    companion object {
        const val DEFAULT_MAX_PAGES = 50
        private const val NO_SERVER_PTS_HINT = -1L
    }
}
