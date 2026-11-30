# 双账号 E2E 协议验证套件

`app/src/androidTest/java/com/maodouchat/e2e/` 下的 7 个 instrumented 测试类，用**真客户端**
（本仓库网络层 + 真实 libsignal 加密）通过**真实 HTTP** 打一台**真的在宿主机上运行的服务端**。
不使用 mock 服务端、不伪造加密结果；服务端的会话、消息、好友、群、动态等状态全部真实落库。

默认矩阵共 **54 条用例**，由 `scripts/two-device-http-e2e.sh` 一次编排、串行执行。

## 覆盖矩阵

| 测试类 | 用例数 | 账号 | 覆盖内容 |
| --- | ---: | --- | --- |
| `TwoAccountHttpRoundTripTest` | 24 | alex / alice | 真客户端收发主链路：登录、密钥交换、E2EE 文本、群 sender key、已读回执、第二设备、离线补投、附件、撤回/编辑、断网与抖动 |
| `GroupMembershipHttpE2ETest` | 6 | elena / sarah / arthur | 群邀请、接受、成员列表、踢人、角色权限、群主转让、退群后停收 |
| `ContactsHttpE2ETest` | 5 | zhangsan / lisi / wangwu / david / emma / zhaoliu / sunqi | 好友申请、接受、双向列表、拉黑/解除、举报落库、删好友 |
| `SocialPostHttpE2ETest` | 5 | bob / emma / david / sunqi | 发帖、点赞、评论、编辑、删除、可见性、拉黑隐藏 |
| `CallSignalingHttpE2ETest` | 6 | alex / alice | offer/answer/hang-up、拒接、客户端超时、重复挂断、epoch/sequence 准入、错误码 |
| `GroupPlayHttpE2ETest` | 5 | bob / david / emma | 接龙、打卡、PK、投票、非群成员权限 |
| `ClientDataLifecycleTest` | 3 | 本地进程内 | 登出/换号的数据去留策略、备份面关闭、换号清理本地明文 |

### TwoAccountHttpRoundTripTest

主矩阵，覆盖产品最核心的加密消息链路：

- 模拟器能通过真实 HTTP 到达宿主服务端；两个种子账号能用生产网络层登录。
- 双方上传/拉取 Signal bundle，建立真实 X3DH 会话；A→B 的单条密文消息逐字节解回原文。
- 群消息走真实 sender key 分发；缺 sender key 时会触发请求并重新分发。
- 已读回执幂等且按设备作用域；第二台设备只拿到自己的密文副本并独立解密。
- 离线补投、分页、断网、网络抖动下不丢不重；失败信封进入死信，不阻塞后续消息。
- 附件单块/多块加密上传与逐字节往返；哈希/大小守卫；本地明文不落盘、导出缓存会被清扫。
- 撤回/删除的墓碑终态不可复活；定时消息撞墓碑时放弃或重排。

### GroupMembershipHttpE2ETest

- 邀请到达 → 接受 → 成员列表出现（OWNER/MEMBER 角色）。
- 被踢成员失去会话访问，再发消息返回 `NOT_PARTICIPANT`（不是笼统的 403）。
- 角色变更只有群主能做；管理员不能动群主，也不能移除自己。
- 群主转让后权限真正换手；新群主能踢人，旧群主不能动新群主。
- 主动退群后不再收到该群的真实 sender-key 加密消息。
- 群主未转让前退群返回 `GROUP_OWNER_TRANSFER_REQUIRED`。

### ContactsHttpE2ETest

- 好友申请发送 → 双方收/发件箱 → 接受 → 双向好友列表。
- 重复申请、反向申请、加自己、目标不存在等场景的具体错误码；拒绝后可重新申请；支持撤销。
- 拉黑会清掉好友关系，双方发消息都返回 `CONVERSATION_BLOCKED`，被拉黑方收不到；解除后恢复。
- 举报落库（`/api/reports/mine` 可查）、24 小时去重，不能举报自己/不存在的用户。
- 删好友双向失效，之后可以重新申请并再次成为好友。

### SocialPostHttpE2ETest

