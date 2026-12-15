# 群聊与群管理屏几何重做（对标 Murexide）

设备：`emulator-5558`（AVD `test`），截图前已执行 `wm size reset` / `wm density reset`（1080×2424 @ 420dpi）。
账号：`alex@example.com`（demo seed），群：`Design Crew`。

## 几何口径（对标 Murexide）

参考：`reference/Murexide/.../ui/components/SettingsCard.kt`（`settingsItemShape` / `SettingsGroupSurface` /
`SettingsGroupHeader` / `SettingsItem`）与 `ui/chat/components/GroupMemberSheet.kt`。

| 项目 | 改前 | 改后 | 来源 |
|---|---|---|---|
| 设置/成员/审计行表面 | 平铺 `surface` + 分隔线 | **分段表面** `surfaceContainerHigh`，组外角 24dp / 组内角 4dp | `MaodouDesign.Group` + `groupSettingsShape` |
| 分段表面内边距 | 无 | 横向 16dp、纵向缝隙 1dp | `Group.surfaceHorizontal/Vertical` |
| 分组标题 | `labelLarge` + secondary | **`titleSmall` + primary**，左 32dp / 上 16dp / 下 8dp | `GroupSettingsHeader` |
| 设置项内容内边距 | 16×10dp | **16×12dp**，副标题 `bodySmall` + 4dp 行距 | `Group.itemHorizontal/Vertical/SubtitleGap` |
| 设置项图标 / 尾箭头 | 18–24dp 混用 | **24dp / 20dp** | `Group.itemIcon/itemEndIcon` |
| 成员行 / 候选行 | 16×10dp、36dp 头像、`labelSmall` 副标题 | **20×10dp、40dp 头像、`bodySmall` 副标题** | `Group.member*` + `AvatarSize.GROUP_MEMBER` |
| 群头像（总览/编辑） | 80dp / 88dp 混用 | **88dp** | `Group.avatar` |
| 群玩法按钮高 | 104dp 裸值 | **104dp token** | `Group.featureHeight` |
| 邀请二维码容器 | 248dp 裸值 | **248dp token** | `Group.inviteQr` |
| 群详情媒体最大高 | 560dp 裸值 | **560dp token** | `Group.mediaMaxHeight` |
| 审计分隔线起点 | 52dp 裸值 | 分段表面取代分隔线 | 删除裸值 |

## 硬编码 dp 棘轮

```text
群管理文件（group/* + GroupDetail*）      5 -> 0   （全部收进 MaodouDesign.Group）
chatdetail/**（含气泡/输入栏等未动文件） 21 -> 16
```

`app/lint-baseline.xml` 未改动。`GroupDetailScreen.kt` 366 → 362 行（热点棘轮只降不升）。

## 截图

| # | 场景 | 改前 | 改后 |
|---|---|---|---|
| 01 | 群详情总览（88dp 群头像 / 分组标题 / 分段表面） | `before/01-group-detail.png` | `after/01-group-detail.png` |
| 02 | 成员列表 + 候选成员（40dp 头像 / 20×10dp 内边距 / 分段表面） | `before/02-group-members.png` | `after/02-group-members.png` |
| 03 | 群邀请二维码（248dp 容器 token 化，值不变） | `before/03-group-invite.png` | `after/03-group-invite.png` |
| 04 | 编辑群资料（设置项 16×12dp 内边距 / 分段表面 / 88dp 头像） | `before/04-group-edit.png` | `after/04-group-edit.png` |

改前取自未改动 main 的 debug APK，改后取本次分支构建；同一账号、同一群、同一尺寸。

## 回归测试

- `GroupManagementGeometryTest`：分段圆角（24/4）、表面 16/1dp 内边距、标题 32/16/8dp 内边距、
  成员行 20/10dp 内边距、全部 `MaodouDesign.Group` token 值。
- `GroupAdminSettingsUiTest`：既有成员上限/解散对话框行为未变。
