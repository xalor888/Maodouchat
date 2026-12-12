# Bot webhook outbox 保留策略

`bot_webhook_outbox` 是 webhook 投递的持久化发件箱：事件先落库再异步投递，进程退出不丢事件。
表里 `body` 保存 webhook 事件原文（可能含消息文本等元数据），因此终态行必须定期清理。

## 保留期

| 状态 | 保留期 | 清理入口 |
|---|---|---|
| `DELIVERED` | 7 天 | `BotRepository.purgeOldWebhookOutbox()` |
| `DEAD` | 30 天 | 同上 |
| `PENDING` | **永不删除** | 不在任何清理入口的范围内 |

保留期与其它 bot 清理任务一致，以 `createdAt`（事件落库时间）起算。

清理任务挂在 `MaintenanceRunner` 的 6h 清理组，任务名 `botWebhookOutboxPurge`
（与 `botInboxPurge` 同组），经 `runLeased` / `BackgroundTaskHealth` 追踪成败。

## 为什么 PENDING 不删

`PENDING` 表示事件还在等待投递或等待重放。`replayStalePending` 只扫描 `PENDING` 行，
租约过期或未认领的行会被重新投递。删掉 `PENDING` 就等于直接丢掉一个尚未送达的事件，
这是数据丢失，不是清理。因此无论多老，`PENDING` 都不在保留策略内。

## 为什么 DELIVERED 7 天就够

`DELIVERED` 是终态：webhook 已成功返回 2xx，正常业务不再需要这条记录。保留 7 天只用于
短期排障（核对投递时间、响应异常、客服追查最近事件）。webhook 消费方若要长期留存事件，
应在自己的系统落库；服务端不承担长期事件归档职责。7 天后 `body` 原文的排障价值已低于
其数据保留成本。

## 为什么 DEAD 保留 30 天

`DEAD` 表示重试耗尽（3 次尝试后仍失败）。当前全仓没有 DEAD 的重放入口，也没有审计读取——
只有 `replayStalePending` 扫描 `PENDING`，`DEAD` 只能靠 SQL 手工查询。
因此 **DEAD 仅作 30 天保留的诊断数据**：用于排查某个 bot 的 webhook 为什么持续失败、
失败时间与尝试次数。30 天覆盖大多数「事后才发现没收到事件」的排查窗口，超过后删除。
如果将来需要自动重放 DEAD，应先提供显式的重放入口与审计，再评估保留期，而不是为现在
没人用的场景预造接口。

## 相关代码

- `server/src/main/kotlin/com/maodouchat/server/db/BotTables.kt`：`BotWebhookOutbox` 表定义
- `server/src/main/kotlin/com/maodouchat/server/service/BotWebhookOutbox.kt`：落库 / 租约 / 终态 / 重放
- `server/src/main/kotlin/com/maodouchat/server/repository/BotRepository.kt`：`purgeOldWebhookOutbox`
- `server/src/main/kotlin/com/maodouchat/server/service/MaintenanceRunner.kt`：6h 清理组
- `server/src/test/kotlin/com/maodouchat/server/service/BotWebhookOutboxRetentionTest.kt`：保留策略测试
