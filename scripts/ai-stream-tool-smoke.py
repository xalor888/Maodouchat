#!/usr/bin/env python3
"""
AI 流式与工具审批冒烟脚本（自包含、可重跑）。

本脚本把两轮 AI 化车道的传输层冒烟固化成一键重跑工具：
1. 在本机起一个最小 SSE 网关（随机端口，python3 标准库，无第三方依赖），
   按三种协议（Chat Completions / Anthropic Messages / OpenAI Responses）
   发真实形状的文本增量流与带 tool_calls 的流，分批吐字带间隔，
   并能制造负例（畸形行、中途断流、未知事件、空 delta、未知工具名）。
2. 生成一个临时 Kotlin 测试，驱动刚合入的客户端代码路径
   （OpenAiCompatChatClient 流式分支 + AgentChatStreamPolicy.shouldStream
   + LocalAiSseCodec + AgentSessionEngine 审批链），真实打 HTTP 到本地网关。
3. 跑 Gradle 执行该测试，读取结果，输出人类可读实测报告。
4. 结束后清理临时测试文件与网关监听。

它证明的是本地 SSE 网关的传输层冒烟，不能替代真实云网关与真机端到端验证。
真实云网关缺失时本脚本独立完成上述本地网关冒烟，不要求配置任何 key。
"""

import json
import os
import random
import socket
import subprocess
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TEST_DIR = os.path.join(
    REPO_ROOT, "domain", "messaging", "src", "test", "kotlin",
    "com", "maodouchat", "domain", "messaging",
)
TEST_CLASS = "AiStreamToolSmokeIT"
RESULTS_FILE = "/tmp/ai-stream-tool-smoke-results.txt"

ARGS_FRAGMENTS = ['{"chatId":', '"chat-1",', '"text":"hi"}']
ARGS_FULL = '{"chatId":"chat-1","text":"hi"}'


# ────────────────────────── SSE 网关 ──────────────────────────

def sse(handler, event, data):
    if event:
        handler.wfile.write(f"event: {event}\n".encode())
    handler.wfile.write(f"data: {json.dumps(data, ensure_ascii=False)}\n\n".encode())
    handler.wfile.flush()


def sleep_ms(ms):
    time.sleep(ms / 1000.0)


# —— 文本增量流 ——

def text_anthropic(handler, case="normal"):
    def ev(event, data):
        sse(handler, event, data)
    ev("message_start", {"type": "message_start", "message": {
        "id": "msg_txt", "type": "message", "role": "assistant",
        "content": [], "model": "smoke"}})
    sleep_ms(30)
    if case == "malformed":
        handler.wfile.write(b"data: {oops not json\n\n")
        handler.wfile.flush()
        sleep_ms(20)
        handler.wfile.write(b"data: [1,2]\n\n")
        handler.wfile.flush()
        sleep_ms(20)
    if case == "unknown":
        ev("something_unknown", {"type": "something_unknown", "payload": 1})
        sleep_ms(20)
    ev("content_block_start", {"type": "content_block_start", "index": 0,
                               "content_block": {"type": "text", "text": ""}})
    sleep_ms(30)
    chunks = ["你", "好"]
    for i, t in enumerate(chunks):
        if case == "empty" and i == 0:
            ev("content_block_delta", {"type": "content_block_delta", "index": 0,
                                       "delta": {"type": "text_delta", "text": ""}})
            sleep_ms(20)
        ev("content_block_delta", {"type": "content_block_delta", "index": 0,
                                   "delta": {"type": "text_delta", "text": t}})
        sleep_ms(40)
        if case == "unknown" and i == 0:
            ev("another_unknown", {"type": "another_unknown"})
            sleep_ms(20)
        if case == "empty" and i == 1:
            ev("content_block_delta", {"type": "content_block_delta", "index": 0,
                                       "delta": {"type": "text_delta", "text": ""}})
            sleep_ms(20)
        if case == "interrupt" and i == 1:
            return
    if case == "interrupt":
        return
    ev("content_block_stop", {"type": "content_block_stop", "index": 0})
    ev("message_delta", {"type": "message_delta",
                         "delta": {"stop_reason": "end_turn", "stop_sequence": None}})
    ev("message_stop", {"type": "message_stop"})


