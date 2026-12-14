package com.maodouchat.session

/**
 * P0-09：本地加密存储重建的固定顺序。
 *
 * 任何一步都不能依赖上一步留下的旧 DB/DAO/Runtime 引用；顺序本身是契约，
 * 新增步骤必须显式插进这份枚举与 [LocalStorageRebuildCoordinator.rebuild]。
 */
internal enum class LocalStorageRebuildStep {
    STOP_MESSAGING_RUNTIME,
    STOP_SENDER_KEY_RETRY,
    CANCEL_BACKGROUND_WORK,
    CLOSE_DATABASE,
    CLEAR_REFERENCES,
    OPEN_DATABASE,
    START_RUNTIME,
}

/**
 * 可单测的重建编排：停止旧 runtime → 停止 sender-key 重试 → 取消后台任务 →
 * 关库 → 清所有引用 → 建新库 → 重启 runtime。
 */
internal class LocalStorageRebuildCoordinator(
    private val stopMessagingRuntime: () -> Unit,
    private val stopSenderKeyRetry: () -> Unit,
    private val cancelBackgroundWork: () -> Unit,
    private val closeDatabase: () -> Unit,
    private val clearReferences: () -> Unit,
    private val openDatabase: () -> Unit,
    private val startRuntime: () -> Unit,
    private val onStep: (LocalStorageRebuildStep) -> Unit = {},
    private val onFailure: (LocalStorageRebuildStep, Throwable) -> Unit = { _, _ -> },
) {
    fun rebuild() {
        execute(LocalStorageRebuildStep.STOP_MESSAGING_RUNTIME, stopMessagingRuntime)
        execute(LocalStorageRebuildStep.STOP_SENDER_KEY_RETRY, stopSenderKeyRetry)
        execute(LocalStorageRebuildStep.CANCEL_BACKGROUND_WORK, cancelBackgroundWork)
        execute(LocalStorageRebuildStep.CLOSE_DATABASE, closeDatabase)
        execute(LocalStorageRebuildStep.CLEAR_REFERENCES, clearReferences)
        execute(LocalStorageRebuildStep.OPEN_DATABASE, openDatabase)
        execute(LocalStorageRebuildStep.START_RUNTIME, startRuntime)
    }

    private fun execute(step: LocalStorageRebuildStep, action: () -> Unit) {
        onStep(step)
        runCatching(action).onFailure { onFailure(step, it) }
    }
}