- 发布 → 他人点赞（幂等）→ 评论 → 编辑评论 → 删评论 → 删帖的完整闭环。
- 可见性真实策略：`PUBLIC` 非好友可见；`CONTACTS` 仅好友可见；`PRIVATE` 仅作者可见。
- 不可见时详情/点赞/评论都 404；作者 feed 也只返回当前用户可见的动态。
- 只有作者能编辑/删除动态；评论只有评论作者能编辑/删除，回复携带 `parentId`。
- 拉黑作者后，其动态从对方详情与 feed 中消失，解除后恢复。

### CallSignalingHttpE2ETest

只验证信令面，不涉及 WebRTC 媒体流：

- offer → 被叫收到 → answer → 主叫收到 → hang-up → 被叫收到终端信令；ICE 配置下发。
- 拒接 `reject` 送达主叫；客户端超时后 `hang-up` 会清掉未取走的 offer，冷启动不弹幽灵来电。
- 重复挂断/幂等键重放只留一条终端信令。
- `(epoch, sequence)` 单调准入：落后信令 409 `CALL_SIGNAL_STALE`，下一 epoch 恢复投递并按序返回。
- 给自己发、目标不存在、非法类型、非法 callId、无共同会话、被拉黑等具体错误。

### GroupPlayHttpE2ETest

- 接龙：创建 → 两人参与 → 顺序/人数/去重 → 列表。
- 打卡：三人签到 → 今日人数与名次 → 同日重复签到不重复计数 → 我的签到/排行榜。
- PK：创建 → 双方投票 → 改票 → 结果聚合 → 非创建者不能关 → 关闭后拒绝投票。
- 投票：创建 → 投票 → 改票 → 计数/我的票 → 非创建者不能关 → 关闭后拒绝投票。
- 非群成员对四种玩法的读写都是 403（接龙/PK 不存在与无权统一 403）。

### ClientDataLifecycleTest

- 登出/换号的本地数据去留是显式策略，派生策略与主策略一致。
- 运行时备份面关闭。
- 换号清理会移除本地明文；该类会真的销毁并重建进程内 app 数据库，因此固定在矩阵最后执行。

## 运行方式

### 前置条件

- JDK 21：`export JAVA_HOME=$(/usr/libexec/java_home -v 21)`。
- 一台已启动、`adb devices` 能看到 `device` 状态的模拟器；模拟器内通过 `10.0.2.2` 访问宿主机。
- 真实服务端由脚本负责启动和清理，不需要提前手动起；但宿主机端口必须空闲。
- 至少两个种子账号（见下文），群成员/群玩用例需要三个。

### 全量默认矩阵

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
adb devices
bash scripts/two-device-http-e2e.sh
```

### 只跑一个类

`E2E_TEST_CLASS` 接受逗号分隔的类名，会覆盖默认的 7 类：

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
E2E_TEST_CLASS=com.maodouchat.e2e.SocialPostHttpE2ETest \
  bash scripts/two-device-http-e2e.sh
```

也可同时指定多个类：

```bash
E2E_TEST_CLASS=com.maodouchat.e2e.CallSignalingHttpE2ETest,com.maodouchat.e2e.GroupPlayHttpE2ETest \
  bash scripts/two-device-http-e2e.sh
```

### 常用环境变量

| 变量 | 默认值 | 作用 |
| --- | --- | --- |
| `E2E_TEST_CLASS` | 默认 7 类 | 覆盖要执行的 instrumented 类（逗号分隔） |
| `E2E_PORT` | 自动挑空闲端口 | 固定服务端端口；端口被占用时脚本直接失败 |
| `E2E_SERVER_LOG` | `build/e2e-two-device-server.log` | 服务端日志路径 |
| `E2E_HEALTH_POLLS` | `60` | `/health/ready` 轮询次数，每次间隔 3 秒 |
| `E2E_DATABASE_URL` | H2 内存库 | 数据库 JDBC URL |
| `E2E_DATABASE_DRIVER` | `org.h2.Driver` | JDBC driver |
| `E2E_DATABASE_USER` | 空 | 数据库用户 |
| `E2E_DATABASE_PASSWORD` | 空 | 数据库密码 |

### 脚本做了什么

1. 选一个空闲端口（或使用 `E2E_PORT`），确认端口没有被旧进程占用。
2. 以 `APP_ENV=development` 启动 `server`：`SEED_DEMO_USERS=true`、
   `AUTH_RATE_LIMIT_PER_MINUTE=100`、`MASTER_ADMINS=u1`，并注入数据库配置。