def text_responses(handler, case="normal"):
    def ev(event, data):
        sse(handler, event, data)
    ev("response.created", {"type": "response.created", "response": {
        "id": "resp_txt", "object": "response", "status": "in_progress", "output": []}})
    sleep_ms(30)
    if case == "malformed":
        handler.wfile.write(b"data: {oops\n\n")
        handler.wfile.flush()
        sleep_ms(20)
    for i, t in enumerate(["你", "好"]):
        if case == "empty" and i == 0:
            ev("response.output_text.delta", {"type": "response.output_text.delta",
                                              "item_id": "m1", "output_index": 0,
                                              "content_index": 0, "delta": ""})
            sleep_ms(20)
        ev("response.output_text.delta", {"type": "response.output_text.delta",
                                          "item_id": "m1", "output_index": 0,
                                          "content_index": 0, "delta": t})
        sleep_ms(40)
        if case == "unknown" and i == 0:
            ev("response.something_unknown", {"type": "response.something_unknown"})
            sleep_ms(20)
        if case == "empty" and i == 1:
            ev("response.output_text.delta", {"type": "response.output_text.delta",
                                              "item_id": "m1", "output_index": 0,
                                              "content_index": 0, "delta": ""})
            sleep_ms(20)
        if case == "interrupt" and i == 1:
            return
    if case == "interrupt":
        return
    ev("response.output_text.done", {"type": "response.output_text.done",
                                     "item_id": "m1", "output_index": 0,
                                     "content_index": 0, "text": "你好"})
    ev("response.completed", {"type": "response.completed", "response": {
        "id": "resp_txt", "object": "response", "status": "completed", "output": []}})


def text_chat(handler, case="normal"):
    base = {"id": "chatcmpl-txt", "object": "chat.completion.chunk",
            "created": 1, "model": "smoke"}
    def chunk(content):
        d = dict(base)
        d["choices"] = [{"index": 0, "delta": {"content": content}, "finish_reason": None}]
        return d
    if case == "malformed":
        handler.wfile.write(b"data: {oops\n\n")
        handler.wfile.flush()
        sleep_ms(20)
    for i, t in enumerate(["你", "好"]):
        if case == "empty" and i == 0:
            sse(handler, None, chunk(""))
            sleep_ms(20)
        sse(handler, None, chunk(t))
        sleep_ms(40)
        if case == "unknown" and i == 0:
            handler.wfile.write(b"data: {\"type\":\"unknown_event\"}\n\n")
            handler.wfile.flush()
            sleep_ms(20)
        if case == "empty" and i == 1:
            sse(handler, None, chunk(""))
            sleep_ms(20)
        if case == "interrupt" and i == 1:
            return
    if case == "interrupt":
        return
    sse(handler, None, {"id": "chatcmpl-txt", "object": "chat.completion.chunk",
                       "created": 1, "model": "smoke",
                       "choices": [{"index": 0, "delta": {}, "finish_reason": "stop"}]})
    handler.wfile.write(b"data: [DONE]\n\n")
    handler.wfile.flush()


# —— tool_calls 流 ——

