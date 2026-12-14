# 发现（Explore）UI 重做（对标 Murexide）证据

分支：`xalor888/md-contacts-explore-ui`。APK：`app/build/outputs/apk/debug/app-debug.apk`
（commit `adc10f3bc`，sha256 `9e0ec8ba22610508…`）。

## 几何（改前 → 改后）

| 项目 | 改前 | 改后 | 目标 |
|---|---:|---:|---:|
| 作者头像 | 48dp | **40dp** | 40dp |
| 正文 | 16sp / 24sp | **15sp / 21sp** | 15 / 21 |
| 单图圆角 | 14dp | **12dp** | 12dp |
| 九宫格圆角 | 12dp | 12dp | 12dp |
| 九宫格间距 | 6dp | **2dp** | 2dp |
| 单图比例 | 16:10 | **4:3（0.82 宽）** | 按比例 |
| 操作图标 | 20dp | 20dp | 20dp + 计数 |
| 浮钮 | 40dp 图标按钮 | **ExtendedFAB「新内容」** | 新内容浮钮 |

## 实现

- 卡片：作者行（40dp 头像 + 昵称 + 合并时间行 + 更多菜单）、正文 15sp/21sp、图片网格（12dp 圆角 / 2dp 间距）、操作栏（赞/评论/分享 20dp 图标 + 计数；复制/点赞者弹层行为不变）。
- 刷新与加载：沿用 `PullToRefreshLayout`；加载更多为带「加载中…」文案的底部条；滚动后出现「新内容」ExtendedFAB。
- 评论/点赞弹层：逻辑不变，仅将评论底部弹层改为 `surfaceContainerLow` + 24dp 顶部圆角。

## 截图（Robolectric NATIVE，3 张）

设备 `emulator-5558` 在准备截图时因宿主 load 50–70 导致 `system_server` 崩溃重启
（`DEAD_OBJECT` → 重启后 `mCurrentFocus=null`），按约束未自行重启模拟器；发现页截图改交
Robolectric NATIVE 真实 Compose 绘制（`ContactsExploreScreenshotEvidenceTest`）：

| 文件 | 内容 |
|---|---|
| `after/01-post-card.png` | 动态卡片：40dp 作者头像、15sp/21sp 正文、操作栏计数 |
| `after/02-image-grid.png` | 九宫格：12dp 圆角 / 2dp 间距 |
| `after/03-single-image.png` | 单图：4:3 比例 / 12dp 圆角 |

截图命令：`JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew :app:testDebugUnitTest --offline --max-workers=2 --tests 'com.maodouchat.ui.screen.contacts.ContactsExploreScreenshotEvidenceTest'`

## 测试

- `ExploreRedesignTest`：正文 15/21、12dp 圆角与 2dp 间距、单图 4:3、40dp 作者头像、操作栏计数与赞/评论/分享点击。
- `ExplorePostCardBehaviorTest`：时间行合并、复制/分享、更多菜单懒组合行为保持。
- `ExploreTokenLiteralRatchetTest`：explore 硬编码 dp 16 → 16（新增 0）。
