# 第四轮 polish 设备证据（PR：设置重复标题 / 服务端错误本地化）

采集设备：Android 模拟器（1080×2424，420dpi，手势导航），系统语言 **English (en-US)**，
明暗两套外观各采一份。账号：`alex@example.com`（本地服务端 10.0.2.2:8080）。

| 文件 | 对应问题 | 说明 |
|------|----------|------|
| `01-global-search-empty-light.png` | Global Search 空态 | 统一 `EmptyState`（圆形图标容器 + 标题 + 行动），浅色 |
| `02-global-search-empty-dark.png` | Global Search 空态 | 同上，深色 |
| `03-notifications-message-channel-no-duplicate-header.png` | 同屏重复标题 | 通知页 `Message channel` 只出现一次（#2327 已修，本轮沿用） |
| `04-notifications-dnd-no-duplicate-header.png` | 同屏重复标题 | 通知页 `Do not disturb` 分组标题已去掉（本轮新增） |
| `05-general-chat-wallpaper-no-duplicate-header.png` | 同屏重复标题 | 通用页 `Chat wallpaper` 只出现一次（本轮新增） |
| `06-general-language-clear-cache-no-duplicate-header.png` | 同屏重复标题 | 通用页 `Language` / `Clear cache` 只出现一次（本轮新增） |
| `07-server-current-server-no-duplicate-header.png` | 同屏重复标题 | 服务器页 `Current server` 只出现一次（#2327 已修，本轮沿用） |
| `08-security-signed-in-devices-no-duplicate-header.png` | 同屏重复标题 | 账号安全页 `Signed-in devices` 只出现一次（本轮新增） |
| `09-settings-server-error-localized-en.png` | **英文界面显示中文服务端错误** | 服务端回 `原密码错误` / `WRONG_PASSWORD`，英文界面显示 **Incorrect password** |
| `10-general-dark-no-duplicate-header.png` | 同屏重复标题（深色） | 通用页深色，无重复标题、对比度正常 |
| `11-settings-bottom-dock-padding.png` | 一级页底部被 Dock 压住 | `Share profile` / `About` 完整可见可点（#2321 已修） |
| `server-raw-error-change-password.json` | 证据 | 服务端原始响应：`{"error":"原密码错误","code":"WRONG_PASSWORD"}` |

## `09` 的复现路径

1. Settings → Security Center → Change password
2. Old password 填 `wrongpass`，New/Confirm 填 `newpass12345`
3. 点 `Change password`

服务端（`POST /api/users/change-password`）返回：

```json
{"error":"原密码错误","code":"WRONG_PASSWORD"}
```

客户端按 **error code**（`WRONG_PASSWORD`）映射到当前语言的文案，英文界面显示
**Incorrect password**，不再外泄中文原文。
