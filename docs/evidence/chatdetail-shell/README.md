# 聊天详情外壳（顶栏 / 输入栏 / 附件面板）证据

分支：`xalor888/md-chatdetail-shell-ui`，base `origin/main` @ `a0b9c4c91`。
APK：`app/build/outputs/apk/debug/app-debug.apk`（55MB，debug，API base `http://127.0.0.1:18081`，用于本机服务端）。

## 设备事实

- 物理机 `68d27120`（Xiaomi M332BF / MIUI）：`adb -s 68d27120 install -r app/build/outputs/apk/debug/app-debug.apk`
  返回原文 `Failure [INSTALL_FAILED_USER_RESTRICTED: Install canceled by user]`，应用无法安装；
  需机主在系统「USB 安装」中放行，本次无法继续。
- 模拟器 `emulator-5558`（AVD `test` / API 36）：按提供脚本
  `launchctl submit -l com.xalor.emutest -- /bin/bash /tmp/start_emu_test.sh` 启动后进程存在但不注册 adb，
  前台启动输出 `bad color buffer handle`、`Failed to find ColorBuffer`、
  `detected a hanging thread 'QEMU2 main loop'`，属于 pre-boot 图形栈崩溃；`emulator-5556` 不存在。
- 因此设备侧截图阻塞，改交 Robolectric NATIVE 真实 Compose 绘制截图（5 张）。

## 截图

| 文件 | 内容 |
|---|---|
| `01-composer-empty.png` | 空输入：麦克风形态 |
| `02-composer-text.png` | 有文本：发送箭头形态 |
| `03-attach-panel.png` | 附件面板 2×4（8 入口） |
| `04-reply-edit-strips.png` | 回复引用条 + 编辑提示条 |
| `05-topbar-scrolled.png` | 顶栏滚动后玻璃底 + 顶部透明两态 |

## 测试

- `ChatDetailComposerGeometryTest`：输入框 1→6 行上限、空文本麦克风/有文本发送、附件面板 8 入口。
- 全量 `:app:testDebugUnitTest` 与 `:app:lintDebug` 在 PR 中跑四门。

## 设备复测（emulator-5558，2026-12-15）

- 设备事实：`emulator-5558`（AVD `test`，API 36 headless，`wm size` 1080×2424 / `wm density` 420，
  `sys.boot_completed=1`）；复用现有 `launchctl` 托管实例，未自启模拟器。
- APK：`app/build/outputs/apk/debug/app-debug.apk`，来源 commit `f5c16e671`（main），
  sha256 `3feda9032db027f481253da190845cc19b0e2cca38dbbfdd8d4b06e32f80f282`，
  安装命令 `adb -s emulator-5558 install -r app/build/outputs/apk/debug/app-debug.apk`。
- 服务端：本机 `PORT=18081`（H2 内存库，`SEED_DEMO_USERS=true`），宿主 `8080 → 18081` 转发，
  App 经默认 `http://10.0.2.2:8080` 访问。双账号 E2E：`pm create-user` + `am switch-user`
  使用 Android User 0（`u1`）与 User 10（`u3`），各自保留独立设备密钥；两台设备均为 CONFIRMED。
- 截图命令：`adb -s emulator-5558 exec-out screencap -p > <file>`（截图前已执行
  `adb -s emulator-5558 shell wm size reset && adb -s emulator-5558 shell wm density reset`）。

| 文件 | 内容 |
|---|---|
| `device-after/01-composer-empty.png` | 空输入：麦克风形态（`Hold to talk`） |
| `device-after/02-composer-text.png` | 有文本：发送箭头形态（`Send`） |
| `device-after/03-attach-panel.png` | 附件面板 2×4（Image/Camera/view-once/Spoiler/Paste/Video/File/Voice） |
| `device-after/04-reply-strip.png` | 回复引用条（Reply to Bob Smith + 引用文本 + Cancel） |
| `device-after/05-topbar-glass.png` | 顶栏滚动后玻璃底（列表已滚动，标题栏进入玻璃态） |
