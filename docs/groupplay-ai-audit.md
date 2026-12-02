# 群玩与 AI 实测 / 审计（2026-12-02）

## 1. 范围与基线

- 仓库：`xalor888/Maodouchat`
- 基线：`origin/main` @ `ba747a3f6`
- 分支：`qa/groupplay-ai-audit`
- 服务端：`localhost:8080`（未杀、未重启）
- 群：`c_03898404-7e23-4dd2-9242-030b036f0964`
- 测试账号：`qa-gp-a-1796181687@example.test`、`qa-gp-b-1796181687@example.test`（测试数据，不是产品缺陷）
- 模拟器：`emulator-5554` 在截图阶段被另一 worker 占用（11:38:24 仍有触摸输入，停留在 Post details），**未安装、未导航、未截图**；群玩以真实 API + 代码路径核对为准。

## 2. 结论

| 功能簇 | 结论 |
|---|---|
| 投票 | **通过**：创建、投票、改票、关闭、票数/百分比、0 票、非成员拦截均实测；选项上限与任务书 `2~10` 不一致，记为存疑 |
| 接龙 | **部分通过**：发起、参与、重复参与、顺序均通过；**没有结束入口/端点**，`closedAt` 从未写入，记为确认缺口（未改服务端） |
| 打卡 | **通过**：打卡、同日重复、连续天数、今日排名/人数均实测 |
| PK | **通过**：发起、双方计分、改票、结束态、非创建者关闭、结束后投票均实测 |
| 空态 / 断网 / 4xx 文案 | **通过（代码路径）**：四屏均有空态与本地化兜底；确认并修复一条内部 code 直出 |
| AI 对话 | **无法端到端**：本地服务端无 chat inference 端点，宿主无模型 key，设备侧 provider 未配置；只做静态审计 + 离线错误分类测试 |
| AI 摘要 / 翻译 / 智能回复 | **静态审计**：无上下文/无文本提示、超长截断、chatdetail 的错误文案过滤均在代码中确认；未发真实模型请求 |
| 工具审批 | **静态审计**：批准 / 拒绝可用；**没有超时机制**，记为存疑 |

## 3. 群玩实测

原始输出见 `docs/evidence/groupplay-ai/api-group-play-matrix.txt`、`api-zero-vote.txt`、`api-outsider-writes.txt`。

### 3.1 投票

实测结果：

- 创建 3 选项投票：HTTP 200，初始 `counts:[0,0,0]`。
- B 投 index 1、A 投 index 0：`counts:[1,1,0]`、`totalVoters:2`。
- B 改投 index 2：`counts:[1,0,1]`、`totalVoters:2`，总人数不因改票增加。
- B（群成员、非创建者）关闭：HTTP 403 `无法关闭投票`；A（创建者）关闭：HTTP 200 `closed:true`。
- 关闭后投票：HTTP 400 `投票失败`。
- 1 个选项创建：HTTP 400 `无法创建投票`。
- 0 票列表：`counts:[0,0,0]`，响应未提供 `totalVoters`；客户端 `optInt("totalVoters")` 默认 0，`GroupPlayPercentBar` 用 `if (total > 0)` 保护，**不会出现 NaN**。
- 非群成员：创建投票 403；投票请求返回 400 `投票失败` 但票数仍为 `[0,0,0]`（功能上被拦截，状态码/文案语义偏弱，记为存疑）；关闭投票 403。

选项边界：

- 任务书写 2~10；客户端 `GroupPollPolicy`、服务端仓库与实测均为 **2..12 接受，13 拒绝**（2/10/12 → 200，13 → 400）。
- 未找到产品规范明确写 10；不把 12 判为缺陷，记为**存疑**，需产品确认。

### 3.2 接龙