def anthropic_tool(handler, case="normal"):
    def ev(event, data):
        sse(handler, event, data)
    ev("message_start", {"type": "message_start", "message": {
        "id": "msg_tool", "type": "message", "role": "assistant",
        "content": [], "model": "smoke"}})
    sleep_ms(30)
    tool_name = "nonexistent_tool" if case == "unknown_tool" else "send_text_message"
    ev("content_block_start", {"type": "content_block_start", "index": 0,
                               "content_block": {"type": "tool_use",
                                                 "id": "call_smoke",
                                                 "name": tool_name, "input": {}}})
    sleep_ms(30)
    if case == "empty_args":
        ev("content_block_stop", {"type": "content_block_stop", "index": 0})
        ev("message_delta", {"type": "message_delta",
                             "delta": {"stop_reason": "tool_use", "stop_sequence": None}})
        ev("message_stop", {"type": "message_stop"})
        return
    for frag in ARGS_FRAGMENTS:
        ev("content_block_delta", {"type": "content_block_delta", "index": 0,
                                   "delta": {"type": "input_json_delta", "partial_json": frag}})
        sleep_ms(40)
        if case == "malformed":
            handler.wfile.write(b"data: {oops not json\n\n")
            handler.wfile.flush()
            sleep_ms(20)
            handler.wfile.write(b"data: [1,2]\n\n")
            handler.wfile.flush()
            sleep_ms(20)
        if case == "interrupt":
            return
    if case == "interrupt":
        return
    ev("content_block_stop", {"type": "content_block_stop", "index": 0})
    ev("message_delta", {"type": "message_delta",
                         "delta": {"stop_reason": "tool_use", "stop_sequence": None}})
    ev("message_stop", {"type": "message_stop"})


def responses_tool(handler, case="normal"):
    def ev(event, data):
        sse(handler, event, data)
    ev("response.created", {"type": "response.created", "response": {
        "id": "resp_tool", "object": "response", "status": "in_progress", "output": []}})
    sleep_ms(30)
    tool_name = "nonexistent_tool" if case == "unknown_tool" else "send_text_message"
    ev("response.output_item.added", {"type": "response.output_item.added",
                                      "output_index": 0, "item": {
                                          "id": "fc_1", "type": "function_call",
                                          "status": "in_progress", "call_id": "call_smoke",
                                          "name": tool_name, "arguments": ""}})
    sleep_ms(30)
    if case == "empty_args":
        ev("response.output_item.done", {"type": "response.output_item.done",
                                         "output_index": 0, "item": {
                                             "id": "fc_1", "type": "function_call",
                                             "status": "completed", "call_id": "call_smoke",
                                             "name": tool_name, "arguments": ""}})
        ev("response.completed", {"type": "response.completed", "response": {
            "id": "resp_tool", "object": "response", "status": "completed", "output": []}})
        return
    for frag in ARGS_FRAGMENTS:
        ev("response.function_call_arguments.delta", {
            "type": "response.function_call_arguments.delta",
            "item_id": "fc_1", "output_index": 0, "delta": frag})
        sleep_ms(40)
        if case == "malformed":
            handler.wfile.write(b"data: {oops\n\n")
            handler.wfile.flush()
            sleep_ms(20)
        if case == "interrupt":
            return
    if case == "interrupt":
        return
    ev("response.function_call_arguments.done", {
        "type": "response.function_call_arguments.done",
        "item_id": "fc_1", "output_index": 0, "arguments": ARGS_FULL})
    ev("response.output_item.done", {"type": "response.output_item.done",
                                     "output_index": 0, "item": {
                                         "id": "fc_1", "type": "function_call",
                                         "status": "completed", "call_id": "call_smoke",
                                         "name": tool_name, "arguments": ARGS_FULL}})
    ev("response.completed", {"type": "response.completed", "response": {
        "id": "resp_tool", "object": "response", "status": "completed", "output": []}})


