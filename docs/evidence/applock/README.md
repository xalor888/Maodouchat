# App 锁「状态恢复」复核证据（2026-12-02）

基线：`origin/main` @ `8c3bdd5fd`；修复分支：`fix/applock-restore-bypass`。
设备：`emulator-5554`，Android 14，已录入指纹（`emu finger touch 1` 可完成认证）。

## 结论

红灯成立，但受影响面比主 bot 假设的窄：

- **主 Activity 不受影响**：`MainActivity` 解锁后在 `onUnlocked` 里把 `showAppLock=false`，
  整个 `AppLockGate` 立即离开 composition，saved state 里根本没有 `unlocked=true`。
- **小组件配置页受影响**：`ConversationWidgetConfigActivity` 解锁后仅把 `requiresUnlock`
  改为 `false`，`AppLockGate` 仍留在 composition。`rememberSaveable` 把 `unlocked=true`
  写入 Activity saved state；恢复时 composable 以 `locked=true` 重建，却优先恢复
  `unlocked=true`，直接渲染会话选择内容。

修复：`AppLockGate` 的 `unlocked` 改为进程内 `remember(locked)`，不再写 saved state。
`AppLockPolicy` / `AppLockManager` 的判定逻辑未改动。

## 单元复现（Robolectric）

红灯命令：

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./gradlew --offline :app:testDebugUnitTest \
  --tests 'com.maodouchat.security.AppLockGateRestoreTest'
```

原始输出：`2026-12-02-applock-restore-red.log` / `.xml`

关键行：

```text
AppLockGateRestoreTest > widgetConfigRestoreKeepsLockWhenGateStaysComposed FAILED
MAIN_RESTORED_CONTENT=0
WIDGET_RESTORED_CONTENT=1
```

测试用真实 `BiometricPrompt` 的 `BiometricViewModel` 成功回调完成解锁（不是直接改
`unlocked`），随后保存 Activity state、销毁并以同一 Bundle 重建。`CONTENT=1` 即恢复后
直接渲染内容、锁屏不可见。

绿灯命令：

```sh
./gradlew --offline :app:testDebugUnitTest \
  --tests 'com.maodouchat.security.AppLockGateRestoreTest' \
  --tests 'com.maodouchat.security.AppLockManagerProcessRestoreTest'
```

原始输出：`2026-12-02-applock-restore-green.log` / `.xml`、`2026-12-02-applock-manager-process-marker.xml`

关键行：

```text
MAIN_RESTORED_CONTENT=0
WIDGET_RESTORED_CONTENT=0
```

## 设备复现

### 红灯：基线包（1.5.9 版本号，同 release 签名）

1. 安装基线包：
   `adb -s emulator-5554 install -r -d /tmp/md/app-debug-baseline-releasekey.apk`
2. 开启应用锁：Security Center → 向下滚动 → App lock 开关。
3. 打开小组件配置页：
   `adb -s emulator-5554 shell am start -n com.maodouchat/.widget.ConversationWidgetConfigActivity --ei appWidgetId 1`
4. 指纹解锁：`adb -s emulator-5554 emu finger touch 1`
5. 按 HOME 再点开同一个小组件配置任务。

结果：直接显示 `Widget settings / Choose conversations... / Save`，**无锁屏**。
证据：`2026-12-02-device-baseline-initial-locked.xml`（初始锁屏）、
`2026-12-02-device-baseline-unlocked-then-home-relaunch.png` / `.xml`（重开后直接进内容）。

限制说明：该 emulator 的 `am kill` 对前台任务不生效（`pidof` 不变），`kill -9` 后任务栈
被丢弃、重开是全新实例，无法保留 Activity saved state；因此设备证据走的是
“解锁 → HOME → 重开同一任务”的 Activity 恢复路径，而不是真正的进程死亡。进程死亡等价的
`savedInstanceState` 恢复由上面的 Robolectric 测试严格覆盖（同一 Bundle 重建）。

### 绿灯：修复包

同样的步骤换装修复包（`/tmp/md/app-debug-releasekey.apk`）：

```text
FIRST_LAUNCH → Unlock Maodouchat
AFTER_UNLOCK → Widget settings
AFTER_REOPEN → Widget settings   # 同任务仍在内存，未重建
```

冷启动（`am force-stop` 后重开）则稳定出锁屏：

```text
AFTER_COLD_START → Unlock Maodouchat
```

证据：`2026-12-02-device-fixed-unlocked-visible.png` / `.xml`、
`2026-12-02-device-fixed-coldstart-locked.png` / `.xml`。

另有一次 `kill -9` 后的修复包验证：重新打开同样先出 `Unlock Maodouchat`
（`2026-12-02-device-widget-after-process-kill.png` / `.xml`）。

## 附：排除项

原探针 `AppLockGateRestoreProbeTest` 在 `locked=true` 下从未触发解锁，恢复后 content=0
只说明“锁着”，不能说明 saved state 安全。本轮的 `AppLockGateRestoreTest` 先断言真实解锁后
content 可见（`app-content`），再做恢复，因此红灯断言有效。
