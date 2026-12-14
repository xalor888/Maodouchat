# AI 最终回答流式（第 26 轮方案已否决，第 27 轮改为真流式）

第 21 轮已有 `AgentStreamingBuffer`、32ms 帧节流与 UI 的 `State<String>` 细粒度订阅，但
生产路径长期收不到一个 `AgentTurnEvent.TextDelta`。第 26 轮第一次接上增量，方案是
「每轮仍带工具整段请求一次，模型返回文本后再发一次不带工具的 SSE 请求」。主 bot 复核
否决了这个方案；第 27 轮撤销双请求，从两条根因入手修成一次提问一次调用。

## 1. 第 26 轮方案（已否决）

保留在历史里，便于以后不要重新走这条路：

- `runTurn(..., streamFinalAnswer)` 对所有候选轮传完整工具表、`onDelta = null`，整段返回。
- 模型返回整段文本后，再 `complete(provider, working, null, onDelta)` 发**第二次**请求拿 SSE；
  流成功就用第二次采样的内容作为终稿，流失败才回落到第一次的 draft。
- 否决原因：
  1. 每个回答多一次模型请求：token 计费/配额翻倍，首段整段等待 + 第二段流式的延迟也翻倍。
  2. 答案可能变：两次请求对同一 `working` 上下文独立采样，第二次回答未必等于第一次，
     temperature > 0 时等于用「另一份回答」替换用户已经看到的草稿。
  3. 它绕过了根因：真正的问题在 SSE 解析与读取方式，不在「工具轮必须整段」。

第 26 轮的 commit `404cac1e7` 保留在历史里；PR #2481 继续 OPEN，第 27 轮在其上修。

## 2. 两条根因

### 2.1 整段读取 body

`OpenAiCompatChatClient.complete` 流式分支原来先 `val payload = response.body?.string().orEmpty()`，
把整个响应读完再交给 `parseSseChat` 按行切。这样即使请求开了 `stream=true`，也要等全部
token 结束才出字，流式只是「看起来开了」。

### 2.2 SSE 解析器不认 tool_calls

`LocalAiSseCodec` 只解析 `choices[0].delta.content` / `reasoning_content`，不解析
`choices[0].delta.tool_calls[]`。带工具的轮次一旦开流，工具调用会丢；第 26 轮因此
保留 `tools.isNullOrEmpty()` 互斥，工具轮只能整段。

## 3. 第 27 轮实现

### 3.1 逐行读 SSE

- 流式分支改为逐行 `response.body!!.source().readUtf8Line()`；每读到一行 `data:` 就交给
  同一个累加器 `acceptLine`，`onDelta` 在首段到达时立刻回调。`withContext(Dispatchers.IO)`
  已包住阻塞读行，取消检查每行一次（`currentCoroutineContext().ensureActive()`）。
- 非流式分支（含 provider 关闭流、Responses/Anthropic 带工具轮）保持 `body.string()` 整段解析。
- `parseSseChat(payload, onDelta)` 保留给测试与非流式回落；它只是把完整 payload 按行喂给
  同一个 `SseChatAccumulator`，与逐行入口共用解析逻辑，不复制第二份。
- 网关无视 `stream=true` 返回整段 JSON 时，累加器得到空流错误，再按原协议解析已读到的
  raw 文本（保持原有整段回落，不把可用答案变成失败）。

### 3.2 认识 tool_calls

- `delta.tool_calls[]` 按 `index` 归并：`id` / `function.name` 首次出现后保留，
  `function.arguments` 是逐段拼接的字符串（不覆盖）。
- 流结束若存在 tool_calls，返回 `LocalAiCompletion.Tools(calls, content)`；`content` 是本
  条流里已经收到的文本（可能为空）。
- 文本与 tool_calls 混发时：文本增量照常转发；tool_calls 在结束时交给 engine。
- 纯 tool_calls 无 content：返回 `Tools`，`content = ""`，不触发任何文本增量。
- `AgentChatStreamPolicy` 去掉 `tools.isNullOrEmpty()` 互斥：端点开流 + 有 onDelta 即允许；
  Chat Completions 带工具也开流（解析器已支持），Responses/Anthropic 的流形状仍不支持
  tool_calls，带工具时回落整段（见第 5 节）。

### 3.3 撤销双请求

- 删除 `streamFinalContent` 与 `runTurn(streamFinalAnswer)` 参数。
- 恢复 `complete(provider, working, tools, onDelta)`：每轮都带完整工具表，同时给增量回调；
  `shouldStream` 决定能否开流。一次用户提问 = 一次 `modelComplete`（含多轮工具时每轮一次，
  但不再有「同一轮模型回答再补一次请求」）。
- 增量转发走无界 `Channel` + 收集协程：模型调用在当前 turn 协程里，先把 `TextDelta` 送进
  通道、再由收集协程 `send` 给 UI；读循环阻塞不会堵住增量上屏，同时保持 `approvePending` /
  `send` 在测试调度器下同步收尾的既有语义（不额外开独立 IO 协程抢跑）。
