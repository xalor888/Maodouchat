package com.maodouchat.server.plugins.wasm

import com.dylibso.chicory.runtime.HostFunction
import com.dylibso.chicory.runtime.Instance
import com.dylibso.chicory.wasm.Parser

/**
 * 插件 WASM 沙箱（把 `docs/plugin-wasm-sandbox-design.md` 的设计落成可执行代码）。
 *
 * ## 为什么用纯 JVM 运行时
 * Wasmtime / WAMR 都要引入**平台原生库**，与「自包含单产物」的目标冲突（jpackage app-image 里
 * 还得为每个平台带 `.so/.dylib`）。Chicory 是纯 JVM 解释执行、零 JNI，代价是慢一些——
 * 对"插件做点纯计算/过滤"这种负载完全够用。
 *
 * ## 三条安全边界（缺一不可）
 * 1. **导入白名单**：模块声明的每个 import 都必须命中调用方给的允许集合，否则**拒绝实例化**。
 *    这一条是根本——一个被放行的 host function 就等于把 JVM 的能力借给了不受信任的 Wasm。
 * 2. **内存页上限**：模块声明的初始内存页超过上限即拒绝，避免一次实例化就吃掉几百 MB。
 * 3. **墙钟超时**：调用放到单线程执行器上跑，超时则中断。Wasm 的循环没有天然的退出点，
 *    没有这一条，一段 `loop br 0` 能把事件循环钉死。
 *
 * ## 明确不做
 * 不提供文件、网络、系统时间的 host function。插件拿到的是**纯计算**能力；
 * 需要 I/O 时必须由宿主在自己的边界内完成（这也是设计稿里"声明式优先"的延续）。
 */
object PluginWasmSandbox {

    /** 单次执行的上限。默认值偏保守：插件应当做小计算，而不是跑训练任务。 */
    data class Limits(
        val maxMemoryPages: Int = 256,      // 256 * 64KiB = 16MiB
        val timeoutMs: Long = 50L,
    )

    sealed interface Outcome {
        /** 执行成功，返回 Wasm 的 i64 结果（i32 亦按 i64 返回，由调用方截断）。 */
        data class Ok(val results: LongArray) : Outcome

        /** 在**实例化之前**就被安全策略拒绝。 */
        data class Rejected(val reason: String) : Outcome

        /** 实例化或执行阶段失败（含超时）。 */
        data class Failed(val reason: String) : Outcome
    }

    /**
     * 在沙箱里调用一个导出函数。
     *
     * @param wasm 模块字节
     * @param export 导出函数名
     * @param args 参数（Wasm 侧一律按 i32/i64 传）
     * @param allowedImports 形如 `"env.now"` 的 `命名空间.名字` 允许清单；默认空 = 任何导入都拒
     */
    fun run(
        wasm: ByteArray,
        export: String,
        args: LongArray = LongArray(0),
        allowedImports: Set<String> = emptySet(),
        limits: Limits = Limits(),
    ): Outcome {
        val module = try {
            Parser.parse(wasm)
        } catch (e: Exception) {
            return Outcome.Rejected("wasm 模块无法解析：${e.javaClass.simpleName}")
        }

        // ① 导入白名单
        val importSection = module.importSection()
        val declared = ArrayList<String>(importSection.importCount())
        for (i in 0 until importSection.importCount()) {
            val imp = importSection.getImport(i)
            declared += "${imp.module()}.${imp.name()}"
        }
        val unexpected = declared.filter { it !in allowedImports }
        if (unexpected.isNotEmpty()) {
            return Outcome.Rejected("模块请求了未授权的导入：${unexpected.sorted().joinToString(",")}")
        }

        // ② 内存页上限（模块声明的初始页）
        val memorySection = module.memorySection()
        if (memorySection.isPresent && memorySection.get().memoryCount() > 0) {
            val pages = memorySection.get().getMemory(0).limits().initialPages()
            if (pages > limits.maxMemoryPages) {
                return Outcome.Rejected("模块初始内存 ${pages} 页超过上限 ${limits.maxMemoryPages} 页")
            }
        }

        // ③ 实例化（不注册任何 host function：上面已保证 declared ⊆ allowed，而 allowed 默认空）
        //
        // **内存上限在这一步再钉一次**：上面那条只校验了模块**声明**的初始页数，
        // 而 Wasm 可以在运行时 `memory.grow` —— 声明 1 页、声明上限很大的模块理论上能把宿主吃满。
        // `withMemoryLimits(MemoryLimits(initial, max))` 把**上限**改成我们的策略值。
        //
        // ⚠️ 诚实标注：我**没能**构造出一条能区分"有这道上限 / 没这道上限"的单测——
        // 手写 wasm（`memory 1 200` + `i32.const 100` + `memory.grow`）在两种情况下都返回 -1，
        // 变异检查（临时删掉 withMemoryLimits）未让用例变红。因此这道上限属于
        // **未经测试验证的纵深防御**：它只会收紧、不会放宽，但"它确实拦住了某个模块"目前无证据。
        val declaredInitial = if (memorySection.isPresent && memorySection.get().memoryCount() > 0) {
            memorySection.get().getMemory(0).limits().initialPages()
        } else {
            0
        }
        val instance = try {
            Instance.builder(module)
                .withMemoryLimits(
                    com.dylibso.chicory.wasm.types.MemoryLimits(declaredInitial, limits.maxMemoryPages),
                )
                .build()
        } catch (e: Exception) {
            return Outcome.Failed("实例化失败：${e.javaClass.simpleName}")
        }

        val function = try {
            instance.export(export)
        } catch (e: Exception) {
            return Outcome.Failed("找不到导出函数 $export")
        }

        val executor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "plugin-wasm").apply { isDaemon = true }
        }
        return try {
            val future = executor.submit<LongArray> { function.apply(*args) }
            Outcome.Ok(future.get(limits.timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS))
        } catch (e: java.util.concurrent.TimeoutException) {
            Outcome.Failed("执行超时（>${limits.timeoutMs}ms）")
        } catch (e: java.util.concurrent.ExecutionException) {
            Outcome.Failed("执行抛错：${e.cause?.javaClass?.simpleName ?: "unknown"}")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            Outcome.Failed("执行被中断")
        } finally {
            executor.shutdownNow()
        }
    }

    /** 供测试/诊断：模块声明的导入清单。 */
    fun declaredImports(wasm: ByteArray): List<String> {
        val module = Parser.parse(wasm)
        val section = module.importSection()
        return (0 until section.importCount()).map { "${section.getImport(it).module()}.${section.getImport(it).name()}" }
    }

    /** 供测试/诊断：模块导出的函数名。 */
    fun exportedFunctions(wasm: ByteArray): List<String> {
        val module = Parser.parse(wasm)
        val section = module.exportSection()
        return (0 until section.exportCount()).map { section.getExport(it).name() }
    }
}
