# 服务端测试预算：`Server` job 的时间花在哪、怎么压、还剩多少

第 14 轮（2026-12-08）针对一个**真实失败**做的：PR #2432 的 CI attempt 1 里
`Server` job 在 35 分钟预算上被 cancel。先核对失败点，再决定改什么。

## 1. 失败点核对：不是测试撞线，是整 job 撞线

`gh api repos/xalor888/Maodouchat/actions/runs/47960022849/attempts/1/jobs`
（两次 attempt 同一 commit `eacaf671f`）：

| 步骤 | attempt 1 | attempt 2 |
|---|---|---|
| `Compile and test server` | **success**，32m 22s | success，21m 26s |
| `Run PostgreSQL concurrency integration tests` | success，1m 51s | success，1m 11s |
| `Rehearse PostgreSQL backup and restore` | success，2s | success，2s |
| `Run admin browser E2E` | **cancelled**（01:43:44 起跑，35 分钟预算 01:43:49 到期） | success，31s |

也就是说：`compileKotlin test` 在 attempt 1 里**是绿的**（32m22s 跑完），真正被掐的是紧随其后的
浏览器 E2E。同一个 commit、同一套测试，两次 attempt 的编译+测试耗时差 **10m56s**——这是
runner 性能波动，不是缓存差异（attempt 2 的 `compileKotlin` 同样执行，只是快一些）。

结论：**「冷缓存 + 全量必然超时」的表述要修正为「整 job 的固定开销（编译 1–3 分钟 + 测试
20–30 分钟 + PG 集成 1–2 分钟 + E2E 约 30 秒）在慢 runner 上会超过 35 分钟」**。所以要同时做
两件事：把测试里不必要的时间压掉，并给预算留出对波动的余量（见 §5）。

## 2. 改前基线（本机，干净构建目录，同一命令）

命令（`server/` 下）：

```sh
../gradlew compileKotlin test --no-daemon --console=plain --max-workers=2 --no-build-cache
```

环境：macOS arm64，10 核，JDK 21（JetBrains 21.0.11），本机 PostgreSQL 16 可用但 `test` 不连它。
跑前把 `server/build` 整个移走，`--no-build-cache` 关掉 Gradle 构建缓存，`--no-daemon` 不起常驻进程。

| 指标 | 改前 |
|---|---|
| 墙钟（`/usr/bin/time -p` 的 `real`） | **18m 29s**（1109.76s） |
| Gradle 汇总 | `BUILD SUCCESSFUL in 18m 29s` |
| 测试类 / 用例 | 412 类 / 1697 例，0 失败 |
| 各类自报耗时之和 | 775.4s |

412 个类 → 412 次 JVM 启动。各类耗时之和 775s 与墙钟 1109s 的差额 ≈ 334s，就是
**每类一个 JVM 的启动与类加载成本**（约 0.8s/类）。这不是测试逻辑花掉的时间。

## 3. 耗时最长的 20 个测试类（改前基线）

口径：`server/build/test-results/test/*.xml` 的 `testsuite@time` 与 `@tests`。

| 测试类 | 用例数 | 耗时 |
|---|---|---|
| `com.maodouchat.server.ServerAuthzMatrixRouteTest` | 12 | 45.96s |
| `com.maodouchat.server.AdminSessionSecondFactorRouteTest` | 7 | 27.73s |
| `com.maodouchat.server.AdminManagementRouteTest` | 8 | 26.26s |
| `com.maodouchat.server.JwtSingleVerificationRouteTest` | 8 | 23.25s |
| `com.maodouchat.server.AuthHardeningTest` | 11 | 21.80s |
| `com.maodouchat.server.WsSessionGuardTest` | 7 | 20.32s |
| `com.maodouchat.server.messaging.MessagingInvariantTraceabilityTest` | 7 | 19.89s |
| `com.maodouchat.server.AdminExportsRouteTest` | 5 | 16.72s |
| `com.maodouchat.server.AdminEnhanceRouteTest` | 5 | 16.66s |
| `com.maodouchat.server.LoginLockoutPrivacyRouteTest` | 4 | 16.42s |
| `com.maodouchat.server.DeveloperPortalReadRouteTest` | 5 | 16.35s |
| `com.maodouchat.server.AdminBulkOperationRouteTest` | 4 | 15.48s |
| `com.maodouchat.server.UsersRouteTest` | 4 | 12.97s |
| `com.maodouchat.server.common.CallSignalingGroupMetadataDbTest` | 4 | 11.70s |
| `com.maodouchat.server.AnnouncementAckVisibilityRouteTest` | 3 | 11.61s |
| `com.maodouchat.server.PerUserStateIsolationRouteTest` | 3 | 11.48s |
| `com.maodouchat.server.NewFeaturesRouteTest` | 3 | 11.44s |
| `com.maodouchat.server.GroupMemberLimitRouteTest` | 3 | 10.99s |
| `com.maodouchat.server.ServerAuthzSurfaceRouteTest` | 3 | 10.41s |
| `com.maodouchat.server.GroupDissolveRouteTest` | 3 | 10.31s |

