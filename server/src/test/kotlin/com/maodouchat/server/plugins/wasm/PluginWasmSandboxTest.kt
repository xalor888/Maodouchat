package com.maodouchat.server.plugins.wasm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 插件 WASM 沙箱的三条边界。
 *
 * 用**手写的最小 wasm 二进制**而不是引入 wabt/wat2wasm：测试不该额外依赖一条工具链，
 * 而且这些模块只有 40 来字节，逐字节写出来反而让"被测的到底是什么"一目了然。
 */
class PluginWasmSandboxTest {

    /** (module (func (export "add") (param i32 i32) (result i32) local.get 0 local.get 1 i32.add)) */
    private val addModule: ByteArray = byteArrayOf(
        0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00,
        0x01, 0x07, 0x01, 0x60, 0x02, 0x7F, 0x7F, 0x01, 0x7F,
        0x03, 0x02, 0x01, 0x00,
        0x07, 0x07, 0x01, 0x03, 0x61, 0x64, 0x64, 0x00, 0x00,
        0x0A, 0x09, 0x01, 0x07, 0x00, 0x20, 0x00, 0x20, 0x01, 0x6A, 0x0B,
    )

    /** (module (import "env" "boom" (func)) (func (export "noop"))) —— 请求一个未授权的导入 */
    private val importingModule: ByteArray = byteArrayOf(
        0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00,
        0x01, 0x04, 0x01, 0x60, 0x00, 0x00,
        0x02, 0x0C, 0x01, 0x03, 0x65, 0x6E, 0x76, 0x04, 0x62, 0x6F, 0x6F, 0x6D, 0x00, 0x00,
        0x03, 0x02, 0x01, 0x00,
        0x07, 0x08, 0x01, 0x04, 0x6E, 0x6F, 0x6F, 0x70, 0x00, 0x01,
        0x0A, 0x04, 0x01, 0x02, 0x00, 0x0B,
    )

    /** (module (func (export "spin") (loop br 0))) —— 死循环，用来验超时边界 */
    private val spinningModule: ByteArray = byteArrayOf(
        0x00, 0x61, 0x73, 0x6D, 0x01, 0x00, 0x00, 0x00,
        0x01, 0x04, 0x01, 0x60, 0x00, 0x00,
        0x03, 0x02, 0x01, 0x00,
        0x07, 0x08, 0x01, 0x04, 0x73, 0x70, 0x69, 0x6E, 0x00, 0x00,
        0x0A, 0x09, 0x01, 0x07, 0x00, 0x03, 0x40, 0x0C, 0x00, 0x0B, 0x0B,
    )

    @Test
    fun `exports are discoverable before running anything`() {
        assertEquals(listOf("add"), PluginWasmSandbox.exportedFunctions(addModule))
        assertEquals(emptyList(), PluginWasmSandbox.declaredImports(addModule))
        assertEquals(listOf("env.boom"), PluginWasmSandbox.declaredImports(importingModule))
    }

    @Test
    fun `pure computation runs and returns the wasm result`() {
        val outcome = PluginWasmSandbox.run(addModule, "add", longArrayOf(3L, 4L))
        assertTrue(outcome is PluginWasmSandbox.Outcome.Ok, "应成功：$outcome")
        assertEquals(7L, (outcome as PluginWasmSandbox.Outcome.Ok).results[0])
    }

    @Test
    fun `module requesting an unauthorized import is rejected before instantiation`() {
        val outcome = PluginWasmSandbox.run(importingModule, "noop")
        assertTrue(outcome is PluginWasmSandbox.Outcome.Rejected, "未授权导入必须在实例化前被拒：$outcome")
        assertTrue(
            (outcome as PluginWasmSandbox.Outcome.Rejected).reason.contains("env.boom"),
            "拒绝原因要指名道姓写出是哪个导入：${outcome.reason}",
        )
    }

    @Test
    fun `infinite loop is cut off by the wall clock budget`() {
        val outcome = PluginWasmSandbox.run(
            spinningModule,
            "spin",
            limits = PluginWasmSandbox.Limits(timeoutMs = 60L),
        )
        assertTrue(outcome is PluginWasmSandbox.Outcome.Failed, "死循环必须被超时切断：$outcome")
        assertTrue(
            (outcome as PluginWasmSandbox.Outcome.Failed).reason.contains("超时"),
            "失败原因应说明是超时：${outcome.reason}",
        )
    }

