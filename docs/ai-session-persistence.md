# AI 会话持久化：主线程成本与增量写

第 24 轮记录。范围：`ai/agent/MaodouAgentService.kt` 的落盘路径，
以及 `LocalAiSessionStorage` / `AgentSessionDao` 的写入形态。

## 1. 改前的调用链

```
MaodouAgentService.runEngine(...).collect { event ->
  withContext(Dispatchers.Main) {                    ← 事件处理整体在主线程
    AssistantFinal -> messages.add(...); persist(context)
    ToolFinished   -> messages.add(...)              ← 工具轮不落盘，但回复结束会
  }
}

persist(context)                                     ← 主线程
  sessions[idx] = session.copy(title, messages)      ← 快照
  LocalAiProviderStore.saveSessions(context, all)    ← 全库
    LocalAiSessionStorage.saveSessions
      LocalAiRoomAccess.onDb { runBlocking(IO) { … } } ← 主线程被 runBlocking 占住
        AgentSessionDao.replaceAllBlocking             ← delete 该账号全部会话行
          + upsert 全部会话（每条含完整消息 JSON）
```

后果：每次回复结束都把 12 个会话、每条 200 条消息的整库（实测 JSON 约
26646 字符/会话，整库 ~320KB）删掉重插一遍；对话越长、会话越多，
主线程卡得越久。

## 2. 改后的调用链

```
MaodouAgentService (主线程)
  snapshotCurrentSession()            ← 当场拍 messages.toList()，返回不可变会话快照
  AgentSessionWriteQueue.enqueue(...) ← 只入队，不碰磁盘
       ↓ (单个消费者协程，默认 applicationScope = Dispatchers.IO)
  LocalAiProviderStore.saveSession      ← 增量路径
    LocalAiSessionStorage.saveSession
      withContext(Dispatchers.IO)
        AgentSessionDao.upsertOneBlocking ← 只按 id REPLACE 一行；不改其他会话
```

要点：

- `persistSuspend` 仍在 Main 上拍快照，但只 `await` 后台写完成；主线程不执行磁盘操作。
- 所有写经**同一个消费者**串行：先入队的旧快照先写，后写的一定是更新的内容；
  不会出现「旧快照反超覆盖新消息」。
- 新会话的首写走一次全量重排（`retainRecent` 后 `replaceAll`），把序号归一、
  裁掉最旧一条；之后该会话的回复都走单行增量。
- `saveSessions` 全量路径保留：旧 prefs 一次性导入
  （`LocalAiLegacyMigration`）、删除会话、未来迁移/导入等真正需要整表的场景。

## 3. 量化（Robolectric，12 会话 × 200 消息，单会话 JSON 26646 字符）

DAO 直测（工作区实测，非估算）：

| 写入形态 | 一次耗时 |
|---|---|
| 改前 `replaceAllBlocking`（delete 全部 + 插 12 行） | 2–6 ms（5 次重复，中位 2 ms） |
| 改后 `upsertOneBlocking`（单行 REPLACE） | 0–1 ms |

主线程心跳（单线程 Main 调度器，50ms 窗口）：

| 形态 | 期间心跳次数 |
|---|---|
| 改后 `persistSuspend`（写钩子人为慢放 200ms 模拟慢磁盘） | ≥10 次（实测两位数） |
| 回退为「Main 上 runBlocking + replaceAll」 | 0–3 次 |

说明：Robolectric 内存 Room 的单次写库太小（毫秒级），直接量墙钟噪声大；
因此守信用「主线程心跳是否继续」判阻塞，而不是绝对值。

## 4. 守卫与回退证明

测试：`app/src/test/java/com/maodouchat/ai/agent/MaodouAgentSessionPersistTest.kt`（7 例）

- 阻塞探针：改后慢写入期间主线程心跳 ≥10；真实回退为同步全量写后实测 `0 次`
  （断言红：`慢写共 220ms，期间主线程心跳只跑了 0 次`）。
- 写量：一次回复 = 1 次单行 upsert、0 次整表 replaceAll；真实回退为 `replaceAll` 后红
  （`expected:<1> but was:<0>`，端到端 `expected:<2> but was:<0>`）。
- 快照：persist 调用后立即改 `messages`，落库仍是 persist 时刻的内容。
- 切会话：在途 persist 只写旧会话 id，不会写到新会话上（回退成整表后该用例也红）。
- 历史遗留：库里 13 行时，一次回复后收敛到 12 行。
