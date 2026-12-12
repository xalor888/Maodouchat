# 服务端测试在 H2 上的偶发 `JdbcSQLSyntaxErrorException`（test isolation）

CI 里服务端测试偶发红：`ExposedSQLException` → `JdbcSQLSyntaxErrorException`，本地单跑永远绿，
rerun 即过。早前被记成「`initDatabase()` 的 H2 DDL 问题」——**核对失败行号后这个归因是错的**：

- `AuthHardeningTest.kt:104` 实际是 `userRepo.createDefaultUsers()`（`initDatabase()` 在 :102）。
- `DeviceIdentityResetRouteTest.kt:74` 实际是 `configureRouting(...)`（`initDatabase()` 在 :69）。

也就是说，失败发生在**建表之后的首次业务 SQL**，不是建表本身。

## 已确认的事实

- `initDatabase()` 只做一件事：`transaction { SchemaUtils.createMissingTablesAndColumns(全部表) }`。
- 对**干净的** H2 `MODE=PostgreSQL` 库，`initDatabase()` 连续跑 3 次是幂等的（已验证）。
- 对 200 个全新 H2 库各跑一次 `initDatabase()`：0 失败——**DDL 本身没有问题**。
- 对**已有数据 + 同名库复用**（`Database.connect` 同一 URL + 播种 demo 用户）连跑 10 次也全部 OK。
- 本地把 `AuthHardeningTest` 整个类用 `cleanTest test` 连跑 4 次全绿——未能复现 CI 的偶发红。
- **并发**调用 `initDatabase()` 能稳定复现同类异常：4 线程 8 并发实测 7 次失败，
  报 `JdbcSQLSyntaxErrorException: Index "IDX_SIGNALING_TO_USER_TS" already exists`。

## 根因

两条独立的路径：

1. **并发建表竞态（已修）**：`SchemaUtils.createMissingTablesAndColumns` 是「先查存在、再建」的
   非原子序列，并发调用会撞 `Index … already exists`。用 JVM 级锁串行化。
2. **同一 JVM 内多个测试方法的 Exposed 全局事务串台（已根治，见下）**：`server/build.gradle.kts` 的
   `forkEvery = 1` 是**每个测试类**一个 JVM，不是每个测试方法。一个类里多个 `@Test` 各自
   `Database.connect(新 URL)` 并启动 Ktor app；`TransactionManager` 是进程级全局，`transaction {}`
   用的是**最近一次 connect 的库**。上一个方法遗留的 `MaintenanceRunner` 协程（`ApplicationStopped`
   里 `cancel()` 是异步的）可能在新方法刚 connect 出新库、还没建完表时执行一条查询，于是
   在建表之后的业务 SQL 处报「表/列不存在」——正好落在 `createDefaultUsers()` / `configureRouting()`。
   这正是 build.gradle 注释里写的「多个 testApplication 同进程互相串台」的残余。

## 已做的处理

- `createSchemaTables()` 用 JVM 级 `ReentrantLock` 把整段 DDL 串行化（`initDatabase` 与
  migration v1 共用）。消灭**进程内**并发建表的竞态（4 线程 8 并发：修前 7 失败 → 修后 0）。
- `initDatabase()` 增加**最多 3 次重试**，每次开全新事务（失败的 DDL 可能已毒化当前事务）；
  仍失败才抛出，并带上 Exposed 最后执行的 SQL（`causedByQueries()`），便于下次定位。
  生产启动走 `runDatabaseMigrations()`，不经过这条重试路径。
- 守卫测试：`InitDatabaseConcurrencyTest` 两例——干净库重复 3 次不抛、4 线程 8 并发不抛。

## 第 2 条的根治（本轮）

先把它变成可复现的红：`MaintenanceDatabaseIsolationTest` 在同一个 JVM 里连续跑 3 轮
「启动一个真实 app（真实 `configureRouting` → 真实 `MaintenanceRunner`）→ 等它停 →
立刻 `Database.connect` 下一个空库」，用线程默认未捕获处理器抓遗留协程的异常。
修复前连跑 5 次全部红，异常栈正是 CI 的那条：

```
ExposedSQLException: org.h2.jdbc.JdbcSQLSyntaxErrorException:
Table "JOB_LEASES" not found (this database is empty)
  at JobLease.release(JobLease.kt:60)
  at MaintenanceRunner.runLeased(MaintenanceRunner.kt:85)
  at MaintenanceRunner$start$1.invokeSuspend(MaintenanceRunner.kt:51)
```

即上一个 app 的维护协程把 `DELETE FROM JOB_LEASES` 打到了下一个测试方法刚 connect 的空库上。

两处修复：

1. `MaintenanceRunner` 增加总开关 `MAINTENANCE_RUNNER_ENABLED`（默认 **true**，生产行为不变）。
   `server/build.gradle.kts` 的 `Test` 任务统一置 false 并从环境变量剥离同名键，
   CI 与本地测试都不再启动后台维护循环——测试本就不需要它。
2. `ApplicationStopped` 改成**同步收敛**：`MaintenanceRunner.stop(jobs)` 先 `cancel()` 再
   `join()`，`runBlocking` 等到两条循环真正退出才继续关停。旧实现只 `cancel()`，而循环在
   `delay()` 之前没有任何挂起点，返回时这一轮清理仍在跑。

守卫测试：

- `MaintenanceDatabaseIsolationTest`（修前 5/5 红 → 修后连跑 20 次全绿）；
- `MaintenanceRunnerShutdownTest`：开关默认开启 / false 不启动循环 / 强制开启时 `stop()`
  返回后两条循环 `isCompleted`，证明关停路径真的会等，不是只靠测试里关开关。

## 注意事项

- 维护循环在测试里不再运行；当前没有测试依赖它跑（`FriendRequestExpiryTransactionModeTest`
  是源码门禁，不启动循环）。
- 未修改任何表/列定义，也未调 H2/Exposed 版本。
