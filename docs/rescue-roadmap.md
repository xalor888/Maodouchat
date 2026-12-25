# Maodouchat 剩余工作路线（Round 93 快照）

> 本文件只列**尚未完成**的事项，供后续维护者直接接手；已完成项与证据见
> `docs/rescue-final-report.md`（验收总览）、`docs/rescue-acceptance-matrix.md`（逐条对账）、`docs/rescue-progress.md`（逐提交历史）。
> 规模估计：**S** ≈ 半天内、**M** ≈ 1–2 天、**L** ≈ 3 天以上（单人、含测试）。

## A. Phase 2 收敛尾数

| # | 事项 | 规模 | 依赖 / 风险 | 验收标准 |
|---|---|---|---|---|
| A1 | Bot 剩余 **20 个单路由文件**（Round 254 实测：`bot/routes/*.kt` 共 46 个文件，其中 20 个只含 1 条 `/api/bot/*` 路由；**继续表驱动的边际收益已很低**——它们形状各异，收敛后每文件仅省 20–60 行）（webhook 管理 `setWebhook`/`deleteWebhook`/`getWebhookInfo`、交互回调、媒体行为 `logEvent`/`deleteUpdates`、命令查询 `getMyCommands`、`getUpdates`、`sendChatAction`、群邀请等） | M | 每条都需**逐字保留**前缀顺序、错误文案、`logCommand` 参数与响应键序；已有范式：`BotMemberModerationTable` / `BotMessageMutationTable` / `BotChatQueryTable` | 每批：运行时快照 `ApiRouteSurfaceSnapshot` 不变、`ApiRouteSetInvarianceTest` 字面量按批递减、`RouteRegistrySplitTest` 登记、新增表测试；server 全量由 lead 单独跑并绿 |
| A2 | `plugins/**` 物理子包 → 真实 Kotlin `package` 声明 | **`parse` 已完成（`8dfe13a89`）**，其余待做 | 实测影响面：`bot/parse` 87 文件 / 39 外部引用（已做）；`bot/table` 30 文件 / **333** 外部引用；`bot/assembly` 31 文件 / 326。**建议下一批做 `bot/table`**（影响面大，需脚本化 + 逐轮编译） | `grep -r "^package"` 与目录一致；全量绿 |
| A3 | `BotRoutesAssembly` 内剩余手写注册行 | S | 随 A1 自然减少 | 见 A1 |

## B. 用户愿景未做