前 20 名合计 355s，占各类耗时之和的 46%。**全是连库/起 `testApplication` 的路由级测试**——
它们每个都建库、建表、起 Ktor、跑若干次 HTTP 往返，属于真实工作量，不是可压缩的启动成本。

## 4. 改了什么：纯逻辑类共用一个 JVM

`forkEvery = 1` 的原因写在 `server/build.gradle.kts` 里：Ktor 2.3.7 + H2 in-memory +
Exposed `TransactionManager` 在多个 `testApplication` 同进程下互相串台。**但这条约束只对
真的连库/起应用的类成立**。`*FuzzTest` / `*PolicyTest` / `*ParseTest` 这类纯函数测试
既不开事务也不起 Ktor，各起一个 JVM 只是白付启动成本。

分桶规则（`server/build.gradle.kts` 的 `pureTestSuffixes` + `isolationMarkers`，从测试源码
文本算出，不手写类名清单）：

1. 类名以 `FuzzTest` / `PolicyTest` / `ParseTest` / `CodecTest` / `NormalizationTest` /
   `ValidatorsTest` / `ValidatorTest` 之一结尾；
2. **类体里不出现**任何隔离标记：`testApplication`、`initDatabase`、`Database.connect`、
   `serverTransaction`、`newSuspendedTransaction`、`org.jetbrains.exposed`、
   `TransactionManager`、`MaintenanceRunner`、`runDatabaseMigrations`、
   `System.setProperty`、`System.clearProperty`。

两条都满足才进 `testSharedJvm`（`forkEvery = 0`，单 JVM 顺序跑）。**任何一条不满足就留在
`test`（`forkEvery = 1`，每类一个 JVM）**——拿不准就隔离。当前分桶：**190 类进共享 JVM，
225 类保持每类一 JVM**。

被规则挡在隔离桶外的典型：「名字像纯逻辑、实际要隔离」的 5 个：

| 测试类 | 为什么必须隔离 |
|---|---|
| `plugins.ChatIdQueryParseTest` | 起 `testApplication` 验 400 响应 |
| `db.SqlDayBucketFuzzTest` | 连 H2 渲染 Exposed 表达式 |
| `auth.JwtConfigFuzzTest` | `System.setProperty` 改 JWT_SECRET |
| `plugins.DeveloperSessionTokenFuzzTest` | `System.setProperty` 改 JWT_SECRET/DEVELOPER_SESSION_SECRET |
| `plugins.GlobalRateLimiterFuzzTest` | `System.setProperty` 改限流桶容量 |

守恒由 `architecture/TestPartitionPolicyTest` 看守：

- 后两张表（后缀表、隔离标记表）必须与 build 脚本**逐字一致**，改一边不改另一边即红；
- 每个被判为纯逻辑的类，其**类体原文**里不得出现隔离标记（规则自检）；
- 已知必须隔离的代表类不得混进纯逻辑桶；
- 重算结果必须 >100 类（防空集让门禁恒真）。

