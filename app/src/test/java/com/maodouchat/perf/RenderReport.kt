package com.maodouchat.perf

import java.io.File

/**
 * 渲染基线报告收集器：把每个测量项写成一行 TSV，供 `scripts/measure-render.sh` 汇总。
 *
 * 输出路径优先取环境变量 `MAODOU_RENDER_REPORT`，否则写到 `app/build/reports/render/jvm-baseline.tsv`。
 * 行格式：`metric<TAB>value<TAB>unit<TAB>method<TAB>note`。
 */
internal object RenderReport {

    private val rows = java.util.Collections.synchronizedList(mutableListOf<List<String>>())

    fun record(metric: String, value: Any, unit: String, method: String, note: String = "") {
        rows += listOf(metric, value.toString(), unit, method, note)
        println("RENDER_TSV\t$metric\t$value\t$unit\t$method\t$note")
    }

    fun flush() {
        val target = System.getenv("MAODOU_RENDER_REPORT")?.let(::File)
            ?: File(System.getProperty("user.dir"), "build/reports/render/jvm-baseline.tsv")
        target.parentFile?.mkdirs()
        val header = "metric\tvalue\tunit\tmethod\tnote"
        // 多个测试类共用一份报告：按 metric 合并，后写的覆盖同名前值。
        val merged = LinkedHashMap<String, String>()
        if (target.exists()) {
            target.readLines().drop(1).filter { it.isNotBlank() }.forEach { merged[it.substringBefore('\t')] = it }
        }
        rows.forEach { merged[it[0]] = it.joinToString("\t") }
        target.writeText((listOf(header) + merged.values).joinToString("\n") + "\n")
        println("RENDER_REPORT_PATH\t${target.absolutePath}")
    }
}