- A 创建接龙（`maxEntries:2`）成功。
- B 参与得到 `sequence:1`，A 参与得到 `sequence:2`。
- B 重复参与返回 HTTP 200，但条目仍为 2 条、顺序仍为 1/2（服务端幂等）；客户端 `GroupChainValidationPolicy.canJoin(myJoined, active)` 在已参与时禁用提交。
- 详情列表按 sequence 升序返回。
- **结束能力缺口**：客户端没有结束按钮；服务端没有 `/api/chains/{id}/close` 一类端点；`GroupChains.closedAt` 没有写入点。满员后仓库层以 `null` 拒绝继续加入，路由将失败映射为 400，但接龙本身仍是 `active:true`，UI 不会进入“已结束”态。
- 该缺口涉及服务端契约，超出本次允许修改的客户端边界；未改代码，交由后续确认产品语义（满员自动结束，或增加创建者结束入口）。

### 3.3 打卡

- A 打卡：`streak:1`、`totalCount:1`、`todayRank:1`、`todayCount:2`。
- A 同日重复打卡：返回同一 `checkedAt`、`totalCount:1`、`streak:1`，没有重复计数。
- B 打卡后排行榜返回两人，`todayCount:2`，排名与 `checkedAt` 顺序一致。
- 非群成员打卡/读排行榜均 403 `无权访问该群`。

### 3.4 PK

- A 创建 PK：HTTP 200，`active:true`。
- B 投右：`rightCount:1`、`totalVoters:1`；A 投左：`leftCount:1/rightCount:1`、`totalVoters:2`。
- B 改投左：`leftCount:2`、`totalVoters:2`，没有重复计人。
- B（非创建者）关闭：403 `只有创建者可关闭 PK`；A 关闭：200 `active:false`、`closedAt` 有值。
- 结束后投票：400 `PK 投票失败：仅限群成员且未结束`。
- 非群成员创建/投票/关闭/读排行榜均 403（投票请求在 PK 路径返回 403，而不是投票路径的 400）。

### 3.5 空态 / 断网 / 4xx 文案

- 四个屏幕都使用 `GroupPlayEmptyState`、`GroupPlayErrorState`，错误为空时回退到 `group_play_load_failed` / `group_play_create_failed` / `group_play_vote_failed` 等本地化文案。
- `GroupPlayHttp` 把网络异常收敛为 `code=-1, body=""`，不会把异常 message 直接贴到 UI。
- **确认缺陷（已修）**：服务端在投票开关关闭时返回 `{"error":"polls_disabled"}`；修复前 `GroupPlayResponse.errorText` / `GroupPlayErrorPolicy.serverErrorText` 会把它原样交给四屏横幅，属于内部 code 直出。
- 修复方式：在 `GroupPlayJson.errorMessage` 的中央出口过滤 identifier-like code（长度 ≥6、无空白、下划线分段、仅字母数字/下划线），例如 `polls_disabled`、`GROUP_PERMISSION_DENIED`；中文句子、带空格英文、短值 `a_b` 保留。调用方已有本地化兜底，因此过滤后不会出现空白错误。

红灯原始输出：

```
GroupPlayErrorPolicyTest > machine readable error codes are not shown to users FAILED
    java.lang.AssertionError: actual value is not null expected null, but was:<polls_disabled>
GroupPlayResponseTest > failed response hides machine readable error codes FAILED
    java.lang.AssertionError: actual value is not null expected null, but was:<polls_disabled>
11 tests completed, 2 failed
```

绿灯：`BUILD SUCCESSFUL`，`GroupPlayResponseTest` + `GroupPlayErrorPolicyTest` + `GroupPlayErrorPolicyFuzzTest` 全部通过。原始日志见 `docs/evidence/groupplay-ai/groupplay-code-leak-*.txt`。

## 4. AI 审计

### 4.1 后端可用性

**结论：AI 后端未配置，无法做端到端流式验证。**

证据：

- `GET http://localhost:8080/api/ai/chat` → HTTP 404。
- `server/src/main/kotlin/com/maodouchat/server/service/AiGatewayService.kt` 明确写：服务端 AI 只做帖子/评论内容审核；聊天推理（改写/摘要/翻译等）在客户端，由用户配置的模型完成。
- `ServerConfig.kt` 中 `OPENAI_API_KEY` 只用于审核开关；宿主 `env` 中未发现 `OPENAI` / `ANTHROPIC` / `AI_` / `MODEL_` 变量。
- 设备侧 `maodou_local_ai-u1.xml` 的上一轮检查只有加密 keyset，没有 provider/base URL/API key/model；本轮模拟器被另一 worker 占用，未重复读取。