3. 轮询 `http://127.0.0.1:<port>/health/ready`，最多等 `E2E_HEALTH_POLLS × 3s`。
4. 删除旧的 instrumented XML，避免编译失败时读到上次结果造成假绿/假红。
5. 跑 `:app:connectedDebugAndroidTest`，注入
   `-PMAODOU_API_BASE_URL=http://10.0.2.2:<port>` 与 `e2eHttp=1`。
6. 汇总 XML 为 `tests/failures/errors`，有失败时打印用例名、服务端日志尾部；
   结果复制到 `build/e2e-http-results/` 留档。
7. 无论成败都停掉本次启动的服务端进程，并只清理占用本次端口的进程。

### H2 与 PostgreSQL

默认使用 H2 内存库，随服务端进程退出而清空，适合本地快测：

```text
jdbc:h2:mem:two-device-http-e2e-<port>;DB_CLOSE_DELAY=-1
```

同一套用例可以直接推到真 PostgreSQL 上跑：

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
E2E_DATABASE_URL='jdbc:postgresql://127.0.0.1:5432/maodouchat_e2e?user=maodouchat' \
E2E_DATABASE_DRIVER=org.postgresql.Driver \
E2E_DATABASE_USER=maodouchat \
E2E_DATABASE_PASSWORD=maodouchat \
  bash scripts/two-device-http-e2e.sh