| # | 事项 | 规模 | 现状 / 关键约束 | 验收标准 |
|---|---|---|---|---|
| B1 | 联邦 **S2S 投递**：入站验签/摘要/时钟/重放/取钥/活动解析 + 出站签名/队列/worker/HTTP 投递 + 启动装配与 30s 循环——**协议与接线均已完成（24 片，`0a54d86a4`→`94a91b7f8`，含 Follow↔Accept 双向）** | M | 互通已由 `ActivityPubTwoInstanceLoopTest`（`c1a34ab68`，进程内双实例全链路）证明；仅剩：主动 Follow 的**频道侧接口/UI**——`followRemote` 已有**双实例端到端覆盖**（`c0796b596` 的反方向回路用例），但**仍无生产调用方**（与 B8 早期同类：协议就绪、缺入口）、多实例共享重放存储**已完成** `6f565c82c`：票据落库、跨实例唯一 | 与本地第二个实例对打：Follow → Accept → 投递成功；签名错误被拒；重试有上限与退避 |
| B2 | Matrix S2S / **跨实例身份映射** | M | **已落地（最小可用，双向）**：**入站**（对端 → 我）`federation_followers`（`(channel_actor_uri, actor_uri)` 唯一索引、id 由 SHA-256 派生 → 幂等）+ `FederationFollowerRepository.record/list/remove/count/listPage` + 入站 `Follow` 落库 + `Undo` 解绑 + AP `followers` 集合读表（分页 `first`/`next`）+ `GET /api/channels/{chatId}/federation-followers`；**出站**（我 → 对端）`federation_following`（`PENDING`/`ACCEPTED`）+ `FederationFollowingRepository` + 出站 `Follow` 记 `PENDING` + 入站 `Accept` 置 `ACCEPTED` + `GET /api/channels/{chatId}/federation-following`。用例：`FederationFollowerMappingTest` 5 例、`FederationFollowerUndoRouteTest` 3 例、`ChannelFederationFollowersRouteTest` 1 例、`FederationFollowingAcceptRouteTest` 2 例、`ChannelFederationFollowingRouteTest` 2 例；另有入站安全用例 `ActivityPubActorKeyMismatchTest` 3 例（钥属主必须等于活动 actor）。**剩余**：把映射用于出站投递决策（按订阅者主动推送）——**但这不只是"接线"，是一个设计取舍**：频道消息走 E2EE，服务端只存每设备一份的 `ciphertext`（`MessagingV2Envelopes`），**服务端没有可公开投递的明文**。所以 `outbox` 恒为空的原因不是"没实现投递"，而是内容模型本身；要真的把频道内容推到对端实例，必须先决定"公开频道是否额外存一份服务端明文"——那会改变 E2EE 的信任边界，属于产品决策而非排期问题。 | 已有 PoC 级实现；下一步是"按订阅投递" |
| B3 | Mini App **客户端容器**（WebView + initData 注入） | M | **已落地（最小可用）**：`BotMiniAppScreen`（`AndroidView + WebView`）+ `BotMiniAppPolicy`（`initData` 放 **fragment** `#initData=…`，不进请求/日志；只认 https 入口；`shouldOverrideUrlLoading` 只放行同 host 的 https——`BotMiniAppPolicy.isNavigationAllowed`）+ 开发者中心 bot 卡片「打开小程序」入口（仅 `webAppUrl` 非空时显示）；服务端 `webapp-session` 带出 `webAppUrl`。**容器内导航只放行同 host 的 https**（`BotMiniAppPolicy.isNavigationAllowed`：外链/异域/明文 http/非 https scheme 一律拦下）；**页面 → 宿主的最小 `postMessage` bridge 已落地**：`MaodouchatMiniApp.postMessage(json)`（`MiniAppBridgePolicy` 白名单只认 `close` 与 `setTitle`，标题剥控制字符并截断到 40；调用前校验顶层文档仍在入口 host；回调切回主线程再改 Compose 状态）。**仍未做**：宿主 → 页面的消息通道、真机验证 | 打开 bot web app，注入 `initData`，bot 侧 `verifyWebAppInitData` 成功；越权 URL 被拦 |
| B4 | 真单文件二进制 | L | 🟡 **单文件自解压分发已实现**（`scripts/package-single-file.sh` + `smoke-single-file.sh`，已接 `verify-all`）；**native 单二进制未做**（需 GraalVM 反射适配） | 见 §B4 验收标准 |
| B5 | 水印**非对称签名**，解决「群内成员可伪造」 | **已完成（`00759dd42`→`6e33ff715`）** | 已落地 `core` 的 `WatermarkSignature`（ECDSA P-256、fail-closed、7 条测试）。全链路已闭环：原语 `00759dd42` → `sw/1` 帧 `89311d531` → 密钥存储 `73072d7c2` → 发送侧签名 `5e20f2ec1` → 接收侧验签 `f3b5d20ef` → 徽标三档呈现 `6e33ff715`。**剩余局限**：签名密钥未实现轮换；TOFU 首次见到公钥即信任（无带外核对 UI 之外的强制流程） | 群内非发送方无法伪造可验证水印；旧 `mw/1` 仍可解码 |
| B6 | 插件 **WASM 沙箱**（**内核已实现**：`plugins/wasm/PluginWasmSandbox.kt`，Chicory 1.7.5 **纯 JVM 零 JNI**，11 条边界单测；**已有 1 个生产消费方**：管理员干跑端点 `POST /api/plugins/wasm/dry-run`）。**未做**：插件清单 → 加载 → 执行那条链——**而且这条链和客户端的信任模型冲突**：`PluginManifest` 的 `FORBIDDEN_KEYS` 明确含 `wasm`/`script`/`dex`，即客户端插件**刻意不加载任何可执行内容**。所以"把沙箱接进插件清单"不是一个排期问题，而是要**先决定沙箱服务于谁**（服务端本地插件？还是客户端要放宽声明式边界？） | M | 运行时已选定并落地，无需原生库 | 沙箱内插件只能调用白名单 import（**已满足**：未授权导入在实例化前被拒，有测试）；"越权被记录"待执行链接线后补 |
| B7 | 频道评论 **@提及 / 评论数角标 / 通知 / 实时刷新 / 管理员删他人评论** | — | **全部已完成**（角标 `34733e633`+`bb0314b28`；通知 `3a107b029`+`00ff405a9`；实时刷新 `9c010a318`；@提及 `4fa6d295d`+`ad55d29d1`；`canDelete` 裁定 `3f99fe3de`） | 见各提交的测试 |
| B8 | 讨论群**消息镜像** | M | 刻意未做：讨论群走客户端 E2EE，服务端不伪造群内密文；需要客户端在发送时附带镜像语义 | 频道发帖后讨论群出现指向帖子的消息；非成员不可见 |
| ~~B9~~ | **已完成**（服务端 `7a0b94fb5`：迁移 v21 + GET 返回 `editedAt`；客户端 `756a1eeb1`：解析并显示「已编辑」） | — | — | 已满足 |

