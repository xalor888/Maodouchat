package com.maodouchat.domain.messaging

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * stdio 传输：拉起一个本地 MCP server 子进程，按行写 JSON-RPC、读一行响应。
 *
 * MCP 的 stdio 帧格式是「一行一条 JSON 消息」（不嵌 Content-Length 头），
 * 所以这里用行缓冲而不是 HTTP 式帧。调用方负责 [close]，否则子进程会滞留。
 */
class McpStdioTransport(
    command: List<String>,
    workingDir: File? = null,
    environment: Map<String, String> = emptyMap()
) : McpTransport, AutoCloseable {

    private val process: Process = ProcessBuilder(command)
        .redirectErrorStream(false)
        .apply {
            workingDir?.let { directory(it) }
            environment().putAll(environment)
        }
        .start()

    private val writer: BufferedWriter =
        BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8))
    private val reader: BufferedReader =
        BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8))

    override suspend fun exchange(requestJson: String): String = withContext(Dispatchers.IO) {
        writer.write(requestJson.replace("\n", " "))
        writer.write("\n")
        writer.flush()
        val line = reader.readLine() ?: error("MCP server 关闭了 stdout")
        line
    }

    val isAlive: Boolean
        get() = process.isAlive

    override fun close() {
        runCatching { writer.close() }
        runCatching { reader.close() }
        if (process.isAlive) {
            process.destroy()
            if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
        }
    }
}
