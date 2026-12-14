# main 合并后编译守卫

## 问题

`.github/workflows/ci.yml` 顶部是：

```yaml
concurrency:
  group: ci-${{ github.ref }}
  cancel-in-progress: true
```

`push` 与 `pull_request` 共用同一个组，组键只按 ref（main）区分。冲刺期每几分钟就合并一个
PR，每次合并都会用新 run 取消上一个还没跑完的 main run：

```sh
gh run list -R xalor888/Maodouchat --branch main --workflow CI --limit 60
```

2026-12-14 实测结果：**57 cancelled / 2 success**，最后一次 success 是 `deee3d055`
（2026-12-14T10:40:52Z）。此后合并了 25+ 个 PR，main 没有任何一次跑完的 CI，「main 是否可编译」
长期是未知数，并且已经两次靠人工撞出 main 编译红（`stagedIdempotencyMap` 被删除符号、
server suspend 链）。

## 方案

新增独立 workflow `.github/workflows/main-compile-gate.yml`，**不改 `ci.yml`**。

理由：四门（Server / Android / Android Instrumented / Docker Compose Config）是合并铁律，
任何对 `ci.yml` 的改动都有改变其触发或结论语义的风险；新 workflow 只加门、不碰门。
代价只是多一个 workflow 文件，收益是四门的行为可以逐字节保持不变。

守卫只做编译，不做测试 / lint / assemble / instrumented：

```sh
./gradlew :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin --no-daemon --console=plain
cd server && ../gradlew compileKotlin --no-daemon --console=plain
```

不加 `--offline`：守卫第一次运行必然是冷缓存，`--offline` 会让它因为依赖未缓存而不是代码
编译失败变红。依赖下载交给 `gradle/actions/setup-gradle@v6` 的缓存。

## concurrency

```yaml
concurrency:
  group: main-compile-gate-${{ github.sha }}
  cancel-in-progress: false
```

- 组键是 commit，不是 ref：后一次合并（新 sha）属于另一个组，不会取消前一次合并的 run。
- 多个待跑 run 各自排队执行，不存在「永远轮不到跑完」。
- 同一 commit 的手动重跑落在同一组且 `cancel-in-progress: false`，串行排队、互不取消。
- 触发只有 `push` 到 main 与人工 `workflow_dispatch`；`pull_request` 不会触发守卫。

## 怎么确认守卫有效

```sh
# 守卫存在、能按 push 触发，且没有新 secret / runner
gh workflow list -R xalor888/Maodouchat
gh workflow view main-compile-gate.yml -R xalor888/Maodouchat

# 同一个 workflow 对两个不同 commit 各跑一次：先跑的不会被后跑的取消
gh workflow run main-compile-gate.yml -R xalor888/Maodouchat --ref <branch>
gh run list -R xalor888/Maodouchat --workflow "Main Compile Gate" --limit 10
```

PR 上的四门仍然是 `ci.yml` 的 Server / Android / Android Instrumented / Docker Compose Config，
守卫不进入 PR 检查列表。
