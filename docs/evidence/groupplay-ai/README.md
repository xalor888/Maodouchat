# 群玩 / AI 证据索引（2026-12-02）

基线：`origin/main` @ `ba747a3f6`；分支 `qa/groupplay-ai-audit`。

| 文件 | 内容 |
|---|---|
| `api-group-play-matrix.txt` | 投票 / 接龙 / 打卡 / PK 的双账号 API 全矩阵，含 403/400 与票数、顺序、连续天数 |
| `api-zero-vote.txt` | 0 票列表（`counts:[0,0,0]`、`totalVoters` 缺省）与 2/10/12/13 选项边界 |
| `api-outsider-writes.txt` | 非群成员对投票、接龙、打卡、PK 的写操作全部被拦截；非成员投票后票数仍为 0 |
| `ai-backend-probe.txt` | 服务端无 `/api/ai/chat`、宿主无 OPENAI/ANTHROPIC key、设备侧无 provider 的检查 |
| `ai-error-copy-red.txt` | AI 错误分类缺 `DISABLED` / `PROVIDER_MISSING` 时的编译红灯 |
| `ai-error-copy-green.txt` | 补上两类后的 `:domain:messaging:test` 绿灯 |
| `groupplay-code-leak-red.txt` | `polls_disabled` 被用户横幅直出的失败断言 |
| `groupplay-code-leak-green.txt` | 中央过滤后 `GroupPlayResponseTest` / `GroupPlayErrorPolicyTest` / fuzz 全绿 |
| `ci-check-caps.txt` | `check_caps.py`：`entries=54 mismatches=0` |
| `ci-unit-test.txt` | `:app:testDebugUnitTest`：5335 tests / 0 failures |
| `ci-lint.txt` | `:app:lintDebug`：`BUILD SUCCESSFUL`，21 warnings |
| `ci-assemble.txt` | `:app:assembleDebug`：`BUILD SUCCESSFUL` |
| `ci-domain.txt` | `:domain:messaging:test` + `:domain:groups:test` 全绿 |

原始日志均未包含 JWT、refresh token 或密码。模拟器 `emulator-5554` 在本次截图阶段被另一 worker 占用（11:38:24 仍有触摸输入、停留在 Post details），因此**没有 UI 截图**；群玩结论来自真实 `localhost:8080` API + 代码路径核对，AI 结论来自静态审计 + 离线单测。
