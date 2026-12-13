package com.maodouchat.perf

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

/**
 * 设备侧渲染基线报告：追加 TSV 到 App 外部文件目录，由 `scripts/measure-render.sh` 拉取。
 *
 * 行格式：`metric<TAB>value<TAB>unit<TAB>method<TAB>note`。
 */
internal object DeviceRenderReport {

    private val lock = Any()

    fun file(): File {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        return File(dir, "device-baseline.tsv")
    }

    fun record(metric: String, value: Any, unit: String, method: String, note: String = "") {
        synchronized(lock) {
            val target = file()
            target.parentFile?.mkdirs()
            if (!target.exists()) {
                target.writeText("metric\tvalue\tunit\tmethod\tnote\n")
            }
            target.appendText("$metric\t$value\t$unit\t$method\t$note\n")
            println("RENDER_TSV\t$metric\t$value\t$unit\t$method\t$note")
        }
    }
}