因此没有发送真实模型请求；**流式输出、停止、重试没有端到端证据**，不伪造成功。原始检查见 `docs/evidence/groupplay-ai/ai-backend-probe.txt`。

### 4.2 AI 对话静态行为

- 空消息：`MaodouAgentService.send` 对 `trim().isBlank()` 直接返回，不创建消息。
- 输入上限：`MaodouAgentInputBar` 的 `onValueChange` 截到 4000 字符；`AgentTurnMessages` 再次 `take(4000)`。
- 并发发送：输入框在 `running` 或 `hasPending` 时禁用，发送按钮只有在 `draft.isNotBlank() && !running && !hasPending` 时可用；运行中按钮变为停止。
- 停止：`cancelTurn()` 取消 `turnJob`，清空 `streamingText` / `pendingApproval`，状态回 `IDLE`。
- 重试：Agent 页面**没有显式重试按钮**；错误后用户可重新输入发送。chatdetail 侧另有 `retryAiReplyStream` / `retryAiDraftStream`，但不在本任务可改边界内。
- 工具审批：`AgentApprovalCard` 提供批准 / 拒绝；`pendingApproval` 只由批准、拒绝、停止清空。**未发现超时计时器或自动拒绝机制**，记为存疑（没有产品规范要求自动超时）。

### 4.3 错误文案

修复前：Agent 顶部横幅直接显示 `MaodouAgentService.errorMessage`，模型 HTTP 层会把 `模型接口 401: {原始 JSON}` 原样带出，既泄漏上游 body，也不是用户文案。

修复后：`AgentErrorPresentationPolicy` 把错误分类为：

| 分类 | 触发 | 用户文案 |
|---|---|---|
| `DISABLED` | `AI_NOT_ENABLED` | 请先在设置中开启 AI 并授权本机处理 |
| `PROVIDER_MISSING` | `MISSING_PROVIDER` | 请先在「设置 → AI 与隐私」中配置本机模型、密钥和上下文 |
| `AUTH` | 401/403、unauthorized、invalid API key 等 | 模型鉴权失败，请检查设置里的 Key 是否正确 |
| `RATE_LIMITED` | 429、rate limit、too many requests | 模型服务繁忙或已限流，请稍后再试 |
| `TIMEOUT` | timeout / timed out | 模型响应超时，请重试 |
| `NETWORK` | unknown host、connection refused、DNS 等 | 网络不可用，请检查连接后重试 |
| `SERVER` | 500/502/503/504 | 模型服务暂时不可用，请稍后重试 |
| `UPSTREAM` | 其他 `模型接口` / `语音接口` 前缀 | 模型服务返回了错误，请检查模型配置或稍后重试 |
| `UNKNOWN` | 其余 | 模型请求失败，请稍后重试 |

分类只看错误头部的状态码/稳定关键词，不因 JSON body 里的 `req_500` 等数字改类；横幅只渲染资源字符串，不再显示原始 body。中英文资源同步新增。

红灯（新增 `DISABLED` / `PROVIDER_MISSING` 时先编译失败）：

```
e: ...AgentErrorPresentationPolicyTest.kt:54:47 Unresolved reference 'DISABLED'.
e: ...AgentErrorPresentationPolicyTest.kt:58:47 Unresolved reference 'PROVIDER_MISSING'.
BUILD FAILED
```

绿灯：`:domain:messaging:test --tests ...AgentErrorPresentationPolicyTest` → `BUILD SUCCESSFUL`，7 个测试通过。原始日志见 `docs/evidence/groupplay-ai/ai-error-copy-*.txt`。

### 4.4 摘要 / 翻译 / 智能回复静态审计

这些入口在 `chatdetail`（本任务禁止修改），只读审计：

