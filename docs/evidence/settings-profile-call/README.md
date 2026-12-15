# 设置页 / 个人资料页 设备截图

- 设备：`emulator-5558`（Google APIs x86_64，1080x2424，420dpi，`sys.boot_completed=1`）
- APK 来源 commit：`c6f9216b1`（`feat(settings): 设置一级页吸顶分组 + 外观/通知真实开关，新增个人资料页`）
- 账号：本次新建的本地测试账号（服务端 `http://10.0.2.2:8080`，dev 直注册）

## 截图

| 文件 | 内容 |
|---|---|
| `after/01-settings-home.png` | 设置一级页：吸顶「Appearance / Notifications」分组、56dp 行、24dp 图标 + 12dp 圆角主题底色、右侧值；通知开关为真实 `NotificationPreferences` 状态 |
| `after/02-settings-collapsed.png` | 点「Appearance」标题折叠该分组（箭头翻转，内容隐藏），「Notifications」保持展开 |
| `after/03-settings-scrolled.png` | 向下滚动：吸顶「Chats & storage」；安全与隐私分组（应用锁 / 密聊 / 阅后即焚 / 导出本机数据）与聊天壁纸、链接预览入口 |
| `after/04-settings-search.png` | 顶栏搜索入口展开「Search settings」过滤框（搜索入口可用） |
| `after/05-profile.png` | 个人资料页：头像 / 昵称 / Maodou ID / 状态 / 用户名 / 我的二维码入口 |

## 复现命令

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./gradlew :app:assembleDebug --offline --max-workers=2
adb -s emulator-5558 shell wm size reset
adb -s emulator-5558 shell wm density reset
adb -s emulator-5558 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5558 shell am start -n com.maodouchat/.MainActivity
# 登录后点底部 Settings，逐屏 `adb exec-out screencap -p > <file>.png`
```

## 未覆盖

- 通话页（来电全屏卡 / 已接听·挂断态 / 通话记录列表）：当前测试账号没有会话与对端，无法从 UI 进入通话/通话记录。几何由 `CallScreenGeometryTest`（135dp 头像 / 53.5dp 控制键 / 52dp 挂断键 / 60dp 接听键）与 `CallHistoryRowGeometryTest` 在 JVM 侧锁定；本项标注「设备阻塞：无会话/对端，无法进入通话页」，不给含糊结论。
