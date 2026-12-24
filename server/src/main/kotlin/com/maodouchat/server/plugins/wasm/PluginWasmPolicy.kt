package com.maodouchat.server.plugins.wasm

/**
 * 服务端插件 WASM 的**统一上限**（把"安全参数"从一个可选入参变成不可绕过的策略）。
 *
 * 为什么需要这一层：[PluginWasmSandbox] 允许调用方自己传 [PluginWasmSandbox.Limits]——
 * 这在测试里方便，但在路由/加载器里就是**每次调用都可能写错**的机会。这里把上限收敛成
 * 服务器级常量，并提供一个**夹紧**入口：无论调用方传什么，都不会超过这些值。
 *
 * 数值取向：服务端插件应当做"小计算"（过滤一条消息、变换一个 URL），
 * 不该跑训练任务。所以默认给得很紧，确有需要再调常量而不是逐调用点放宽。
 */
object PluginWasmPolicy {

    /** 单个模块字节上限（256 KiB）。一个几 KB 的 Wasm 已能表达相当复杂的逻辑。 */
    const val MAX_MODULE_BYTES: Int = 256 * 1024

    /** 内存页上限（1024 页 = 64 MiB），比沙箱默认的 16 MiB 宽一点但仍封顶。 */
    const val MAX_MEMORY_PAGES: Int = 1024

    /** 单次调用墙钟上限（500ms）。 */
    const val MAX_TIMEOUT_MS: Long = 500L

    /** 服务端插件**不允许**任何 host import：插件拿到的是纯计算能力。 */
    val ALLOWED_IMPORTS: Set<String> = emptySet()

    /** 结果：要么给出一份"已夹紧"的限制，要么因为模块过大直接拒绝。 */
    sealed interface Verdict {
        data class Allowed(val limits: PluginWasmSandbox.Limits) : Verdict
        data class Denied(val reason: String) : Verdict
    }

    /**
     * 按服务端上限夹紧调用方请求。
     *
     * @param moduleBytes 模块大小（字节）
     * @param requestedPages 调用方希望的页数（null = 用默认）
     * @param requestedTimeoutMs 调用方希望的超时（null = 用默认）
     */
    fun vet(
        moduleBytes: Int,
        requestedPages: Int? = null,
        requestedTimeoutMs: Long? = null,
    ): Verdict {
        if (moduleBytes <= 0) return Verdict.Denied("模块为空")
        if (moduleBytes > MAX_MODULE_BYTES) {
            return Verdict.Denied("模块 $moduleBytes 字节超过上限 $MAX_MODULE_BYTES")
        }
        val pages = (requestedPages ?: PluginWasmSandbox.Limits().maxMemoryPages)
            .coerceIn(1, MAX_MEMORY_PAGES)
        val timeout = (requestedTimeoutMs ?: PluginWasmSandbox.Limits().timeoutMs)
            .coerceIn(1L, MAX_TIMEOUT_MS)
        return Verdict.Allowed(PluginWasmSandbox.Limits(maxMemoryPages = pages, timeoutMs = timeout))
    }

    /**
     * 按策略执行：先 vet 再跑，且**始终**用 [ALLOWED_IMPORTS]。
     *
     * 这是路由/加载器应当调用的唯一入口——它不接受调用方传 imports，避免"某处忘了限制"。
     */
    fun run(wasm: ByteArray, export: String, args: LongArray = LongArray(0)): PluginWasmSandbox.Outcome {
        val limits = when (val verdict = vet(wasm.size)) {
            is Verdict.Denied -> return PluginWasmSandbox.Outcome.Rejected(verdict.reason)
            is Verdict.Allowed -> verdict.limits
        }
        return PluginWasmSandbox.run(
            wasm = wasm,
            export = export,
            args = args,
            allowedImports = ALLOWED_IMPORTS,
            limits = limits,
        )
    }
}