## C. 验证缺口（受本机环境限制）

| # | 事项 | 规模 | 阻塞原因 | 可行替代 |
|---|---|---|---|---|
| C1 | **真机 OIDC 浏览器→App E2E** | M | 无（模拟器 + Chrome + 本地假 IdP 均已具备） | **已完成「浏览器→App 回跳」**：`bash scripts/oidc-browser-handoff-e2e.sh` → `PASS`。**剩余部分被自家 SSRF 防线挡住**：生产客户端强制 https 且拒绝解析到回环/私网的域名（`OidcResolvedHostGuardTest` 三条用例即证），本地假 IdP 必然被拒；需要**公网 https IdP** 才能验 token 交换 |
| C2 | **真机 UI 冒烟** | M | 无 | **已完成（模拟器）**：`connectedDebugAndroidTest` 在 `kd2`(Android 16/arm64) 上 **350 用例 / 0 失败** |
| ~~C3~~ | **已完成**（`b5dcd0cf1`：e2e 21a–21d，同账号双设备各自独立 SKDM 并共享同一哨兵，51 断言） | — | — | 已满足 |

## D. 建议的推进顺序（按「价值 / 风险」）

> **Round 254 更新**：下列第 1–5 项**均已完成**（B9 `edited_at`、B7 评论全项、B5 非对称签名、B1 联邦 26 片、A1 已成表 30 个文件）。**当前真正剩余的只有第 6 类**，且各有明确前置条件：

| 剩余项 | 前置条件 | 性质 |
|---|---|---|
| A1 尾数（20 个单路由文件） | 无 | 纯收益但边际很低（每文件仅省 20–60 行），可最后一次扫尾 |
| B1 频道侧「关注对端」入口 | — | **已完成（含客户端 UI）**（`01c60240a`：`POST /api/channels/{chatId}/federation-follow`，授权先于功能开关；4 条 route 测试）。**客户端**：`ChannelFederationScreen`（频道主在群编辑页「联邦关注」进入）列出订阅者 / 我关注的（PENDING/ACCEPTED）+ 输入 actor URI 发起关注；`ChannelFederationPolicy` 纯逻辑 5 例 |
| B2 Matrix S2S | — | **本机可跑**：colima+docker+Synapse，`bash scripts/matrix-homeserver-e2e.sh` → 7 用例 / 0 失败 |
| B3 Mini App 客户端容器 | 最小容器已落地（同 host 导航白名单 + 页面→宿主最小 bridge）；宿主→页面通道待定 | 本机无真机 |
| B4 真单**文件**二进制 | **需 GraalVM native-image** | 本机未安装 |
| ~~B6 插件 WASM 沙箱实现~~ | ~~需选定运行时~~ **已选 Chicory 1.7.5（纯 JVM，零 JNI/零原生库）并实现内核** | 内核 11 条单测 + 干跑端点 4 条用例；**剩执行链** |
| C1/C2 真机 OIDC / UI 冒烟 | — | C2 **已在模拟器完成**（350/0）；C1 仍缺可回调浏览器 |

**结论**（Round 300 更正）：**模拟器可用**（`~/Library/Android/sdk/emulator`，AVD `kd2`/`kd3`/`matrixshots`/`test`），C2 已完成、C1 只剩浏览器环节；仍受环境限制的是 GraalVM（B4）、真实 homeserver（B2）、WASM 运行时（B6）。

## E. 接手前的三条硬规则（来自 `docs/rescue-final-report.md` §7）

1. **同一 Gradle 项目禁止并发构建**（会互相覆盖 `build/classes`，产生 `ClassNotFoundException` 假红）。
2. **全量测试由 lead / 主执行者单独跑**，子代理只做改码 + 定向测试；报告数字必须能追到 XML。
3. **三份文档同一指标必须同改**，以最近一次实跑 XML 为准；自查 `grep -c "<旧数字>" docs/*.md` 归零。

## F. 交接时的工程状态（Round 254 快照）

一次性核对命令（均在本机实跑通过）：

