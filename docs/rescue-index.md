# 复核整改文档索引（先读这页）

> 仓库里与「复核整改」相关的文档共有五份，用途不同。按需求查表，不要从头到尾读。

| 你想知道 | 打开这个 | 说明 |
|---|---|---|
| **复核的每条意见现在是什么状态、证据在哪** | `docs/rescue-acceptance-matrix.md` | A Phase 2 / B Phase 4 / C OIDC / D 生产库 / E 愿景 / F Matrix 分支 / G 测试门禁 / H 已知不稳定 / **I Net LOC 账目**。每条都给「状态 + 证据提交号 + 可复核命令」 |
| **7 条必需缺陷的最终结论 + 全量门禁数字** | `docs/rescue-final-report.md` | §1 逐条结论、§2 统一时点全量门禁、§3 本轮自身错误、**§4 未完成项（§4.2 逐项状态 / §4.3 「证明未做」的四条命令）**、§5 规模账目、§5.1 路线指针、§6 最小核对路径、**§7 协作与验证纪律**、§8 里程碑 |
| **还剩什么没做、怎么排期、接手要注意什么** | `docs/rescue-roadmap.md` | A 结构尾数 / B 愿景 / C 验证缺口 / D 推进顺序 / E 硬规则 / **F 交接状态与一次性核对命令**；每项标 S/M/L 与可验收标准 |
| **当前实测数字看板（会被持续刷新）** | `docs/rescue-status-report.md` | §1 代码规模、§2 **只给命令、不抄数字**（数字统一在 final-report §G，并由检查器与现实对账）、§4 仍未完成 |
| **逐提交历史（谁在哪个 commit 做了什么）** | `docs/rescue-progress.md` | 按提交倒序，含每批的改动摘要与测试数字 |

## 检查器一共守什么（`check-doc-consistency.py`）

一页看完，免得以为"改了文档没人管"：

| 族 | 守的内容 | 失败时 |
|---|---|---|
| **跨文档同值** | 同一指标在五份验收文档里必须同值（测试数 / 路由数 / 断言数 / parity / 表与文件计数 / 文件行数 / Net LOC）| 报"取值冲突"并列出各文档的值 |
| **现实对账（项数由检查器自报）** | 上面这些里能直接与产物/源码比的那些：五套 JUnit XML、`check-string-parity.py` 的输出、`/api` 运行时与非 `/api` 两组冻结集合、`/api/bot/*` 条数、`bot/table` 与 `bot/routes` 的磁盘计数、三大重构文件 `wc -l`、Net LOC 的 `git diff --shortstat` | 报"文档写 X、实测 Y（**文档之间一致 ≠ 与现实一致**）" |
| **轮次号禁令** | 状态报告里不许出现 `Round N`（轮次每轮都变，写进去必过期）| 直接失败 |
| **§6 注释禁令** | 最终报告 §6（复核者照敲的那节）行尾注释不许写 `N PASS` / `N 个阶段` / `N / N` —— 一律指向 §2 | 直接失败 |
| **章节齐备** | 五份文档各自必须含指定章节（防止有人重构文档时把关键表删掉）| 报缺章 |

**覆盖面会自报**：结论行会打印 `含全部现实对账 N 项，无跳过`（N 由脚本数出来，文档不写死） 或 `跳过了 N 项：…`——
CI 里没有测试产物时后者会出现，**这代表"这次验得比平时少"，不是通过**。

## 支撑证据（不是主张，是实跑产物）

| 文档 | 内容 |
|---|---|
| `docs/sync-http-e2e-evidence.md` | Phase 4 实网 e2e 的**完整实跑输出**（51 断言）：设备绑定、分页/续拉、PRESENCE、Bot 消息、E2EE 密文与解密回环、群哨兵 O(1) 扇出、群接收侧解密、多设备游标、同账号双设备同群 |
| `docs/stories-e2e.md` | 文字与图片 Stories 的端到端数据流：迁移 v23/v26/v27、API、图片存储与实时隐私鉴权、查看者列表与表情回应、隐私/密友/拉黑、过期/孤儿/注销清理、实时刷新、客户端离线缓存与选图/查看，以及视频/语音/举报/审核等明确未完成边界 |
| `docs/topics-e2e.md` | 群聊 Topics 的端到端数据流：迁移 v24/v25、元数据 API、角色/禁言/关闭权限、话题内直发与原子归属、话题级未读/已读与用户隔离同步、实时刷新、客户端权限位与离线缓存，以及不改 E2EE 线格式的边界 |
| `docs/plugin-wasm-sandbox-design.md` | 插件 **WASM 沙箱**：设计稿（威胁模型、运行时选型、零能力模型、4 个宿主函数、熔断与静默降级、五步落地顺序）**＋已实现的内核**（`plugins/wasm/PluginWasmSandbox.kt` + `PluginWasmPolicy.kt`，11 条单测）。**已有一个生产消费方**：管理员干跑端点 `POST /api/plugins/wasm/dry-run`（`auth-jwt` + `AdminAccess.isAdmin`，10/min 限流，按**解码后字节**判 512KB，审计 `PLUGIN_WASM_DRY_RUN`）；**仍未做**的是"插件清单 → 加载 → 执行"这条链（路线图 B6） |
| `docs/single-artifact.md` | 自包含产物（jpackage 236MB 内置 JRE）的构建命令、lite 档启动方式、与「真单文件」的差距 |

## 可复跑的检查脚本

| 脚本 | 作用 |
|---|---|
| `python3 scripts/check-doc-consistency.py` | 五份验收文档的指标必须同值 + **其中一批直接与产物/源码对账**（五套 JUnit XML、字符串 parity、两组冻结路由集合、`bot/table` 与 `bot/routes` 的磁盘计数、三大重构文件行数、Net LOC）——**具体项数由检查器在结论行自报，本文不写死**（写死必过期：这里曾写「11 项」而当时已是 14 项）；另禁状态报告写轮次号 + 校验关键章节齐备（已接入 CI `docs-consistency` job）；**结论行会明说覆盖面**（有跳过时打印「跳过了 N 项」） |
| `python3 scripts/check-string-parity.py` | 中英字符串 name parity（当前 3533 = 3533（含 plurals）） |
| `bash scripts/sync-http-e2e.sh` | Phase 4 实网端到端（当前 51 断言；`E2E_REBUILD=1` 重建服务端产物） |
| `bash scripts/redis-integration.sh` | 真实 Redis 集成（自动起临时实例或复用 `REDIS_TEST_URL`） |
| `bash scripts/smoke-app-image.sh` | 自包含产物冒烟（先 `cd server && ../gradlew jpackageImage`） |

## 一条命令看全貌

```bash
cd /Users/xalor/Documents/Maodouchat
git log --oneline -1                                   # 当前 HEAD
git status --short                                     # 应为空
bash scripts/verify-fast.sh                            # 11 项结构性不变量，应「通过 11 项，失败 0 项」
python3 scripts/check-doc-consistency.py               # 文档口径一致
python3 scripts/check-string-parity.py                 # parity OK
git merge-base --is-ancestor origin/Maodouchat_Matrix HEAD; echo $?   # 0 = Matrix 分支已合并
```
