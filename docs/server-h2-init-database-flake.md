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
2. **同一 JVM 内多个测试方法的 Exposed 全局事务串台（未根治）**：`server/build.gradle.kts` 的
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

## 仍未解决 / 注意事项

- **第 2 条仍未根治**：CI 最新一轮把同样的异常打到 `DeviceIdentityResetRouteTest.kt:74`
  （`configureRouting`），说明是跨「测试方法」的串台，不是某个具体类的 DDL。本地 200 次全新库
  建表 + 4 次整类重跑均无法复现，属 CI 时序敏感的瞬时问题。
- 根治方向（下轮）：让维护协程绑定 app 启动时的 `Database`（`transaction(db) {}` 而非全局默认），
  或在测试里显式 `Database.connect` 后立即把该库设为当前事务的绑定库并确保 app 停止时协程已收敛。
  这两种都要动生产代码/大量测试脚手架，风险大于「顺手修」，本轮不做。
- 未修改任何表/列定义，也未调 H2/Exposed 版本。
