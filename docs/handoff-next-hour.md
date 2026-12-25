# 接手者第一小时（Maodouchat 复核整改续做指南）

> 目的：让下一个执行者在 **60 分钟内**把状态摸清、把环境跑起来、并知道下一步该写哪段代码。
> 所有命令都在仓库根目录执行；每步都给了「预期输出」，对不上就说明环境或代码已变。

## 0–5 分钟：确认状态自洽

```bash
bash scripts/verify-fast.sh
```

预期：`通过 20 项，失败 0 项`，退出码 0。它检查（12 项）：工作区干净、文档一致性（含 12 条「已退役陈述」黑名单）、zh/en string+plurals parity、事件契约对齐、Gradle 模块数=4、bot 表文件≥27、非 `/api` 冻结集=54、Matrix ancestry=0、CI 四个 job 可解析、**联邦入站默认关闭**、**真实依赖用例仍在**、**维护模式全局写拦截仍生效**（后三项防止"门禁被悄悄清空"、"联邦被误开启"与"维护模式变成摆设"）。

任何一项 FAIL 都会打印具体原因与取代事实——**先修它，再往下走**。

## 5–15 分钟：读三份文档（不要全读）

| 顺序 | 文档 | 只看什么 |
|---|---|---|
| 1 | `docs/rescue-index.md` | 导航表：想知道什么 → 打开哪份 |
| 2 | `docs/rescue-acceptance-matrix.md` §A–§H | 复核 7 条意见的**逐条状态 + 证据提交号** |
| 3 | `docs/rescue-roadmap.md` §A–§G | 还剩什么、S/M/L 估算、**§G 下一批的现成配方** |

其余（`rescue-final-report` / `status-report` / `progress`）按需查，不要通读。

## 15–35 分钟：跑一次真实门禁（选一个）

```bash
# A. 只要服务端逻辑（约 20 分钟，本仓最慢的门禁）
cd server && ../gradlew --stop && ../gradlew test testSharedJvm   # 预期 368+36 suites / 1637 tests / 0 fail

# B. 只要客户端（约 3 分钟）
./gradlew :app:testDebugUnitTest                        # 预期 550 suites / 6400 tests / 0 fail / 1 skip

# C. 真库（本机 PG16 常驻 5432；**不需要 docker**）
cd server && POSTGRES_TEST_DATABASE_URL="jdbc:postgresql://127.0.0.1:5432/maodouchat_test?user=$(whoami)" \
  ../gradlew postgresIntegrationTest      # 预期 26 suites / 73 tests / 0 fail

# D. 只要协议闭环（约 1 分钟，最划算）
bash scripts/sync-http-e2e.sh                           # 预期 passed=51 failed=0
```

**注意**：同一 Gradle 项目**禁止并发构建**（历史上因此产生过假红）。

**server 测试有两个桶（Round 197 实测）**：名字命中 `pureTestSuffixes` 的纯逻辑测试由 **`testSharedJvm`** 跑、并从 `test` 中被排除。所以对这类测试执行 `../gradlew test --tests '...PolicyTest'` 会报 **"No tests found"**——不是测试不存在，是跑错了任务。用 `../gradlew testSharedJvm --tests '...'` 或直接 `testSharedJvm --rerun-tasks`。

## 35–50 分钟：确认「下一步做什么」

按价值排序（`docs/rescue-roadmap.md` 有权重）：

1. **B8 手动分享入口**（最小、最完整，**决策已定**）：走「客户端手动『分享到讨论群』」，不做 bot 自动镜像（理由见 roadmap B8 决策段）。`ChannelPostDiscussionMirrorPolicy`（8 条测试）+ `ChannelPostMirrorCoordinator`（4 条测试）都已就绪，**不需要设置项**；只需在帖子详情/评论面板工具区加按钮（可见性由 policy 决定）→ 点击调 `onPostPublished(preview)` → 中英 +2 → 两态可见性 + 调用一次的单测。约半小时。
2. **B1 联邦 S2S 投递**：`/ap/channels/{u}/inbox` 目前诚实返回 501；下一步是 HTTP Signature 验签 + Follow/Accept + delivery 重试。设计约束见 `docs/rescue-roadmap.md` B1。
3. **B6 插件 WASM 沙箱**：`docs/plugin-wasm-sandbox-design.md` 已给出威胁模型、运行时选型与四项必验要求，落地顺序五步。

明确**不要**先做的两件：
- **A2 的 `bot/table` package 迁移**：实测 30 文件 vs 333 外部引用 + 385 处测试 import，测试侧会雪崩（4478 条 unresolved），已回滚并暂缓（复盘在 roadmap A2）。
- **B4 真单文件**：本机未装 GraalVM，做不了就别写"已完成"。

## 50–60 分钟：改代码前先立三条规矩

1. **全量测试只由一个人跑**，子代理只做「改码 + 定向测试 + 报 XML 数字」；
2. **改完指标立刻全仓 grep 旧值**（本会话 6 次踩到"数字对了、某处旧快照没同步"），然后跑 `check-doc-consistency.py`；
3. **不要把"测试通过"当完成**：测试通过只证明不回归，不证明功能存在。功能存在要有**可复跑的命令或实跑输出**作证（例如 e2e 的 51 条断言打印）。

## 交接状态速记

> **这一节长期落后于代码**（写的时候是 6/7、B1/B2 未做、门禁 6 道）。**以 `docs/rescue-index.md` 为准**；
> 下面已按当前仓库状态校正。

- 必需缺陷：**7/7 全部闭环**（每条有可复跑命令，见 `rescue-final-report.md` §1）
- 愿景：B5 ✅ 全链路、B7 ✅ **含 @提及**、B8 ✅ **已接线**（讨论群镜像）、
  B1 ✅ **含入站/出站/队列/worker/投递循环**、**B2 ✅ 跨实例身份映射（最小可用）**、
  B6 🟡 **沙箱内核 + 管理员干跑端点已落地，执行链未做**
- 仍缺：**B4 真 native 单二进制**（需 GraalVM）、**B6 执行链**；Mini App 客户端容器已落地最小版（WebView + initData fragment 注入 + 同 host 导航白名单），仍缺 `postMessage` bridge
- 门禁：快检 **20** 项 + 活性自检 **9** 例 + 现实对账 **14** 项 + 验收 **15** 阶段
  （已接入 5 个 CI job；一键 `bash scripts/verify-all.sh`）