def chat_tool(handler, case="normal"):
    base = {"id": "chatcmpl-tool", "object": "chat.completion.chunk",
            "created": 1, "model": "smoke"}
    def chunk(tc=None, finish=None):
        d = dict(base)
        if tc is not None:
            d["choices"] = [{"index": 0, "delta": {"tool_calls": tc}, "finish_reason": finish}]
        elif finish is not None:
            d["choices"] = [{"index": 0, "delta": {}, "finish_reason": finish}]
        else:
            d["choices"] = [{"index": 0, "delta": {}, "finish_reason": None}]
        return d
    tool_name = "nonexistent_tool" if case == "unknown_tool" else "send_text_message"
    sse(handler, None, chunk([{"index": 0, "id": "call_smoke", "type": "function",
                              "function": {"name": tool_name, "arguments": ""}}]))
    sleep_ms(30)
    if case == "empty_args":
        sse(handler, None, chunk(None, "tool_calls"))
        handler.wfile.write(b"data: [DONE]\n\n")
        handler.wfile.flush()
        return
    for frag in ARGS_FRAGMENTS:
        sse(handler, None, chunk([{"index": 0, "function": {"arguments": frag}}]))
        sleep_ms(40)
        if case == "malformed":
            handler.wfile.write(b"data: {oops\n\n")
            handler.wfile.flush()
            sleep_ms(20)
        if case == "interrupt":
            return
    if case == "interrupt":
        return
    sse(handler, None, chunk(None, "tool_calls"))
    handler.wfile.write(b"data: [DONE]\n\n")
    handler.wfile.flush()