```bash
python3 scripts/check-doc-consistency.py     # 四份验收文档指标一致 + 关键章节齐备 → 全部通过
python3 scripts/check-string-parity.py       # zh=3206 en=3206 → parity OK
bash scripts/verify-fast.sh                  # 11 项结构性不变量 → 通过 11 项，失败 0 项
git merge-base --is-ancestor origin/Maodouchat_Matrix HEAD; echo $?   # → 0（分支已真实合并）
git status --short                            # → 空（工作区干净）
```

- **HEAD**：见 `git log --oneline -1`；远端 `origin/main` 与之同步。
- **全量门禁数字**：server 1637 / app 6400 / core 1475 / domain:core 6939 / matrix 81（1 skip）/ 真实 PG 26-73 / 真实 Redis 1-1 / 实网 e2e 51 断言 / parity 3206 / 自包含产物 4 行 PASS / 路由不变量 599·245·54。
- **新增门禁**（本轮次内落地，后续改动会自动被拦截）：`NonApiSurfaceRouteInvarianceTest`（**54** 条非 `/api` 公开面）、`scripts/redis-integration.sh`、`scripts/smoke-app-image.sh`、`scripts/check-doc-consistency.py`（已接入 CI `docs-consistency` job）。

### F.1 为什么 A2（`package` 声明迁移）没有就地做

- 实测范围：`bot/table/` **30 个文件**要改 `package`，而**333 处外部引用 + 385 处测试 import**；一次改动会横跨 import 面，编译/测试反馈循环每次 1–2 分钟，且容易把「目录即包」的既有约定与 Gradle/ArchUnit 门禁同时打破。
- **建议做法**：按子包分批（先 `table`，再 `parse`），每批只改一个目录 + 用 `compileKotlin`/`compileTestKotlin` + `:server:test` 定向门禁（`ServerArchitectureTest`、`ApiRouteSetInvarianceTest`）验证，再推进下一批。不要一次性全仓改。

## G. 下一批的现成配方（A1 批次 41 建议）

为避免接手者重新摸索，这里给出一份可直接照做的配方（与批次 34–40 完全同构）。

**候选路由（实测仍在手写文件中、且前缀高度一致）**：

| 路由 | 所在文件 | 共享前缀 |
|---|---|---|
| `POST /api/bot/sendChatAction` | `server/src/main/kotlin/com/maodouchat/server/plugins/bot/table/BotActionTable.kt` | 限流 → body/JSON → 成员校验 → 动作 |
| `POST /api/bot/logEvent` | `server/src/main/kotlin/com/maodouchat/server/plugins/bot/table/BotActionTable.kt` | 限流 → body/JSON → 成员校验 → 记录 |
| `POST /api/bot/deleteUpdates`（若仍在手写） | 同上 | 限流 → 成员校验 → 批量删 |

**步骤**：

1. 新建 `server/src/main/kotlin/com/maodouchat/server/plugins/bot/table/BotXxxTable.kt`（`Xxx` 为占位，实际文件见同目录 30 个表）：`XxxSpec(path, command, parse, execute, respond)` + `init` 校验（path 以 `/api/bot/` 开头、command 非空）+ `validateXxxSpecs(specs)`（path/command 唯一）+ 注册器 `configureXxxTableRoutes(specs, ...)`；注册器里对必需依赖做 `requireNotNull` 快速失败。
2. 把原 `routes/` 文件里的**每一条**分支逐字搬进 `parse`/`execute`/`respond`（错误码、文案、`logCommand` 4 参、响应键序都不许改）。
3. 删除已空的 `routes/` 文件；把 `assembly/` 里的调用改成直接注册新表（**若 assembly 文件变成纯委托，可在下一批一并删除，减少一层间接**）。
4. 门禁三连：
   - `ApiRouteSurfaceSnapshot`：**不变**（路由未增减）；
   - `ApiRouteSetInvarianceTest`：字面量基线按批递减（每模板化一条 −1）；
   - `RouteRegistrySplitTest`：登记新文件、移除已删文件。
5. 新增表测试 ≥5 条（spec 契约 / `init` 校验 / parse 缺参 / 唯一性）。
6. 验证：**定向**（新表测试 + 上面两道门禁 + `ServerAuthzSurfaceRouteTest`）→ 再由 lead 单独跑 `cd server && ../gradlew test`（**不要并发第二个 Gradle**）。

