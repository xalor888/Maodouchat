# Open PR 合并计划（2026-12-14）

本文件只做**清点与排序**，不含任何合并动作。所有结论都来自下面的命令，
以及 `main` 工作树之外的一次性合并模拟（`/tmp/md-merge-sim`，从 `origin/main` 重置后逐个
`git merge --no-ff`，冲突即 `--abort` 并记录文件名）。

## 0. 口径与基线

| 项 | 值 | 取证命令 |
|----|----|----------|
| `main` HEAD | `0f59d95e4`（#2482 技术栈升级） | `git log --oneline -1 origin/main` |
| `main` 最新 CI | run `48999658493` **attempt 2**：`success` | `gh api repos/xalor888/Maodouchat/actions/runs/48999658493 --jq '{status,conclusion,run_attempt}'` |
| 四个 job | Server / Android / Android Instrumented / Docker Compose Config 全 `success` | `gh api .../runs/48999658493/jobs` |
| open PR 数 | **58**（不是任务里说的 30；`gh pr list --state open` 与 search API 都是 58） | `gh api "search/issues?q=repo:xalor888/Maodouchat+type:pr+state:open" --jq .total_count` |
| 「全绿」CI 的时间 | 绝大多数 PR 的最后一次 CI 在 **2026-12-08 之前**，早于 #2482（12-12）的工具链升级 | `gh api repos/.../commits/<sha>/check-runs --jq '[.check_runs[].started_at]|max'` |

### 第 1 步结论：429 是偶发限流，不是配置缺陷

attempt 1 的 Server job（`gh api .../runs/48999658493/attempts/1/logs`）原文：

```
> Could not resolve org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0.
  > Could not parse POM https://plugins.gradle.org/m2/.../kotlin-gradle-plugin-2.5.0.pom
    > Could not resolve org.jetbrains.kotlin:kotlin-gradle-plugins-bom:2.5.0.
      > Could not GET 'https://repo.maven.apache.org/maven2/.../kotlin-gradle-plugins-bom-2.5.0.pom'.
        > Received status code 429 from server: Too Many Requests
BUILD FAILED in 22s
```

同一时刻本机实测（2026-12-14 00:41 CST）：

```
$ curl -s -o /dev/null -w '%{http_code}\n' https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-gradle-plugins-bom/2.5.0/kotlin-gradle-plugins-bom-2.5.0.pom
200
$ curl -s -o /dev/null -w '%{http_code}\n' https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-gradle-plugins-bom/2.5.0/kotlin-gradle-plugins-bom-2.5.0.pom
200
```

**没有改 CI、没有改仓库源、没有开修 CI 的 PR。** attempt 2 直接绿了，说明失败是 Maven Central
对共享 runner 出口 IP 的限流，重跑即恢复。

### 补记：同一天又复现了两次（这条改变了判断）

写这份文档时新开的 PR #2491，**首跑 Server job 又在同一步撞了同一个 429**（run `49140265552`，
`Compile and test server` 13s 失败）：

```
> Could not GET 'https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-gradle-plugins-bom/2.5.0/kotlin-gradle-plugins-bom-2.5.0.pom'.
  > Received status code 429 from server: Too Many Requests
BUILD FAILED in 13s
```

`gh run rerun --failed` 后 attempt 2 四门全绿（Server 23m09s）。加上 main 那次，**24 小时内
同一依赖、同一仓库、同一 job 已复现 2 次（都是 rerun 即好）**。

所以更准确的说法是：**不是「偶发一次」，而是「可重复触发、重跑可恢复」的外部限流**。
它不阻塞合并（rerun 就绿），但会稳定吃掉一轮 CI 时间。真要治，是「给 Gradle 的
`pluginManagement` / `dependencyResolutionManagement` 加仓库重试与镜像」的独立改动，
需要同时覆盖根构建与 `server/` 这个独立构建；与本次「清点 PR」不是同一件事，
**没有塞进这个 PR**。

## 1. 第 2 步：58 个 open PR 的合并计划

### 1.1 三条互不相干的队列

`git merge-base --is-ancestor` 逐个验证后，58 个 PR 分成：

