# AI 流式与工具审批冒烟脚本

`scripts/ai-stream-tool-smoke.py` 是 AI 化车道的传输层冒烟工具，把此前两轮手工实测
（流式文本 + 工具审批）固化成一键可重跑的脚本。

## 它是什么

一个自包含的 Python3 脚本（仅标准库，无第三方依赖），做四件事：

1. 在本机起一个最小 SSE 网关（随机端口，`http.server`），按三种协议
   （Chat Completions / Anthropic Messages / OpenAI Responses）发真实形状的
   文本增量流与带 tool_calls 的流，分批吐字带间隔（30–40ms），并能制造负例
   （畸形行、中途断流、未知事件、空 delta、未知工具名）。
2. 生成一个临时 Kotlin 测试，驱动刚合入的客户端代码路径
   （`OpenAiCompatChatClient` 流式分支 + `AgentChatStreamPolicy.shouldStream`
   + `LocalAiSseCodec` + `AgentSessionEngine` 审批链），真实打 HTTP 到本地网关。
3. 跑 `./gradlew -p domain/messaging test` 执行该测试，读取结果，输出人类可读
   实测报告（各协议首段增量时间、整段时间、断言结果）。
4. 结束后清理临时测试文件与网关监听，工作树保持干净。

## 怎么跑

```sh
python3 scripts/ai-stream-tool-smoke.py
```

无需配置任何 API key，不依赖本机有 ollama 或真实云网关。端口用随机端口避免冲突。
失败即非零退出码，适合 CI 前的本地自检。

## 覆盖的场景

**文本流（三种协议）**
- 正常增量流：断言 `onDelta` 逐段按序到达、无丢字无重复、最终文本正确
- 负例：畸形行、中途断流、未知事件类型、空 delta——不抛异常、不静默丢字

**tool_calls + 审批（三种协议）**
- 工具调用增量按序、无丢字无重复，参数拼装逐字一致
- 审批令牌真实生效：审批前工具零执行、`approve` 后执行一次、`reject` 后零执行
- 带工具请求体确实携带 `stream:true`（脚本抓实际请求体确认）
- 负例：畸形 tool 增量、中途断流、未知工具名、空 arguments——不抛异常、不静默丢参数

## 能证明什么

- 三种协议的 SSE 解析链路（`LocalAiSseCodec` 按事件分派）在真实 HTTP 传输下
  能正确解析文本增量与 tool_calls 增量。
- `OpenAiCompatChatClient` 流式分支在真实 SSE 流下逐行读取、增量回调按序到达。
- `AgentChatStreamPolicy.shouldStream` 对三种协议带工具的轮次放行流式，请求体
  真实携带 `stream:true`。
- `AgentSessionEngine` 审批链在真实流式传输下工作：审批前工具不执行、approve
  后执行一次、reject 后不执行，凭证核销语义正确。
- 负例路径不抛异常、不静默丢字/丢参数、错误原因不被双通道回落掩盖。

## 不能证明什么

- **不能替代真实云网关验证**：本脚本的 SSE 流由本地 Python 网关按协议形状构造，
  不是真实 Anthropic / OpenAI 云服务的响应。真实云网关的 SSE 帧格式、事件顺序、
  错误帧形状、限流/重试行为可能与本地网关不同。真实云网关冒烟仍需单独进行。
- **不能替代真机端到端验证**：本脚本在 JVM 测试环境跑，不覆盖 Android 真机的
  网络栈、进程生命周期、Room 持久化在真机上的实际行为。审批持久化的跨进程恢复
  由 app 层 Robolectric 测试（`MaodouAgentApprovalRecoveryTest`）覆盖，真机行为
  仍需设备验证。
- 本脚本不测模型生成质量、不测工具执行的真实副作用（工具执行使用桩函数），
  只测传输层解析与审批链的机制正确性。