**已知坑（都踩过）**：
- 路由测试必须写 `application { moduleUnderTest() }; startApplication()`，否则所有路由 404（Round 103）。
- handler 里用**注入的** `baseUrlProvider()`，不要用全局 `ServerConfig.baseUrl`（Round 103）。
- 公开频道用户名要用 `seedChannel("...")` 且满足 `^[a-z0-9_-]{3,50}$`。
- 子代理只做「改码 + 定向测试」，全量由 lead 跑（Round 90 的教训）。

### A1 现状更新（Round 129 后实测）

批次 1–41 之后，`bot/routes/` 里**每个手写文件都已只剩 1 条** `/api/bot/*` 路由（例如 `BotWebAppVerifyRoutes.kt`、`BotPollSendRoutes.kt`、`BotPollQuizSendRoutes.kt`、`BotPollEditOpsRoutes.kt`、`BotMessagingCommandRoutes.kt` …），不再存在「一个文件串十几条同构路由」的样板。

因此 **A1 的性价比已显著下降**：这些路由的前缀/守卫/错误码各不相同，把它们塞进表里通常只省 20–60 行，却要承担「改动形状」的风险。建议：

- 若目标是**减少文件数**：优先做 **A2（`package` 声明迁移）**，一次性解决「目录即包」的约定问题；
- 若目标是**功能**：直接做 B1/B3/B5；
- 只有在顺手改某条路由时，才把它并入合适的表（顺手收敛，不为收敛而收敛）。

### A2 第二批（`bot/table`）失败复盘（Round 132）

我尝试用「全局符号表 + 自动补 import」的脚本一次性迁移 `bot/table`，**结果失败并已 `git checkout` 完整回滚**（HEAD 仍干净，编译通过）。原因值得记下来：

1. **符号表被污染**：脚本用行首正则提取「顶层声明」，但它也会命中缩进异常的行与注释/字符串里的伪声明，于是把 `ByteArray`、`InetAddress`、`Invalid` 这类 **JDK/Kotlin 标准库或其它子包的符号**误判为「`plugins` 包下的声明」，进而生成了 `import com.maodouchat.server.plugins.ByteArray` 这种荒谬导入（共误加 **1175** 条），把多个文件的 import 块写坏。
2. **影响面判断正确但方法不对**：`bot/table` 确实有 **333** 个外部引用文件，但正确做法不是「全局扫描补 import」，而是**像 `bot/parse` 试点那样**：先用编译器的 `Unresolved reference` 精确报错驱动补 import（parse 试点正是这么收敛的，最终只补了 214 处 + 3 个跨包符号）。

**结论与建议**：
- `bot/parse`（已合入 `8dfe13a89`）证明了「改 package + 编译报错驱动补 import」这条路可行；
- `bot/table` 应沿用同一方法：**先只改 package，不做全局扫描**，然后反复 `compileKotlin` → 按报错逐条补 import，直到通过；预计需要 3–6 轮编译（每轮 ~40–90s），不要试图一次到位。
- 不要用「全局符号→包」映射做批量 import：标准库类型名会与业务符号重名，且行首正则无法可靠区分顶层声明。

### A2 第二批（`bot/table`）二次尝试结论：**收益不足以抵消成本，暂缓**（Round 133）

第二轮改用「只改 package + 编译器 `Unresolved reference` 逐轮驱动补 import」的方法（比 Round 132 的全局扫描安全得多），过程数据如下：

| 阶段 | 结果 |
|---|---|
| 改 package | 30 个文件 |
| main 补 import | 3 轮编译收敛：66 → 49 → 17 → 2 条，最终 **`compileKotlin` 通过** |
| 测试补 import | 批量重写 **385** 处测试 import 后，`compileTestKotlin` 报 **4478** 条 unresolved，两轮修复只降到 4466 |
| 处置 | **`git checkout` 完整回滚**，`compileTestKotlin` 恢复 BUILD SUCCESSFUL |

也就是说：main 侧可以收敛（说明方法可行），但**测试侧**因为大量测试直接以 `com.maodouchat.server.plugins.<符号>` 形式导入表符号、且存在同名符号分散在多个包，机械重写会把它们指向错误的包，引发雪崩式错误。

**结论**：`bot/table` 的 `package` 迁移**暂缓**，理由是可核实的成本数据——30 个文件换来 333 个 main 文件 + 385 处测试 import 的改动面，且测试侧需要**逐个按语义**核对（无法脚本化）。相比之下，同样的时间投入在 B1/B3/B5 这些用户可感知的愿景上收益更高。