| 队列 | 成员 | 结构 |
|------|------|------|
| **A. 文档审计**（6） | #2485–#2490 | 各自只改 1 个 `docs/read-through-*.md` / `docs/next-steps.md`，互不重叠 |
| **B. 依赖升级**（4） | #2449、#2447、#2483、#2484 | #2449/#2447 是单点升级；#2483 是 `server/` 组升级；#2484 是 13 个 `build.gradle.kts` 的组升级 |
| **C. AI 循环**（33） | #2433–#2435、#2436–#2444、#2450–#2470、#2471–#2481 | 见 1.2 |
| 其余 | #2430 渲染 Ralph、#2431 工具历史回放、#2432 服务端事务、#2448 okhttp | 各 1 个独立分支 |

### 1.2 AI 循环的真实拓扑（这条最关键）

任务里「#2471–#2481 是同一批文件的连续轮次」只对了一半。实测：

- `#2471 → #2472 → #2473 → #2475 → #2476 → #2477 → #2479 → #2480 → #2481` 是**同一条线性栈**
  （9 个 PR，后者包含前者的全部 commit）。
- `#2474` 从 `#2473` 分出后**没有**回到主干：它是「缓存/派生读并入总闸 + 服务端读面门禁」的旁支。
- `#2478` 从 `#2476` 分出（PR 自己写的 base 是 `main`），是「首次使用未配置模型时给出可点设置入口」的旁支。
- `#2450–#2470` **不是**一条栈：21 个都直接基于 `25fab9000`，互不为祖先。它们与 `#2481` 的关系是
  「早期轮次的独立快照」——按字符串资源比对，`#2454/#2459/#2460/#2461/#2462/#2463/#2464/#2465/#2466/#2469`
  新增的 UI 文案在 `#2481` 里**一个都没有**（例：`ai_session_search_hint`、`ai_message_quote`、
  `agent_settings_title`、`agent_trace_turn`、`agent_onboarding_title`、`agent_usage_tokens`），
  说明 #2481 之后重写/替换了这些实现，而不是简单叠加。

合并模拟的硬事实（每个 PR 单独 merge 到 `origin/main` 全部 `CLEAN`；一旦按顺序叠加就分段冲突）：

| 顺序 | 结果 |
|------|------|
| `2471→2472→2473→2475→2476→2477→2479→2480→2481` | **9 个全部干净** |
| 同一顺序中间插入 `2474` | 第 5 个 `#2475` 起冲突：`docs/ai-data-boundary.md` |
| 先 `2474` 再 `2471..2473` 再 `2475` | 第 5 个 `#2475` 起冲突：同上 |
| `2471..2473` + `2475..2477` 后插 `2478` | 第 7 个 `#2478` 起冲突：`values/strings.xml`、`values-en/strings.xml` |
| `2471..2473` + `2474` 后 rebase `2478` | **rebase 干净**（`git rebase` 到 `main+#2474` 无冲突） |

### 1.3 推荐的合并顺序（已验证前 29 个连续干净）

在 `/tmp/md-merge-sim` 里从 `origin/main` 起步，按下面顺序逐个 `--no-ff` 合并，
**第 1–29 个全部无冲突**，第 30 个 `#2465` 开始冲突（`MaodouAgentInputBar.kt` + 中英文 `strings.xml`）：

| # | PR | 一句话 |
|---|----|--------|
| 1–6 | #2485 #2486 #2487 #2488 #2489 #2490 | 六份只读审计报告 + 汇总计划，纯 `docs/` 新增 |
| 7 | #2449 | `androidx.security:security-crypto` alpha06 → 1.1.0 |
| 8 | #2447 | `org.json:json` 20240303 → 20260814（带 7 处测试适配） |
| 9 | #2483 | `server/` 10 个依赖小版本升级（单独合干净；但与 #2447 同改构建脚本时顺序敏感） |
| 10–12 | #2471 #2472 #2473 | AI 可取会话总闸 → OCR 读锁 fail-closed → 工具名本地化 |
| 13–15 | #2475 #2476 #2477 | 只读工具审计 + 写工具审批预览 → 审计端到端回放 → 删会话级联清理 |
| 16–18 | #2479 #2480 #2481 | 审批卡/输入栏/顶栏/气泡交互测试 → 未读摘要 → AI 收件箱（#2481 含 #2479/#2480 的全部 commit） |
| 19 | #2432 | 服务端 `chats` 不变量守卫 + 13 域事务切 IO（769 文件，独立于 app） |
| 20–23 | #2436 #2437 #2440 #2441 | 长历史按轮裁剪 / 新增 `/v1/mcp` / Anthropic 严格交替 / Responses `system` 移 instructions |
| 24 | #2451 | MCP 客户端接真实外部 server（与 #2437 是「客户端 + 服务端」一对） |
| 25–29 | #2455 #2456 #2457 #2458 #2464 | Markdown 渲染 / 工具结果截断可见 / 孤儿 tool 回执 / AI 设置审计 / 调试轨迹 |
| **30（第一个冲突）** | #2465 | agent 单次重试与退避：与 #2475 起的输入栏改造在 `MaodouAgentInputBar.kt` + 中英文 `strings.xml` 上撞车 |

