package com.maodouchat.ai

import android.content.Context
import com.maodouchat.ai.agent.AgentReadableScopes
import com.maodouchat.core.model.Message
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.toDomain
import com.maodouchat.domain.messaging.AgentReadableScope
import com.maodouchat.domain.messaging.ImageOcrPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// 轮次扫描：拉取候选图片消息，逐张过门禁后交给识别簇。
object ImageOcrScan {

    /**
     * 本轮可取集合；null 表示密聊/PIN 事实取不到，整轮放弃。
     *
     * 旧实现读 `chat_locks` 失败会回落成空集合，等于把锁住的会话当普通会话：
     * 图片会被下载、上传识别、文本落进可搜索索引——是「读到内容」而不只是「拿不到」。
     * 现在事实不可得即整轮中止（宁可 OCR 不跑，也不越界）。
     */
    internal suspend fun readableScope(database: AppDatabase): AgentReadableScope? =
        AgentReadableScopes.forDatabase(database).takeUnless { it.degraded }

    internal fun eligible(message: Message, scope: AgentReadableScope): Boolean =
        scope.allowsChat(message.chatId) && !ImageOcrPolicy.isAlreadyIndexed(message)

    suspend fun scanOnce(
        context: Context,
        database: AppDatabase,
        token: String,
        ownerUserId: String
    ): Int {
        val candidates = withContext(Dispatchers.IO) {
            database.messageDao().getImageMessages(ImageOcrPolicy.OCR_SCAN_WINDOW).map { it.toDomain() }
        }
        val scope = readableScope(database) ?: return 0
        var processed = 0
        var succeeded = 0
        for (message in candidates) {
            currentCoroutineContext().ensureActive()
            // 每张图含网络往返与落库，循环内复查会话——登出/换号立即中止，
            // 防止旧账号图片密文继续上传、OCR 结果写进新账号/清库中的共享 DB。
            if (!ImageOcrGates.sessionGate(ownerUserId)) return succeeded
            if (processed >= ImageOcrPolicy.OCR_IMAGES_PER_RUN) break
            // 秘聊 / 未解锁 PIN 会话的图片不自动 OCR：识别文本不应进入可搜索索引。
            if (!eligible(message, scope)) continue
            processed++
            if (ImageOcrRecognition.ocrAndPersist(context, database, message, token, ownerUserId)) succeeded++
        }
        return succeeded
    }
}