如果将来仍要做，建议路径：先给 `bot/table` 的符号做一次**人工清单**（155–182 个顶层符号，按"仅表内部使用 / 被 routes 使用 / 被测试使用"分类），只为"被外部使用"的那部分建 import 映射，测试侧按模块分批改并每批跑定向测试。

### ~~B7/B8 之间的缺口：`payloadRef` 子类型客户端未消费~~ **已闭合**

> **更新**：这一节记录的是 Round 149 的实测结果，**现已不成立**——`core` 增加了 `SyncPayloadRef` 常量，
> 客户端 `AppSyncEventListener.conversationSubtype(payloadRef)` 已按子类型映射，且
> `scripts/check-event-kind-alignment.py` 在 CI 强制这些字符串与服务端 `UserEventPayloadRef` 逐字对齐（改名即红）。
> 下面的原始记录保留作历史，但**不要**据此认为该缺口仍存在。复跑 `grep -rn "membership_changed\|metadata_changed" app/src/main/java core --include='*.kt'` 现在有 4 处命中。

#### 原始记录（Round 149）

服务端 `UserEventKind` 旁定义了一组 `payloadRef` 外部契约常量（`membership_changed` /
`metadata_changed` / `presence`），KDoc 原写「客户端可通过 payloadRef 区分事件子类型」。实测：

```bash
grep -rn "membership_changed\|metadata_changed" app/src/main/java core --include='*.kt'
# → 无任何命中
```

也就是说**这些子类型只在服务端存在**，`core` 没有对齐常量，客户端也没有按 `payloadRef` 分支处理。
注释已改为明确区分「协议能力」与「客户端已实现」，避免下一位维护者误判。

**进度**：第 1、2 步已完成（`SyncPayloadRef` 已加、门禁已扩为 `PAIRS` 表驱动并有负向实测），
第 3 步已评估并**决定不做**（`b9221eec2`→本轮）：会话列表走 Room `Flow`、会话内容靠快照失效，
额外按子类型做缓存失效是多余代码；子类型当前只进入调试日志（`conversationSubtype`）。
1. ~~core 新增 `SyncPayloadRef` 常量对象~~ ✅
2. ~~对齐门禁扩展到第二组~~ ✅
3. 客户端在 `AppSyncEventListener` 里按 `payloadRef` 分支：成员变更→失效会话快照（与 `CONVERSATION` 同款轻量刷新）、`presence`→已有处理路径。

### B8 接线受阻于架构（Round 169 实测）

原本计划「在客户端频道发帖成功后调用 `ChannelPostMirrorCoordinator`」。实测：

```bash
grep -rn "ChatType.CHANNEL" app/src/main/java --include='*.kt'   # → 无命中
grep -rn "fun sendChannelPost\|channelPost" app/src/main/java   # → 无命中
ls app/src/main/java/com/maodouchat/ui/screen/chatdetail | grep -i channel
# → ChannelCommentsController.kt / ChannelCommentsSheet.kt（只有「评论」UI）
```

**结论**：客户端没有「频道发帖」界面——频道帖子由 **bot / 服务端** 以 service message 发布（`ServiceMessages`），
因此**不存在可挂接的客户端发帖成功点**。这就解释了为什么 B8 只剩"接线"却一直没接。

**两条可行路径（都需重新定义需求）**：
1. **bot 侧镜像**：bot 在向频道发帖后，用**自己的群消息通道**向绑定的讨论群发一条普通消息（bot 有该群的发送权限时可行）；
   注意群是 E2EE，bot 若是群成员则走正常客户端加密路径，服务端不能代为加密。
2. **客户端手动入口**：在帖子详情里加「分享到讨论群」，由**用户**触发、走正常群消息发送（不自动、不骚扰）。

在此之前，`ChannelPostMirrorCoordinator`（决策层 + 执行层，共 12 条测试）保持"已就绪但无调用方"的状态，
并在其 KDoc 中注明这一点——**不要**为了"接线"而虚构一个不存在的发帖回调。

**决策（Round 177，自主裁定）**：选 **路径 ②「客户端手动分享到讨论群」**，理由三条：
1. 路径 ① 需要「bot 拥有该讨论群发送权限」这条链路，而当前 bot 与讨论群成员关系没有做任何授权模型——放开它等于给 bot 一个新的越权面；
2. 自动镜像会在群里产生**用户没有主动要求**的消息，与「默认关闭、不骚扰」的一贯原则冲突；
3. 手动入口可以**复用已有的一切**：`ChannelPostDiscussionMirrorPolicy`（决策+文案，已 8 条测试）+ `ChannelPostMirrorCoordinator`（执行+吞异常，已 4 条测试）+ 现有群消息发送通道，**无需新协议、无新表、无迁移**。