回退证明：把 build 脚本里的 `"testApplication"` 标记删掉，该测试红在
「build.gradle.kts 的 isolationMarkers 与 TestPartitionPolicyTest 不一致」；恢复后绿。

### 为什么不用另一种「压缩」

- **不把 `forkEvery` 改成 0 / 调大 `maxParallelForks`**：那会把 225 个连库类塞回同进程，
  401/空列表的随机红（见 `docs/server-h2-init-database-flake.md`）立刻回来，属于放宽隔离
  换时间，不做。
- **不动路由级测试的建库/建表方式**：前 20 名是真实工作量，不是开销。

## 5. 改后（同一台机器、同一命令）

| 指标 | 改前 | 改后 | 变化 |
|---|---|---|---|
| 墙钟 `real` | 18m 29s（1109.76s） | **14m 04s**（844.98s） | **−4m 25s（−23.9%）** |
| 测试类 / 用例 | 412 / 1697 | 415 / 1709，0 失败 | 415 = 190（共享 JVM）+ 225（每类一 JVM） |
| `:test`（隔离桶） | — | 225 类 / 753 例 | |
| `:testSharedJvm`（共享桶） | — | 190 类 / 956 例 | 各类自报耗时合计 **4.9s** |

用例数 1697 → 1709 是本轮新增的守卫测试（`TestPartitionPolicyTest` 2 例、
`TagAnnouncementRiskTransactionModeTest` 3 例、`TagAnnouncementRiskRepositoryTest` 7 例），
不是漏跑或多跑。

省下的 4m25s 全部来自「190 次 JVM 启动 → 1 次」，与 §2 里算出的 0.8s/类量级一致
（190 × 0.8s ≈ 2.5 分钟，加上并发/IO 抖动）。测试断言一条没动、隔离一条没放宽。

## 6. CI 35 分钟预算下还剩多少余量

用 attempt 2（较快的一次）做基线：`Compile and test server` = 21m26s，其中测试阶段约 19m25s
（`> Task :test` 01:47:56 → `BUILD SUCCESSFUL` 02:07:21）。按本机实测的 −23.9% 折算，
同样的测试阶段约降到 **14m 46s**，整个步骤约 **16m 50s**。

整 job 还需加上：checkout/术语/JDK/Gradle/Node 约 1m、PG 集成 1m11s、备份演练 2s、
浏览器 E2E 31s ≈ **3m**。

| 口径 | 改前 job 估算 | 改后 job 估算 | 35 分钟余量 |
|---|---|---|---|
| attempt 2（快 runner） | ≈ 26m | ≈ 21m | **约 14 分钟** |
| attempt 1（慢 runner，实测 32m22s 编译+测试） | 实测 35m 到期 | ≈ 28–29m | **约 6–7 分钟** |

也就是说：在慢 runner 上仍有余量，但**余量大小取决于 runner 波动**——同一 commit 两次 attempt
就差 10m56s（§1）。因此 `server` job 的 `timeout-minutes` 从 **35 提到 45**：
这是把预算放宽，不是放宽断言（断言、隔离、`maxParallelForks`、`forkEvery` 全部未动），
目的是让「快 runner 省时间、慢 runner 不误杀」两件事同时成立。

## 7. 复现方式

```sh
cd server
mv build /tmp/server-build-backup          # 干净构建目录
../gradlew compileKotlin test --no-daemon --console=plain --max-workers=2 --no-build-cache
# 分桶核对：共享 JVM 的类数 / 用例数
ls build/test-results/testSharedJvm/*.xml | wc -l
python3 - <<'PY'
import glob, xml.etree.ElementTree as ET
for d in ("test", "testSharedJvm"):
    roots = [ET.parse(f).getroot() for f in glob.glob(f"build/test-results/{d}/*.xml")]
    print(d, len(roots), sum(int(r.get("tests")) for r in roots),
          sum(int(r.get("failures")) for r in roots),
          round(sum(float(r.get("time")) for r in roots), 1))
PY
```

注意：`test` 任务现在 `dependsOn testSharedJvm`，所以 `gradlew test`（以及 CI 的
`compileKotlin test`）**仍然一次跑全量**，不需要改 CI 命令行。
