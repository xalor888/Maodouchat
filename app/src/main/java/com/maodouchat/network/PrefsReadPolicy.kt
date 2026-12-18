package com.maodouchat.network

import android.util.Log
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * TokenManager 的加密偏好读取重试。
 *
 * 两条路径都不允许阻塞主线程：
 * - [read] 同步三次尝试、不退避（调用方可能在主线程，Thread.sleep 会拖慢冷启动）；
 * - [readWithBackoff] 供 IO 协程使用，按 40/80ms 协程 delay 退避。
 *
 * 只重试可恢复错误（RuntimeException / IOException / GeneralSecurityException）；
 * CancellationException 与 Error 直接向上抛。
 */
internal object PrefsReadPolicy {
    private const val ATTEMPTS = 3

    fun <T> readWithRetry(key: String, tag: String, load: () -> T): T? {
        var lastError: Exception? = null
        repeat(ATTEMPTS) {
            try {
                return load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!isRecoverable(error)) throw error
                lastError = error
            }
        }
        Log.w(tag, "read failed after retries (key=$key)", lastError)
        return null
    }

    suspend fun <T> readWithBackoff(key: String, tag: String, load: () -> T): T? {
        var lastError: Exception? = null
        repeat(ATTEMPTS) { attempt ->
            try {
                return load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!isRecoverable(error)) throw error
                lastError = error
                if (attempt < ATTEMPTS - 1) delay(40L * (attempt + 1))
            }
        }
        Log.w(tag, "read failed after retries (key=$key)", lastError)
        return null
    }

    private fun isRecoverable(error: Exception): Boolean =
        error is RuntimeException || error is IOException || error is GeneralSecurityException
}