**实现大纲（下一步就按这个做，约半小时）**：
0. **前置（Round 183 实测发现）**：客户端**没有**「频道→讨论群绑定」的 API client，需先新增一个调 `GET /api/channels/{chatId}/discussion-group`（服务端已有，`ChannelDiscussionRoutes.kt:76`）的客户端并解析绑定；
1. 在 `ChannelCommentsSheet.kt` **标题行（128–150 行）右侧**加「分享到讨论群」图标按钮（样式照抄同文件 356 行的 `IconButton`）；**注意该 sheet 目前不持有帖子正文**，需由调用方传入 `postPreview` 与 `discussionGroupId` 两个新参数（仅当 `ChannelPostDiscussionMirrorPolicy.decide(...)` 返回 `Mirror` 时可见，即：频道已绑定讨论群 + 有正文预览）；
2. 点击 → 调 `ChannelPostMirrorCoordinator.onPostPublished(preview)`；
3. 设置项**不需要**（手动入口本身就是"用户已同意"），因此也**不会**出现"开关无效"的假象；
4. 中英文案各 +2（按钮、成功提示）、跑 parity；
5. 测试：按钮可见性由 policy 决定（两态）+ 点击后调用一次（用假 sender）。

## H. 剩余项开工前置条件（一张表看清"为什么还没做"）

| 项 | 开工前置条件 | 预估 | 是否受本机环境限制 |
|---|---|---|---|
| **B8 手动分享入口** | 无外部依赖（决策已定、策略/执行层已就绪、UI 插入点已定位） | ~30 分钟 | ❌ 否 |
| **B1 联邦 S2S 投递** | 无外部依赖（协议已定：HTTP Signature 验签 → Follow/Accept → delivery 重试） | 2–3 轮 | ❌ 否 |
| **B2 Matrix S2S** | 需可连的真实 homeserver 或可选 federation 测试床 | 3–4 轮 | ⚠️ 部分（无 homeserver 只能做静态约定） |
| **B3 Mini App 客户端容器** | 最小容器已落地（同 host 导航白名单 + 最小 bridge）；剩宿主→页面通道 / 真机验证 | 1 轮 | ⚠️ 部分（无真机） |
| **B4 真单文件 native-image** | **需安装 GraalVM** | 1–2 轮 | ✅ 是（本机未装） |
| **B6 插件 WASM 沙箱** | ~~需选定 WASM 运行时~~ **已完成**：Chicory 纯 JVM，无原生库 | — | ✅ 内核 + 干跑端点；执行链另计 |
| **C1 真机 OIDC E2E** | 需可回调的浏览器 + 可控 IdP | — | ⚠️ 部分（模拟器已有，缺浏览器/IdP） |
| **C2 真机 UI 冒烟** | 无 | — | ❌ 否（**已在模拟器完成 350/0**） |

**结论**（Round 300 更正）：模拟器可用后，**C2 已完成**；仍受环境限制的是 GraalVM（B4）、真实 homeserver（B2）、WASM 运行时（B6），以及 OIDC 所需的可回调浏览器。

**最终接线配方（Round 186 实测确认，可直接照做）**：
- `ChatDetailViewModel.sendMessage(...)` **只能发到当前会话**，不能用作镜像发送 → 必须用**门面**：
  `ChatDetailAccess.conversationCommandFacade().send(SendMessageCommand(conversationId = 讨论群 id, content = ContentPayload(text), idempotencyKey = UUID))`；
  证据：`ConversationCommand.kt:7` 的 `SendMessageCommand(conversationId, content, idempotencyKey)` 接受任意会话 id；
- 因此 `ChannelPostMirrorCoordinator` 的 `sendGroupMessage` 参数应当这样实现：
  `sendGroupMessage = { groupId, text -> runCatching { facade.send(SendMessageCommand(groupId, ContentPayload(text), UUID.randomUUID().toString())) }.map { }`；
- 绑定查询用本轮新增的 `HttpChannelDiscussionApiClient`（`getBinding(token, channelId)`）；
- 可见性 = `ChannelPostDiscussionMirrorPolicy.decide(mirrorEnabled = true, discussionGroupId = binding.groupId, postPreview = commentMessage.parsedContent(), senderIsChannelAdmin = true, translate = { … }) is Mirror`
  —— **手动路径把 `senderIsChannelAdmin` 传 true**：用户已主动点击，管理员门不适用于"分享"这一动作（该门是为自动镜像设计的防滥用条件）；