- 摘要：`requestAiSummary` 在候选消息为空时提示 `chat_ai_no_summary_context`；候选按范围取最近 24 条或 `MAX_AI_SUMMARY_MESSAGES`。
- 智能回复：`requestAiSuggestions` 在 `buildAiContextMessages(limit=12)` 为空时提示 `chat_ai_no_reply_context`。
- 翻译：`translateTextMessage` 对找不到消息、非文本、空文本分别走 `CONTEXT_MISSING` 或 `chat_ai_no_translation_text`；生成结果 `AiDraftTextPolicy.truncate` 截到 4000。
- 改写：空草稿提示 `chat_ai_enter_draft`；流式预览有 4000 字符预算，停止/重试入口在 `ChatDetailAiComposerBars` / `ChatDetailAiStatusStrip`。
- chatdetail 的错误横幅已有 `userFacingErrorCopy`：只放行 ≤160 字、含中文、不含 `{}` / `Exception` / 服务器内部错误前缀的文案，否则用本地化兜底；这与本次 Agent 横幅修复互补。
- “无选中消息”在当前实现中不是一个独立的多选状态：摘要按范围选候选，翻译/回复绑定具体消息或最近上下文；没有找到可复用的“未选择消息”统一提示，按具体入口的提示记录。

## 5. 修改清单

| 提交 | 内容 |
|---|---|
| `e948747c4` | `fix(ai): localize model errors and stop exposing raw upstream bodies`：新增错误分类、本地化资源、Agent 横幅改用分类文案；补 `DISABLED` / `PROVIDER_MISSING` |
| `4f444dfd7` | `fix(groupplay): hide internal error codes from banners`：中央过滤 `polls_disabled` 一类内部 code，保留人类可读错误 |

未改：`chatdetail`、`chatlist`、`contacts`、`settings`、`login`、`explore`、`call`、`ui/theme`、`lint-baseline`、`ClientArchitectureTest`。

## 6. 验证

- `python3 /tmp/md/check_caps.py .` → `entries=54 mismatches=0`
- `./gradlew :domain:messaging:test --tests ...AgentErrorPresentationPolicyTest --offline` → `BUILD SUCCESSFUL`
- `./gradlew :domain:groups:test --tests ...GroupPlayResponseTest --tests ...GroupPlayErrorPolicyTest --tests ...GroupPlayErrorPolicyFuzzTest --offline` → `BUILD SUCCESSFUL`
- `./gradlew :app:compileDebugKotlin --offline` → `BUILD SUCCESSFUL`
- `./gradlew :app:testDebugUnitTest --offline` → `BUILD SUCCESSFUL in 7m 11s`，5335 tests / 0 failures / 0 errors。
- `./gradlew :app:lintDebug --offline` → `BUILD SUCCESSFUL in 1m 7s`，21 warnings（baseline 未改）。
- `./gradlew :app:assembleDebug --offline` → `BUILD SUCCESSFUL in 7s`。
- `./gradlew :domain:messaging:test :domain:groups:test --offline` → `BUILD SUCCESSFUL`；groups 626 tests、messaging 4946 tests，均 0 failures。
- `python3 scripts/check-string-parity.py` → `zh=2696 en=2696 only_zh=0 only_en=0`。

原始 CI 日志见 `docs/evidence/groupplay-ai/ci-*.txt`。

## 7. 存疑 / 非阻断

1. 投票选项上限实测 12（任务书写 2~10）；未找到产品规范，未改。
2. 非成员投票返回 400 `投票失败` 而非 403；票数不增加，功能上安全，但 API 语义偏弱。
3. 接龙没有结束入口/端点，`closedAt` 无写入点；满员只拒绝新加入，不进入结束态。
4. 打卡排行榜显示 `userId` 而非昵称（接口只返回 userId），体验偏内部标识。
5. Agent 页面无显式重试按钮；审批卡片无超时机制。
6. 模拟器被占用，未做 UI 截图；所有 UI 结论均来自代码路径与 API 对照。