第 31 个之后的处理建议：

| PR | 建议 |
|----|------|
| #2466 #2469 | `SettingsDestinations.kt` / `MaodouAgentTopBar.kt` 与 #2478/#2481 撞车，需 rebase 后再合 |
| #2460 #2461 #2462 #2463 | 与 #2481 的 AI 界面重写撞车，**不要直接合**；逐条确认功能是否已被 #2481 覆盖，被覆盖的应关闭并留说明 |
| #2450 #2452 #2453 #2454 #2459 | 同上（流式回填 / 停止生成 / 审批凭证 / 错误文案 / 会话列表），先对照 #2481 的现状再决定 rebase 还是关闭 |
| #2474 | 旁支，只与 #2481 的 `docs/ai-data-boundary.md` 冲突；**代码部分（缓存/派生读并入总闸、`AiServerReadSurfaceGateTest`）尚未被 #2481 覆盖**，应 rebase 后合入 |
| #2478 | 旁支，`ai_setup_needed_*` 三个字符串在 #2481 里不存在，**功能未被覆盖**；rebase 到 `main+#2474` 是干净的 |
| #2430 | 渲染 Ralph 第 1–13 轮，195 文件。与 #2481 撞 `MaodouAgentBubbles.kt` / `MaodouAgentScreen.kt` / `ClientArchitectureTest.kt`；**注意它内含 6 处 `app/lint-baseline.xml` 的 Gradle 缓存路径改写，把 `caches/9.9.4` 改回 `9.5.0`——那正是 #2482 已经处理过的方向，rebase 时必须丢弃这些块** |
| #2431 #2433 #2434 #2435 #2438 #2439 | 都是 #2471–#2481 之前的实现版本，与 #2481 的 `MaodouAgentService.kt` / `AgentSessionEngine.kt` 撞车；应先判断是否已被 #2481 或 #2475–#2477 取代 |
| #2442 #2443 #2444 | 同理，SSE 错误帧 / 工具回执落库 / 工具并发，均需对照 #2481 现状 |
| #2448 | okhttp 5.5.1 升级：与 #2484 的 13 个 `build.gradle.kts` 顺序敏感（#2484 先合则 #2448 要 rebase） |
| #2484 | 13 个构建脚本 + 依赖大版本跳跃（libsignal 0.41→0.86.5 等）。**当前 CI 是红的**，原因是 `checkDebugAarMetadata`：`libsignal-android:0.86.5` 要 core library desugaring、`backdrop-android:2.0.2` 要 `compileSdk 37.2`（main 是 37.0）。不是一个 PR 能顺带修的，应单独立项 |

### 1.4 「按这个顺序合，第 N 个开始会冲突」

- 按 1.3 的表：**第 30 个（#2465）开始冲突**。
- 若把 #2481 整条栈当作一个单位先合（它就是 #2479/#2480 的超集），那么顺序变成
  `docs(6) → deps(3) → #2481 → 2432/2436/2437/2440/2441/2451/2455/2456/2457/2458/2464`，
  同样在第 30 位附近开始冲突，冲突面不变。
- 若坚持按 PR 编号升序合（`2430, 2431, 2432, …`）：**第 4 个（#2433）就冲突**
  （`MaodouAgentService.kt` / `MaodouAgentBubbles.kt` / `MaodouAgentScreen.kt`），之后几乎全线冲突。
  编号序**不是**合并序。

### 1.5 建议关闭 / 暂缓