```

声明 `jdbc:postgresql:*` 时脚本会先用 `psql` 做连通性预检；`psql` 必须能无交互连上
（`.pgpass` 或 trust），否则在跑用例前就以环境错误退出。PostgreSQL 上的数据会跨运行保留，
重复执行会累积会话/消息/动态；建议使用独立数据库或每次重建 schema。

## 账号与数据准备

脚本启动服务端时设置 `SEED_DEMO_USERS=true`，会幂等创建 13 个种子账号，密码统一为
`password123`：

| userId | 邮箱 | userId | 邮箱 |
| --- | --- | --- | --- |
| `u1` | `alex@example.com` | `u8` | `lisi@example.com` |
| `u2` | `alice@example.com` | `u9` | `wangwu@example.com` |
| `u3` | `bob@example.com` | `u10` | `david@example.com` |
| `u4` | `elena@example.com` | `u11` | `emma@example.com` |
| `u5` | `sarah@example.com` | `u12` | `zhaoliu@example.com` |
| `u6` | `arthur@example.com` | `u13` | `sunqi@example.com` |
| `u7` | `zhangsan@example.com` | | |

测试通过真实端点准备数据：

- 登录：`POST /api/auth/login {"email","password"}`，拿 `token` / `userId`。
- 注册新账号：`POST /api/auth/register {"name","email","password"}`。
- 创建 1:1 会话：`POST /api/chats {"participantIds":[<peerId>],"isGroup":false}`。
- 群聊：`POST /api/chats {"participantIds":[...],"isGroup":true,"groupName":"..."}`，再走群邀请流程。

各 E2E 类刻意使用不同账号，避免共享服务端时把别人的设备状态踩成 PENDING
（服务端策略：首设备自动 CONFIRMED，后续设备需要已有设备批准）：

| 测试类 | 账号 |
| --- | --- |
| `TwoAccountHttpRoundTripTest` | `u1` alex、`u2` alice |
| `GroupMembershipHttpE2ETest` | `u4` elena、`u5` sarah、`u6` arthur |
| `ContactsHttpE2ETest` | `u7`–`u13` |
| `SocialPostHttpE2ETest` | `u3` bob、`u11` emma、`u10` david、`u13` sunqi |
| `CallSignalingHttpE2ETest` | `u1` alex、`u2` alice（只建 1:1 会话，不注册 Signal 设备） |
| `GroupPlayHttpE2ETest` | `u3` bob、`u10` david、`u11` emma |

**H2 生命周期**：内存库属于当前服务端进程；脚本结束会杀掉服务端，所有用户、会话、消息、
好友关系、动态全部清空。下一次运行重新种子化，客户端旧 token 也随库消失，测试必须重新登录。
PostgreSQL 不会自动清空，重复运行时要依赖用例自身的状态重置与唯一 ID。

## 已知测试侧坑

### post_flood 限流会返回 429

服务端默认启用 moderation 规则 `rule_post_flood`：同一用户 1 分钟内发布超过 5 条动态，
后续请求返回 429「操作过于频繁，请稍后再试」。动态用例首轮曾因此 5 条全红，并让后续
`publish(...).id()!!` 连锁 NPE。现在 `SocialPostHttpE2ETest` 按用例分散作者
（bob / emma / david），每个用户每分钟不超过 5 条。新增动态用例时必须遵守这一真实策略，
不要靠 sleep 硬等或关闭规则。

### 作者 feed 不能用集合相等断言

同一测试类里其它用例留下的 `PUBLIC` 动态也会出现在作者 feed 中。断言应使用
contains / not-contains（PUBLIC 必须在，CONTACTS/PRIVATE 必须不在），不要用
`setOf(本用例的 id)` 做全量相等，否则会因测试顺序不同而假红。

### `encodeDefaults=false` 会省略默认值

服务端 Json 未开启 `encodeDefaults`：`likedByMe=false`、`likeCount=0`、
`visibility=PUBLIC` 等默认值不会出现在响应里。读取时要提供默认值
（如 `field?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false`），不要直接 `!!`。
`likedByMe` 的语义是「当前请求者是否点过赞」，评论者和点赞者看到的取值不同。

### 设备锁与模拟器争用

多 worker 共用一台模拟器时，先拿外部锁再用设备；本机使用
`/tmp/md/emu_lock.sh acquire|renew|release|status`，锁有 15 分钟心跳，过期可被自动清理。
拿不到锁就等待，**不要**抢占设备反复卸载重装 app，否则其它 worker 的登录态和构建包会被抹掉。
单次运行尽量只跑一个类，禁止在共用设备上跑全量 `connectedDebugAndroidTest`。

### 服务端未就绪、端口被占用、旧结果

- 健康检查超时（脚本退出码 2）说明服务端没起来，先看 `build/e2e-two-device-server.log`。
- `E2E_PORT` 被占用时脚本直接退出（退出码 3），不会复用旧进程，避免「健康检查命中旧服务、
  测试打到死端口」的假结果。
- 脚本每次先删 `app/build/outputs/androidTest-results/connected/debug/*.xml`；
  手工运行 Gradle 时也要先清旧 XML，否则编译失败会读到上一次的绿结果。

## 反假绿约定

- **外部数据库先预检**：声明 PostgreSQL 时必须先 `psql ... -c 'SELECT 1'` 成功，
  否则以环境错误退出（退出码 4），不能把「数据库连不上」记成用例失败。
- **0 skip**：E2E 类用 `Assume.assumeTrue(e2eHttp == "1")` 守门；通过脚本运行时必须
  全部真实执行。XML 里出现 skipped 就说明注入缺失或类名写错，不能算通过。
- **结果必须非空且零失败**：脚本要求 `tests > 0`、`failures == 0`、`errors == 0`；
  没有 XML、编译错误、`NO-RESULTS` 都会以非零退出。
- **区分环境失败与用例失败**：退出码 2/3/4 分别是服务端未就绪、端口占用、数据库预检失败；
  用例失败是 XML 汇总后的退出码 1。排障时先看退出码和日志尾部，不要把环境问题当成产品回归。
- **失败可诊断**：失败输出包含用例名、首个断言消息、服务端日志尾部，以及本次服务端启动次数
  和登录尝试次数；服务端中途消失时脚本会额外警告「本次结果不可信」。
- **证据留档**：本轮 XML 会复制到 `build/e2e-http-results/`，CI 与本地都以这份工件为准。

## CI 接入

`.github/workflows/ci.yml` 的 `Android Instrumented` job 在 `connectedDebugAndroidTest`
之后串行执行 `bash scripts/two-device-http-e2e.sh`，因此默认 7 类矩阵会随每次 PR 真跑。
失败时上传以下工件：

- `build/e2e-http-results/`：本轮用例 XML。
- `build/e2e-two-device-server.log`：服务端日志。
- `build/e2e-two-device-gradle.log`：instrumented Gradle 日志。

## 已知未覆盖

- 联系人备注名：服务端没有字段也没有端点，客户端只在 Room 本地保存，协议层不存在「跨设备同步」，
  测试不做伪造断言。
- 群玩法更新广播：`broadcastGroupPlayUpdate` 走 WebSocket，不在 HTTP 断言范围内。
- 通话媒体流：只有一台模拟器，只验证信令面，不验证 WebRTC 音视频。
