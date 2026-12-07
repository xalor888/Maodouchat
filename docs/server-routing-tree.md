# Ktor 路由解析：为什么「按前缀分组」不值得做

第 8 轮的假设是：`plugins/` 下 607 个路由文件都把 `get("/api/...")` 挂在根上，路由匹配
可能在逐条扫描全部 330 条 `/api` 路由，所以把注册改成 `route("/api") { ... }` 能省开销。

**结论：不会。Ktor 在注册时就已经是按段建 trie，分组只是同一个 trie 的另一种写法；
实测路由解析只占 CPU 样本的 3–5%，理论收益上限 < 5%，因此不做这次重排。**

## 结构证据

Ktor 2.3.7 的 `Route.get("/api/res1/op2")` 会调用 `Route.createChild(...)`，把 path 按
`/` 拆成 `PathSegmentConstantRouteSelector` 逐段挂成一条链。所以：

- 根节点（`Routing` 本身）只有 **1 个**子节点：常量子段 `api`；
- `api` 层的兄弟数 = 资源名个数（不是 330）；
- 每个资源层的兄弟数 = 该资源下的操作数。

`route("/api") { route("/res1") { get("/op2") } }` 建出来的链完全相同。
`KtorRoutingGroupingTest` 用 330 条与真实路由同形的 path 建两棵树，断言：

1. 两棵树的逐层 selector 完全一致（`describe(root)` 字符串相等）；
2. 根 1 个子节点、api 层 30 个、资源层 11 个（对应 30×11 = 330 条路由）；
3. 两种写法对同一路径给出相同的 200/404。

运行：`../gradlew test --tests "com.maodouchat.server.architecture.KtorRoutingGroupingTest"`
（2 例，绿）。

## 运行期证据

同一压测环境（18082 端口、H2 文件库、64 并发 × 4 接口），JFR `jdk.ExecutionSample`
（`settings=profile`，10ms 周期）里的栈占比：

| 栈帧 | 改前 | 改后 |
|---|---|---|
| `io.ktor.server.routing`（含 `RoutingResolveContext`） | 4.8%（4.3%） | 3.6%（3.2%） |
| `io.ktor.server.auth` | 1.4% | 1.1% |

路由解析只占 3–5% 的样本，且其中大部分是 `RoutingResolveContext` 的 selector 求值与
参数解析（`{}` 段），不是「兄弟节点太多」。任何 trie 结构的改写，能赢的上限也就是这几个
百分点，还要用 607 个文件的搬移风险去换——不值得。

## 顺带记录

- 上轮 JFR 里「45% 栈 / 9% self」的口径下，`RoutingResolveContext` 的高占比主要是
  `RoutingResolveTrace`/`CallLogging` 的路径字符串处理与 `ApplicationCall` 属性查找，
  不是常数段匹配；本轮压测没有复现 45%（见上表），以本轮实测为准。
- 如果以后要再压这块，可做的方向是「去掉 `/api` 前缀的重复解析」（缓存 path →
  segments）或减少拦截器数量，而不是把路由搬进 `route("/api")`。