| PR | 理由 |
|----|------|
| #2474 的文档冲突部分 | 只需 rebase 时把 `docs/ai-data-boundary.md` 的「第 12 轮」小节合并成一段；代码不要丢 |
| #2478 的中英文 `strings.xml` 冲突块 | rebase 时保留 `ai_setup_needed_*` 三条即可，其余取 #2481 侧 |
| #2484 | CI 红且需要同时动 `compileSdk` 与 desugaring，**不要在本轮合**；先拆成「依赖版本」与「构建配置」两条 |
| #2459–#2463 这类被 #2481 重写覆盖的 UI 轮次 | 合并前必须逐条 diff 确认；若功能已在 #2481 内，**关闭并留说明**，不要制造重复实现 |

## 2. 第 3 步：清理「已停用循环」的过期引用

检索命令与结果：

```
$ rg -n "进度推进|Ralph|automation|9e5dcff0" --glob '!*.lock' .
（无匹配）
$ rg -ni "ralph|automation|9e5dcff0|进度推进" --glob '!.git/**' --glob '!build/**' .
docs/evidence/release-smoke/logcat/*.logcat  # 仅 UiAutomation 系统日志，无关
$ git grep -n -i -E "9e5dcff0|ralph|自动化|无人值守|进度推进" -- . ':!docs/evidence' ':!*.lock'
（无匹配）
```

仓库里**没有** `automation` 配置、没有 `schedule/cron` 工作流、没有 `9e5dcff0` 这个 ID，
也没有任何脚本依赖那个定时循环的产出。真正带着「循环」字样、且会误导人的只有三处：

| 位置 | 原文 | 处理 |
|------|------|------|
| `docs/full-project-refactor-checklist.md:2573` | 「CI 绿后本轮（**循环收 PR**）squash 合并」 | 已改为「CI 绿后人工收 PR」 |
| `docs/full-project-refactor-checklist.md:4444` | 「PR 描述同步记录，不等 CI，**下一轮收取**」 | 已改为「人工复核后收取」，并注明该循环已停用 |
| `docs/telegram-parity.md:197` / `docs/notif-search-media-audit.md:306` | 「下一轮（W25B）建议优先级」「留待下一轮」 | 保留：这两处是**功能对齐的后续项**，不是自动化循环；但在文中标注「按需手工推进」以免被误读 |

说明：`Ralph` 只出现在 **未合并的 #2430** 的 `docs/render-performance.md` 标题里（`# 渲染性能基线（Ralph 循环，持续追加）`），
`main` 上没有该文件。等 #2430 处理时再一并改标题，不在本轮动它。

## 3. 附：四个红灯 PR 的真实原因（供排期，不修）

| PR | 失败 job | 真实原因（日志原文） |
|----|----------|----------------------|
| #2448 | Android | `StickerSourcePolicyFuzzTest` 3 例断言失败（`domain:messaging:test`，4985 tests / 3 failed） |
| #2432 | Android | `AiEmotionFallbackTest` 全红，堆栈是 `MavenArtifactFetcher.java:129` → `IOException`，即网络取件失败，不是断言逻辑 |
| #2484 | Android + Android Instrumented | `:app:checkDebugAarMetadata`：`org.signal:libsignal-android:0.86.5` 需 core library desugaring；`io.github.kyant0:backdrop-android:2.0.2` 需 `compileSdk 37.2`（当前 37.0） |
| #2483 | Server + Android + Instrumented（均红） | `SignalKeyPackageValidation.kt` / `DeviceRegistryConfirmation.kt` 里 `Unresolved reference 'Curve'`——`libsignal-client` 0.41→0.86.5 的 API 变更 |

## 4. 本轮做了什么、没做什么

- 做了：核实 main attempt 2 全绿；清点 58 个 open PR；用真实 `git merge` 模拟得出前 29 个的干净顺序与第 30 个的冲突点；核对 #2471–#2481 的祖先关系；检索并修正 3 处过期表述；把 PR #2491 自身首跑的 429 复现补记为「可重复触发、重跑可恢复」。
- 没做：**没有合并任何 PR**、**没有碰 Orca automation**、**没有起循环/worker**、**没有改 CI 仓库源**、**没有动 `app/lint-baseline.xml` 与 `ClientArchitectureTest.frozenHotspotLineCaps`**。
