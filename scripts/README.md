# scripts/ 脚本说明

本目录包含 39 个脚本（不含本文件），按用途分为四类。

## 1. CI 门禁（`.github/workflows/ci.yml` / `release.yml` 调用）

| 脚本 | 职责 |
|---|---|
| `check-brand-terminology.py` | 产品用语（品牌/术语）闸门 |
| `check-nav-registration.py` | 检查导航路由是否已注册 |
| `check-app-update-gates.py` | 检查应用更新发布门禁与对应单测是否存在 |
| `check-string-parity.py` | 检查 `values/` 与 `values-en/` 字符串名是否一致 |
| `two-device-http-e2e.sh` | 双设备真 HTTP E2E |
| `rehearse-pg-restore.sh` | PG 恢复演练 |
| `release-prev-tag.sh` | 选「上一个正式版 tag」（版本号严格小于当前版本、排除预发布），给 `release.yml` 生成变更日志用 |
| `test-release-prev-tag.sh` | `release-prev-tag.sh` 的回归测试，防止选到正在发布的 tag 本身导致变更日志为空 |

## 2. 生产运维（凭据相关，CI 不跑）

| 脚本 | 职责 |
|---|---|
| `status.sh` | 查看生产部署状态（服务、健康检查、版本与备份），只读 |
| `verify-production-topology.sh` | 生产拓扑静态检查（`--live` 才做真实探测） |
| `backup-production.sh` / `restore-production.sh` | 生产库备份/恢复（CI 只做 `bash -n` 语法检查） |
| `deploy.sh` / `update.sh` | 部署/更新（需线上凭据） |
| `deploy.ps1` | Windows 侧部署入口 |

## 3. 本地开发工具

| 脚本 | 职责 |
|---|---|
| `qa-ui.py` | 真机 UI 检查（`dump`/`shot`/`tap`/`text`/`log`/`start`） |
| `use-jdk21.sh` | 将 `JAVA_HOME` 设为 JDK 21（需用 `source` 执行，避免系统高版本 JDK 导致 Kotlin DSL 报错） |
| `webrtc-sync-native.sh` | 把 WebRTC 原生 `.so` 同步到服务端 resources，供客户端按需下载 |
| `admin-e2e.mjs` / `developer-e2e.mjs` / `website-e2e.mjs` / `preview-server.mjs` | Node 侧 E2E / 预览服务 |

## 4. 一次性历史脚本（已归档，请勿复用）

以下脚本为早期特定重构留下的记录，包含旧路径或行号硬编码，当前不可直接运行。如需类似功能请重新编写。

| 脚本 | 当时的用途 |
|---|---|
| `_bracecheck.py` | 花括号配平检查 |
| `_gp_esc.py` | 给 `GroupPlayPolicy` 注入转义 helper（含 Windows 绝对路径硬编码，已失效） |
| `_gp_extract.py` | 从 `ChatDetailViewModel` 抽 GroupPlay 块（硬编码行号 5150–6871） |
| `final_cdvm.py` / `fix_final.py` | ChatDetailViewModel 收尾改写 |
| `fix_batch2.py` / `fix_batch3.py` | 批量修复 |
| `fix_chatdetail.py` | ChatDetail 编译修复 |
| `fix_compile.py` | 编译错误修复 |
| `fix_screen_calls.py` | screen 调用点修复 |
| `fix_settings.py` | settings 修复 |
| `shrink_launcher_foreground.py` | launcher foreground 收缩 |
| `split_api_models.py` | 拆分 api models |
| `write_chatdetail.py` | 写回 ChatDetail |
| `run_final_tests.bat` | Windows 侧最终测试（已无引用） |

> 以上共 15 个文件，无 CI、构建或源码引用，仅作历史保留。

## 5. Git pre-push 钩子（新 clone 需启用一次）

`.githooks/pre-push` 会在推送前运行 `:app:lintDebug`，失败时中止推送。

`core.hooksPath` 属于本地 Git 配置，克隆仓库后需手动执行一次：

```bash
git config core.hooksPath .githooks
```

### 说明

平时本地开发通常只跑单元测试与服务端测试，容易漏掉 Android Lint，等到 CI 阶段才报错。通过 pre-push 提前运行 `lintDebug` 可以在推送前拦截问题。

热缓存下耗时约 1 秒，冷缓存约 3 分钟。如确需跳过，可使用 `git push --no-verify`。