- provider 不支持流（`provider.stream == false`）时行为与以前一致：整段返回、无 delta。
- 中间轮（`LocalAiCompletion.Tools`）不把 `content` 当 `AssistantFinal` 发给 UI，只把
  assistant + tool 消息加进 `working`，保持现有审批/未知工具/rewrite_text 语义。
- 保留第 26 轮的好改动：`MaodouAgentService` 每个 turn 开头清空 streamingBuffer；
  失败时沿用已有 partial 文本落盘；取消上抛不吞。

## 4. 可见行为

- 纯文本回答：首轮带工具，但已流式；首段到达即出字，不再等整段。
- 工具链：每轮（含候选工具轮）都是一次带工具的请求；模型吐文本时增量上屏，吐 tool_calls
  时结束时交给 engine 执行。最终回答不再有第二次请求。
- 关闭流式的 provider：整段返回，不产生 `TextDelta`，行为与第 25 轮一致。

## 5. Anthropic / Responses 流的限制

三种协议的 SSE 解析器都已支持 text/tool 增量：`LocalAiSseCodec` 认 Chat Completions 的
`choices[].delta`、Anthropic 的 `content_block_delta` / `message_stop`、Responses 的
`response.output_text.delta` / `response.completed`，并支持 `tool_use` /
`function_call` 事件的增量拼接（`LocalAiSseProtocolStreamTest` 覆盖）。

P0-20 客户端侧收尾（2026-12-14）：`AgentChatStreamPolicy.shouldStream` 对三种协议的
带工具轮次都放行流式（解析器已支持，不再有「未支持而回落整段」的组合）；
`LocalAiAnthropicEncode` / `LocalAiResponsesEncode` 不再在带工具时强制
`"stream":false`，请求体如实携带 `"stream":true`；`OpenAiCompatChatClient` 删除
「empty stream 之后对整段多行 SSE 再按协议重解析」的双通道回落，解析不出增量时
如实报错，不掩盖上游原因。客户端级回归见 `OpenAiCompatChatStreamProtocolTest`。

## 6. 守卫与红绿证据

### 6.1 先红（第 26 轮实现上跑）

- `AgentSessionEngineTest.one user turn calls modelComplete exactly once`：
  `assertEquals(1, calls)` 失败，实际第二次请求被 `streamFinalContent` 发出；
  同时首个工具轮断言 `onDelta != null` 失败（第 26 轮传的是 `null`）。
- `LocalAiProtocolCodecTest.parse sse chat assembles streamed tool calls with partial arguments`：
  期望 `Tools`，实际 `Text("先查一下")`（tool_calls 被丢弃）。
- `LocalAiProtocolCodecTest.parse sse chat returns tools for a pure tool call stream`：
  期望 `Tools`，实际 `Error("empty stream")`。
- `OpenAiCompatClientTest.sse first text delta arrives while later chunks are still pending`：
  `withTimeout(2s)` 超时——`body.string()` 在等假 body 的后续段，从未回调首个 delta。

### 6.2 后绿

- 同一组命令全绿：`AgentSessionEngineTest` 58 例、`LocalAiProtocolCodecTest` 52 例、
  `OpenAiCompatClientTest` 55 例、`AgentChatStreamPolicyTest` 4 例、
  `AgentChatStreamPolicyFuzzTest` 3 例、`LocalAiChatCompletionsCodecFuzzTest` 3 例，0 失败。
- 分段守卫同时断言请求体 `"stream":true`（带工具时也必须真开流），首段增量在假 body
  80ms 停顿前到达（实测 <70ms 门槛，通常个位数毫秒）。
- 服务端守卫：`MaodouAgentSessionEventPersistTest.stream deltas reach streaming text before the final answer`
  断言首轮带工具也有 `onDelta`、整轮只有 2 次模型调用（1 工具轮 + 1 最终轮），且增量在
  `AssistantFinal` 前写入 `streamingText`。

### 6.3 回退证明

- 把流式分支改回 `body.string()` 再 `parseSseChat`：分段守卫超时红。
- 去掉 `tool_calls` 增量解析：两条 SSE tool_calls 守卫红（拿回 `Text`/`empty stream`）。
- 恢复 `streamFinalContent` 第二次请求：`one user turn calls modelComplete exactly once` 红（calls=2）。
- 把 `AgentChatStreamPolicy` 对 Chat Completions 的工具放行收回：带工具轮不再开流，
  分段/端到端增量守卫红。

## 7. 未做与边界

- 未改 `AgentSessionEngine.kt` 的审批凭证语义（`approvedCall` 分支保持原样）。
- 未改 `ui/screen/chatdetail/`、`ui/screen/chatlist/`。
- 未删除或跳过既有测试，未下调阈值/棘轮/lint baseline。
- Anthropic/Responses 流式 tool_calls 未实现，带工具轮仍整段（明确记录，不冒充支持）。