class SmokeGateway:
    """最小 SSE 网关，支持三种协议的文本流与 tool_calls 流及负例。"""

    def __init__(self, port, req_log_path):
        self.port = port
        self.req_log_path = req_log_path
        self._server = None
        self._thread = None

    def start(self):
        outer = self
        class Handler(BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"
            def log_message(self, *a):
                pass
            def _handle(self, fn):
                length = int(self.headers.get("Content-Length", 0))
                body = self.rfile.read(length).decode("utf-8", "replace") if length else ""
                with open(outer.req_log_path, "a") as f:
                    f.write(f"=== {self.command} {self.path}\n{body}\n")
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream")
                self.send_header("Cache-Control", "no-cache")
                self.send_header("Connection", "close")
                self.close_connection = True
                self.end_headers()
                fn(self)
                self.wfile.flush()
            def do_POST(self):
                path = self.path
                routes = {
                    # 文本流（正常 + 负例）
                    "/after/v1/messages": lambda h: text_anthropic(h, "normal"),
                    "/after/responses": lambda h: text_responses(h, "normal"),
                    "/after/chat/completions": lambda h: text_chat(h, "normal"),
                    "/case/text-malformed/v1/messages": lambda h: text_anthropic(h, "malformed"),
                    "/case/text-interrupt/v1/messages": lambda h: text_anthropic(h, "interrupt"),
                    "/case/text-unknown/v1/messages": lambda h: text_anthropic(h, "unknown"),
                    "/case/text-empty/v1/messages": lambda h: text_anthropic(h, "empty"),
                    "/case/text-malformed/responses": lambda h: text_responses(h, "malformed"),
                    "/case/text-interrupt/responses": lambda h: text_responses(h, "interrupt"),
                    "/case/text-malformed/chat/completions": lambda h: text_chat(h, "malformed"),
                    "/case/text-interrupt/chat/completions": lambda h: text_chat(h, "interrupt"),
                    # tool_calls 流（正常）
                    "/v1/messages": lambda h: anthropic_tool(h, "normal"),
                    "/responses": lambda h: responses_tool(h, "normal"),
                    "/chat/completions": lambda h: chat_tool(h, "normal"),
                    # tool_calls 负例
                    "/case/malformed/v1/messages": lambda h: anthropic_tool(h, "malformed"),
                    "/case/interrupt/v1/messages": lambda h: anthropic_tool(h, "interrupt"),
                    "/case/unknown/v1/messages": lambda h: anthropic_tool(h, "unknown_tool"),
                    "/case/empty/v1/messages": lambda h: anthropic_tool(h, "empty_args"),
                    "/case/malformed/responses": lambda h: responses_tool(h, "malformed"),
                    "/case/interrupt/responses": lambda h: responses_tool(h, "interrupt"),
                    "/case/malformed/chat/completions": lambda h: chat_tool(h, "malformed"),
                    "/case/interrupt/chat/completions": lambda h: chat_tool(h, "interrupt"),
                }
                if path in routes:
                    self._handle(routes[path])
                else:
                    self.send_response(404)
                    self.send_header("Connection", "close")
                    self.close_connection = True
                    self.end_headers()

        self._server = ThreadingHTTPServer(("127.0.0.1", self.port), Handler)
        self._thread = threading.Thread(target=self._server.serve_forever, daemon=True)
        self._thread.start()

    def stop(self):
        if self._server:
            self._server.shutdown()
            self._server.server_close()


def find_free_port():
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


# ────────────────────────── Kotlin 测试模板 ──────────────────────────

KOTLIN_TEMPLATE = r'''
package com.maodouchat.domain.messaging

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * AI 流式与工具审批冒烟（由 scripts/ai-stream-tool-smoke.py 生成，实测后自动删除）。
 * 驱动 OpenAiCompatChatClient 流式分支 + AgentChatStreamPolicy + LocalAiSseCodec
 * + AgentSessionEngine 审批链，真实打 HTTP 到本地 SSE 网关。
 */
class AiStreamToolSmokeIT {

    private val out = File(System.getenv("AI_SMOKE_RESULTS") ?: "/tmp/ai-stream-tool-smoke-results.txt")
    private val port = %PORT%
    private val base = "http://127.0.0.1:$port"
    private val expectedArgs = """{"chatId":"chat-1","text":"hi"}"""
    private val tools = listOf(
        mapOf<String, Any?>("type" to "function", "function" to mapOf("name" to "get_weather"))
    )

    private fun log(line: String) {
        out.appendText(line + "\n")
    }

    private fun provider(protocol: LocalAiProtocol, baseUrl: String) =
        LocalAiProvider(
            id = "p", name = "t", baseUrl = baseUrl, apiKey = "k",
            model = "m", protocol = protocol, timeoutSeconds = 10,
        )

    private data class Timing(
        val firstDeltaMs: Long, val totalMs: Long,
        val deltas: List<String>, val result: LocalAiCompletion,
    )

    private fun runStream(
        provider: LocalAiProvider,
        onDelta: (String) -> Unit,
    ): Timing {
        val start = System.nanoTime()
        val deltas = mutableListOf<String>()
        var firstDeltaMs = -1L
        val result = runBlocking {
            OpenAiCompatChatClient.complete(
                provider,
                listOf(AgentChatMessage(role = "user", content = "hi")),
                null,
                { d ->
                    if (firstDeltaMs < 0) firstDeltaMs = (System.nanoTime() - start) / 1_000_000
                    deltas += d
                },
                OkHttpClient(),
            )
        }
        val totalMs = (System.nanoTime() - start) / 1_000_000
        return Timing(firstDeltaMs, totalMs, deltas.toList(), result)
    }

    private fun runToolTurn(
        provider: LocalAiProvider,
        approvedCall: AgentToolCall?,
        approvalToken: AgentApprovalToken?,
        executeTool: suspend (String, String) -> String,
    ): Pair<List<AgentTurnEvent>, List<Pair<String, String>>> {
        val executed = mutableListOf<Pair<String, String>>()
        val engine = AgentSessionEngine(
            complete = { p, msgs, toolList, onDelta ->
                OpenAiCompatChatClient.complete(p, msgs, toolList, onDelta, OkHttpClient())
            },
            executeTool = { name, args ->
                executed += name to args
                "Queued $name"
            }
        )
        val events = runBlocking {
            engine.runTurn(provider, emptyList(), "发一句", null, approvedCall, approvalToken = approvalToken).toList()
        }
        return events to executed.toList()
    }

    private fun needsApproval(events: List<AgentTurnEvent>): PendingAgentApproval? =
        events.filterIsInstance<AgentTurnEvent.NeedsApproval>().firstOrNull()?.pending

    private fun check(name: String, cond: Boolean, detail: String, failures: MutableList<String>) {
        log("$name | $detail | pass=$cond")
        if (!cond) failures += "$name: $detail"
    }

    @Test
    fun `smoke streaming and tool approval`() {
        val failures = mutableListOf<String>()

        // —— 文本流：三种协议正常 ——
        for (protocol in listOf(
            LocalAiProtocol.ANTHROPIC_MESSAGES to "/after/v1/messages",
            LocalAiProtocol.OPENAI_RESPONSES to "/after/responses",
            LocalAiProtocol.OPENAI_CHAT_COMPLETIONS to "/after/chat/completions",
        )) {
            val (p, path) = protocol
            val t = runStream(provider(p, "$base$path"), { })
            check("${p.name}_text_deltas", t.deltas == listOf("你", "好"),
                "deltas=${t.deltas} firstDeltaMs=${t.firstDeltaMs} totalMs=${t.totalMs}", failures)
            check("${p.name}_text_result", t.result is LocalAiCompletion.Text &&
                (t.result as LocalAiCompletion.Text).content == "你好", "result=${t.result}", failures)
        }

        // —— 文本流负例 ——
        val tm = runStream(provider(LocalAiProtocol.ANTHROPIC_MESSAGES, "$base/case/text-malformed"), { })
        check("anthropic_text_malformed", tm.deltas == listOf("你", "好"), "deltas=${tm.deltas}", failures)
        val ti = runStream(provider(LocalAiProtocol.ANTHROPIC_MESSAGES, "$base/case/text-interrupt"), { })
        check("anthropic_text_interrupt", ti.result is LocalAiCompletion.Text, "result=${ti.result}", failures)
        val tu = runStream(provider(LocalAiProtocol.ANTHROPIC_MESSAGES, "$base/case/text-unknown"), { })
        check("anthropic_text_unknown", tu.deltas == listOf("你", "好"), "deltas=${tu.deltas}", failures)
        val te = runStream(provider(LocalAiProtocol.ANTHROPIC_MESSAGES, "$base/case/text-empty"), { })
        check("anthropic_text_empty_delta", te.deltas == listOf("你", "好"), "deltas=${te.deltas}", failures)

        // —— tool_calls + 审批：三种协议 ——
        for (protocol in listOf(
            LocalAiProtocol.ANTHROPIC_MESSAGES to "/v1/messages",
            LocalAiProtocol.OPENAI_RESPONSES to "/responses",
            LocalAiProtocol.OPENAI_CHAT_COMPLETIONS to "/chat/completions",
        )) {
            val (p, path) = protocol
            val provider = provider(p, base)
            // 第一轮：NeedsApproval，工具零执行
            val (events1, exec1) = runToolTurn(provider, null, null,
                executeTool = { _, _ -> error("must not execute before approval") })
            val pending = needsApproval(events1)
            check("${p.name}_needs_approval", pending != null, "events=${events1.map { it::class.simpleName }}", failures)
            if (pending == null) continue
            check("${p.name}_no_exec_before_approval", exec1.isEmpty(), "executed=${exec1}", failures)
            check("${p.name}_tool_name", pending.call.name == "send_text_message", "name=${pending.call.name}", failures)
            check("${p.name}_args_assembled", pending.call.argumentsJson == expectedArgs,
                "args=${pending.call.argumentsJson}", failures)
            check("${p.name}_has_token", pending.token != null, "token=${pending.token}", failures)
            // 第二轮：approve → 执行一次，参数正确，最终文本
            val afterProvider = provider(p, "$base/after")
            val (events2, exec2) = runToolTurn(afterProvider, pending.call, pending.token,
                executeTool = { name, args -> "Queued $name" })
            check("${p.name}_approve_executes", exec2.size == 1, "executed=${exec2}", failures)
            check("${p.name}_approve_args", exec2.firstOrNull()?.second == expectedArgs,
                "args=${exec2.firstOrNull()?.second}", failures)
            check("${p.name}_approve_tool_finished",
                events2.any { it is AgentTurnEvent.ToolFinished }, "events=${events2.map { it::class.simpleName }}", failures)
            check("${p.name}_approve_final_text",
                events2.filterIsInstance<AgentTurnEvent.AssistantFinal>().isNotEmpty(), "events=${events2.map { it::class.simpleName }}", failures)
        }

        // —— reject 流程 ——
        val rejProvider = provider(LocalAiProtocol.ANTHROPIC_MESSAGES, base)
        val (rj1, rjExec1) = runToolTurn(rejProvider, null, null, executeTool = { _, _ -> error("must not execute") })
        val rejPending = needsApproval(rj1)
        check("anthropic_reject_needs_approval", rejPending != null, "events=${rj1.map { it::class.simpleName }}", failures)
        if (rejPending != null) {
            val (rj2, rjExec2) = runToolTurn(rejProvider, rejPending.call, null,
                executeTool = { _, _ -> error("must not execute on reject") })
            check("anthropic_reject_no_exec", rjExec2.isEmpty(), "executed=${rjExec2}", failures)
            check("anthropic_reject_failed", rj2.any { it is AgentTurnEvent.Failed },
                "events=${rj2.map { it::class.simpleName }}", failures)
        }

        // —— tool_calls 负例 ——
        val malProvider = provider(LocalAiProtocol.ANTHROPIC_MESSAGES, "$base/case/malformed")
        val (rm, rmExec) = runToolTurn(malProvider, null, null, executeTool = { _, _ -> error("must not execute") })
        val mp = needsApproval(rm)
        check("anthropic_malformed_no_exception", mp != null, "events=${rm.map { it::class.simpleName }}", failures)
        check("anthropic_malformed_args", mp?.call?.argumentsJson == expectedArgs, "args=${mp?.call?.argumentsJson}", failures)

        val intProvider = provider(LocalAiProtocol.ANTHROPIC_MESSAGES, "$base/case/interrupt")
        val (ri, _) = runToolTurn(intProvider, null, null, executeTool = { _, _ -> error("must not execute") })
        check("anthropic_interrupt_no_exception", ri.isNotEmpty(), "events=${ri.map { it::class.simpleName }}", failures)

        val unkProvider = provider(LocalAiProtocol.ANTHROPIC_MESSAGES, "$base/case/unknown")
        val (ru, _) = runToolTurn(unkProvider, null, null, executeTool = { _, _ -> "ok" })
        check("anthropic_unknown_tool_handled", ru.isNotEmpty(), "events=${ru.map { it::class.simpleName }}", failures)

        val empProvider = provider(LocalAiProtocol.ANTHROPIC_MESSAGES, "$base/case/empty")
        val (re, _) = runToolTurn(empProvider, null, null, executeTool = { _, _ -> error("must not execute") })
        val ep = needsApproval(re)
        check("anthropic_empty_args_no_exception", ep != null, "events=${re.map { it::class.simpleName }}", failures)

        val rmr = runToolTurn(provider(LocalAiProtocol.OPENAI_RESPONSES, "$base/case/malformed"), null, null,
            executeTool = { _, _ -> error("must not execute") })
        val mpr = needsApproval(rmr.first)
        check("responses_malformed_args", mpr?.call?.argumentsJson == expectedArgs, "args=${mpr?.call?.argumentsJson}", failures)
        val rit = runToolTurn(provider(LocalAiProtocol.OPENAI_RESPONSES, "$base/case/interrupt"), null, null,
            executeTool = { _, _ -> error("must not execute") })
        check("responses_interrupt_no_exception", rit.first.isNotEmpty(), "events=${rit.first.map { it::class.simpleName }}", failures)

        val rmc = runToolTurn(provider(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, "$base/case/malformed"), null, null,
            executeTool = { _, _ -> error("must not execute") })
        val mpc = needsApproval(rmc.first)
        check("chat_malformed_args", mpc?.call?.argumentsJson == expectedArgs, "args=${mpc?.call?.argumentsJson}", failures)
        val ric = runToolTurn(provider(LocalAiProtocol.OPENAI_CHAT_COMPLETIONS, "$base/case/interrupt"), null, null,
            executeTool = { _, _ -> error("must not execute") })
        check("chat_interrupt_no_exception", ric.first.isNotEmpty(), "events=${ric.first.map { it::class.simpleName }}", failures)

        assertTrue(failures.isEmpty(), "冒烟失败: $failures")
    }
}
'''


def write_kotlin_test(port):
    content = KOTLIN_TEMPLATE.replace("%PORT%", str(port))
    path = os.path.join(TEST_DIR, f"{TEST_CLASS}.kt")
    with open(path, "w") as f:
        f.write(content)
    return path


def remove_kotlin_test():
    path = os.path.join(TEST_DIR, f"{TEST_CLASS}.kt")
    try:
        os.remove(path)
    except FileNotFoundError:
        pass


# ────────────────────────── 主流程 ──────────────────────────

def main():
    port = find_free_port()
    req_log = "/tmp/ai-stream-tool-smoke-requests.log"
    for p in (RESULTS_FILE, req_log):
        try:
            os.remove(p)
        except FileNotFoundError:
            pass

    print(f"[smoke] 本地 SSE 网关端口: {port}")
    gateway = SmokeGateway(port, req_log)
    gateway.start()
    time.sleep(0.3)

    test_file = None
    try:
        test_file = write_kotlin_test(port)
        print(f"[smoke] 生成临时测试: {test_file}")
        env = dict(os.environ)
        env["AI_SMOKE_RESULTS"] = RESULTS_FILE
        cmd = [
            os.path.join(REPO_ROOT, "gradlew"),
            "-p", "domain/messaging", "test",
            f"--tests", f"com.maodouchat.domain.messaging.{TEST_CLASS}",
            "--max-workers=2", "--console=plain",
        ]
        print(f"[smoke] 运行: {' '.join(cmd)}")
        proc = subprocess.run(cmd, cwd=REPO_ROOT, env=env,
                              capture_output=True, text=True, timeout=300)
        if proc.returncode != 0:
            print("[smoke] Gradle 输出（尾部）：")
            print(proc.stdout[-2000:] if proc.stdout else "")
            print(proc.stderr[-2000:] if proc.stderr else "")

        # 读取结果
        passed = failed = 0
        print("\n" + "=" * 70)
        print("AI 流式与工具审批冒烟实测报告")
        print("=" * 70)
        if os.path.exists(RESULTS_FILE):
            with open(RESULTS_FILE) as f:
                for line in f:
                    line = line.rstrip()
                    if not line:
                        continue
                    print(line)
                    if "| pass=true" in line:
                        passed += 1
                    elif "| pass=false" in line:
                        failed += 1
        else:
            print("[错误] 未找到测试结果文件，测试可能未执行")
            failed += 1

        # 检查请求体 stream:true
        print("\n" + "-" * 70)
        print("请求体 stream:true 检查（网关抓包）")
        print("-" * 70)
        stream_true_count = 0
        if os.path.exists(req_log):
            with open(req_log) as f:
                content = f.read()
            for marker in ('=== POST /v1/messages', '=== POST /responses', '=== POST /chat/completions'):
                idx = 0
                while True:
                    pos = content.find(marker, idx)
                    if pos == -1:
                        break
                    end = content.find("\n=== ", pos + len(marker))
                    if end == -1:
                        end = len(content)
                    body = content[pos + len(marker):end]
                    has_stream = '"stream":true' in body
                    has_tools = '"tools"' in body
                    if has_stream and has_tools:
                        stream_true_count += 1
                    idx = end
        if stream_true_count > 0:
            print(f"带工具且 stream:true 的请求数: {stream_true_count} ✓")
        else:
            print("未在请求体中发现 stream:true ✗")
            failed += 1

        print("\n" + "=" * 70)
        print(f"通过 {passed} 项，失败 {failed} 项")
        print("=" * 70)
        if failed > 0:
            print("[smoke] 结果: FAIL")
            return 1
        print("[smoke] 结果: PASS")
        return 0
    finally:
        if test_file:
            remove_kotlin_test()
        gateway.stop()
        for p in (RESULTS_FILE, req_log):
            try:
                os.remove(p)
            except FileNotFoundError:
                pass
        print("[smoke] 已清理临时文件与网关监听")


if __name__ == "__main__":
    sys.exit(main())