    @Test
    fun `module without a memory section is not blocked by the page cap`() {
        val outcome = PluginWasmSandbox.run(addModule, "add", longArrayOf(1L, 1L), limits = PluginWasmSandbox.Limits(maxMemoryPages = 0))
        assertTrue(outcome is PluginWasmSandbox.Outcome.Ok, "无内存段的模块不应被内存上限拦下：$outcome")
    }

    @Test
    fun `malformed bytes are rejected instead of throwing`() {
        val outcome = PluginWasmSandbox.run(byteArrayOf(1, 2, 3, 4), "add")
        assertTrue(outcome is PluginWasmSandbox.Outcome.Rejected, "垃圾字节应被拒：$outcome")
    }

    @Test
    fun `missing export is a clean failure`() {
        val outcome = PluginWasmSandbox.run(addModule, "nope")
        assertTrue(outcome is PluginWasmSandbox.Outcome.Failed, "找不到导出应是 Failed：$outcome")
    }

    /**
     * 超时之后**那条 Wasm 线程真的死了吗**？
     *
     * 只断言"调用方拿到超时"是不够的：如果死循环线程还在烧 CPU，沙箱就成了"看着安全、
     * 实际上每次攻击都留下一个占满核心的僵尸线程"。这里在超时返回后轮询线程状态。
     */
    @Test
    fun `the spinning vm thread is actually stopped after a timeout`() {
        PluginWasmSandbox.run(spinningModule, "spin", limits = PluginWasmSandbox.Limits(timeoutMs = 60L))
        var alive = true
        repeat(40) {
            alive = Thread.getAllStackTraces().keys.any { t -> t.name == "plugin-wasm" && t.isAlive }
            if (!alive) return@repeat
            Thread.sleep(50)
        }
        assertTrue(!alive, "超时后 Wasm 线程必须已结束（否则每次超时都泄漏一个占满 CPU 的线程）")
    }

    // ---------- 策略层：把"安全参数"从可选入参变成不可绕过的上限 ----------

    @Test
    fun `policy clamps caller-supplied limits instead of trusting them`() {
        val verdict = PluginWasmPolicy.vet(
            moduleBytes = 1024,
            requestedPages = 999_999,
            requestedTimeoutMs = 999_999L,
        )
        assertTrue(verdict is PluginWasmPolicy.Verdict.Allowed, "应放行并夹紧：$verdict")
        val limits = (verdict as PluginWasmPolicy.Verdict.Allowed).limits
        assertEquals(PluginWasmPolicy.MAX_MEMORY_PAGES, limits.maxMemoryPages, "页数必须被夹到上限")
        assertEquals(PluginWasmPolicy.MAX_TIMEOUT_MS, limits.timeoutMs, "超时必须被夹到上限")
    }

    @Test
    fun `policy rejects an oversized module`() {
        val verdict = PluginWasmPolicy.vet(moduleBytes = PluginWasmPolicy.MAX_MODULE_BYTES + 1)
        assertTrue(verdict is PluginWasmPolicy.Verdict.Denied, "超大模块必须拒绝：$verdict")
        val empty = PluginWasmPolicy.vet(moduleBytes = 0)
        assertTrue(empty is PluginWasmPolicy.Verdict.Denied, "空模块必须拒绝：$empty")
    }

    @Test
    fun `policy entry point always runs with no host imports`() {
        // 策略入口不接受调用方传 imports，所以"忘了限制"这件事在类型上就不可能发生。
        val ok = PluginWasmPolicy.run(addModule, "add", longArrayOf(20L, 22L))
        assertTrue(ok is PluginWasmSandbox.Outcome.Ok, "纯计算应通过：$ok")
        assertEquals(42L, (ok as PluginWasmSandbox.Outcome.Ok).results[0])

        val denied = PluginWasmPolicy.run(importingModule, "noop")
        assertTrue(denied is PluginWasmSandbox.Outcome.Rejected, "策略入口下导入一律被拒：$denied")
    }
}
