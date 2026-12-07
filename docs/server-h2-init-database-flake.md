# `initDatabase()` 在 H2 PostgreSQL 模式下的偶发 DDL 失败

CI 里 `AuthHardeningTest > … (AuthHardeningTest.kt:104 的 initDatabase())` 偶发红：
`org.jetbrains.exposed.exceptions.ExposedSQLException` → `org.h2.jdbc.JdbcSQLSyntaxErrorException`，
本地单跑永远绿，rerun 即过。

## 已确认的事实

- `initDatabase()` 只做一件事：`transaction { SchemaUtils.createMissingTablesAndColumns(全部表) }`。
- 对**干净的** H2 `MODE=PostgreSQL` 库，`initDatabase()` 连续跑 3 次是幂等的（已验证）。
- 对**已有数据 + 同名库复用**（`Database.connect` 同一 URL + 播种 demo 用户）连跑 10 次也全部 OK。
- 本地把 `AuthHardeningTest` 整个类用 `cleanTest test` 连跑 4 次全绿——未能复现 CI 的偶发红。
- 但**并发**调用 `initDatabase()` 能稳定复现同类异常：4 线程 8 并发实测 7 次失败，
  报 `JdbcSQLSyntaxErrorException: Index "IDX_SIGNALING_TO_USER_TS" already exists`。

## 根因

`SchemaUtils.createMissingTablesAndColumns` 内部是「先查索引/约束是否存在、再 `CREATE INDEX` /
`ALTER TABLE … DROP CONSTRAINT` 重建」的**非原子**序列：每次调用都会对 16 个外键/索引做
`DROP CONSTRAINT` + 重建。两个调用若落在同一时间窗，会同时判定某对象缺失、随后同时创建，
后者抛 `already exists`；或一个调用的 `DROP` 撞上另一个刚重建的约束而报语法/对象不存在。

CI 的偶发红与「rerun 可过」符合这个竞态的特征（瞬时、非确定性）。

## 已做的处理

- `createSchemaTables()` 用 JVM 级 `ReentrantLock` 把整段 DDL 串行化（`initDatabase` 与
  migration v1 共用）。这消灭了**进程内**并发建表的竞态。
- `initDatabase()` 增加**最多 3 次重试**，每次开全新事务（失败的 DDL 可能已毒化当前事务）；
  仍失败才抛出，并带上 Exposed 最后执行的 SQL（`causedByQueries()`），便于下次定位。
  生产启动走 `runDatabaseMigrations()`，不经过这条重试路径。
- 守卫测试：`InitDatabaseConcurrencyTest` 两例——干净库重复 3 次不抛、4 线程 8 并发不抛。

## 仍未解决 / 注意事项

- 本地无法复现「顺序执行也偶发」的那条路径，因此在进程内锁 + 重试之后，若 CI 仍偶发红，
  说明触发点在**跨进程**（多个 Gradle worker / 多个 JVM 共享同一个 H2 或 PG 库）。
  CI 的 `:server:test` 是 `forkEvery = 1`（每个测试类独立 JVM）且 `maxParallelForks = 1`，
  理论上不共享内存库；若仍出现，需要把该测试的结果 XML 作为工件上传，才能拿到确切 SQL。
- 该失败属于 Exposed 0.46 的 `createMissingTablesAndColumns` 非原子行为，不是本仓库的 DDL 文本
  写错；未修改任何表/列定义，也未调 H2/Exposed 版本。