- 文案用新增的 `channel_post_mirror_text`（占位符 `{preview}`），`translate = { key -> context.getString(R.string.channel_post_mirror_text) }`。

**B1 最后一块的落地配方（Round 205 实地勘察）**：本仓迁移**不是 Flyway SQL**，而是 Kotlin + Exposed：

- 位置：`server/src/main/kotlin/com/maodouchat/server/db/migration/DatabaseMigrations.kt`（总入口），
  具体建表在各 `SchemaMigration*.kt`（例：`SchemaMigrationMessaging.kt` 的 `migrateMessagingV2RecordClasses()`）；
- 因此「队列表」需要三步：
  1. 在 `db/` 下加一个 Exposed `Table` 对象（列：`id`、`inbox_uri`、`activity_id`、`payload`、
     `attempts`、`next_attempt_at`，并对 `(inbox_uri, activity_id)` 建**唯一索引**以保证幂等）；
  2. 写 `migrateFederationDeliveryQueue()`（`SchemaUtils.create` + 唯一索引），在 `DatabaseMigrations` 顺序里调用；
  3. 加一个 `DbActivityPubDeliveryQueue(queue: Database)` 实现 `ActivityPubDeliveryQueue`（四个方法均为一条 SQL），
     并用既有的 `postgresIntegrationTest` 标签补一条真库用例（参照 `PostgresMigrationMatrixTest` 的写法）。
- 写完后 `InMemoryActivityPubDeliveryQueue` 保留给测试，KDoc 已写明它「仅单实例可用」。

**定时调度：已完成**——`Routing.kt` 在 `aiSummaryCleanupScope` 里起了 `while (isActive) { service.pumpDeliveries(); delay(FEDERATION_PUMP_INTERVAL_MS) }`，随 `ApplicationStopped` 一并取消；单轮异常只记日志不退出循环。

**最后一段接线：已完成（不是待办）**。`AuthRoutesAssembly.kt` 已传
`inboxProcessor = federationService?.inbox()` 与 `onFollowAccepted`；`Routing.kt` 在
`FEDERATION_INBOUND_ENABLED` 为真时构造 `ActivityPubFederationFactory.build(...)`（含
`DbActivityPubDeliveryQueue` + `ActivityPubHttpSender` + worker）并在同一 scope 里起
`pumpDeliveries()` 循环。**因此"默认 501"只发生在开关关闭时**，是刻意的诚实降级，不是缺接线。
下面三步留着当**历史设计记录**（它们描述的就是上面这段代码）：

1. 构造 `DbActivityPubDeliveryQueue()` + `ActivityPubHttpSender(...)`（keyId 用 `FederationActorKey` 的派生密钥 id、
   `post` 接到项目既有 HTTP 客户端）+ `ActivityPubDeliveryWorker(...)` → `ActivityPubFederationService(...)`；
2. 把 `federationService.inbox()` 作为 `inboxProcessor` 传进上面这次调用；
3. 起一个周期性循环调 `pumpDeliveries()`，并加开关 `FEDERATION_INBOUND_ENABLED`（默认 false）。

注意：`DbActivityPubDeliveryQueue` 每个方法各自开事务，因此**必须在 DB 初始化完成后**才允许 `pumpDeliveries()` 被调用。

**接线前的两个未确认点——Round 214 已确认**：
1. **私钥可得**：`FederationActorKey.deriveKeyPairFromSeed(seed: ByteArray): KeyPair`（`internal`，`FederationActorKey.kt:66`）返回标准 JDK Ed25519 `KeyPair`，`privateKey` 可直接传给 `ActivityPubOutboundSigner`；
   种子由 `HKDF-SHA256(salt="maodou-federation", info="actor-ed25519-seed")` 从 `JWT_SECRET` 派生（同文件内已有实现）。
2. **HTTP 可注入**：项目用 **Ktor client**（`AiGatewayService.kt:117` 的 `HttpClient(CIO)` 即范例），因此
   `post` 可写成 `suspend (uri, headers, body) -> Int`，内部 `client.post(uri) { headers.forEach { ... }; setBody(body) }.status.value`。

结论：最后 20 行接线**不再有未知**，只差一次编码 + 编译。**代码已写成可照抄补丁**：`docs/b1-wiring-patch.md`（含三步验收；Round 217 又补 `ActivityPubKeyFetcher` 填掉最后一处"待写代码"，现**补丁可整体照抄**）。
