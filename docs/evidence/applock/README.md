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

脚本：`/tmp/md/repro-applock-device.sh`（完整调用与输出见
`2026-12-02-device-baseline-run.log`）。步骤：

1. 安装基线包并开启应用锁。
2. 打开小组件配置页，先确认锁屏，再用 `emu finger touch 1` 完成真实解锁。
3. 按 HOME，开启「不保留活动」让 Activity 保存 `icicle` 后 `onDestroy`。
4. `kill -9` 杀掉进程，确认 `pidof` 为空、系统仍保留该 Activity 的
   `mHaveState=true`（`2026-12-02-device-baseline-after-home-state.txt`，数据来自
   `dumpsys activity activities` 的 `mIcicle=Bundle[...2864]`）。
5. 重新打开同一 task。

结果：进程号 `19706 → 19913`（`PID_BEFORE/PID_NEW` 见运行日志），任务直接显示
`Widget settings / Choose conversations... / Save`，**无锁屏**。
证据：`2026-12-02-device-baseline-process-death-content.png` / `.xml`。

这是真正的进程死亡恢复：新进程从系统保留的 saved state 重建 Activity，且没有进程内
`authenticatedUserId`。

### 绿灯：修复包

完全同样的脚本换装修复包（`/tmp/md/app-debug-releasekey.apk`）。关键输出：

```text
PID_BEFORE=20186
PID_AFTER=GONE
PID_NEW=20393
MISSING: Widget settings
VISIBLE: Unlock Maodouchat
```

证据：`2026-12-02-device-fixed-process-death-locked.png` / `.xml`；
`2026-12-02-device-fixed-coldstart-locked.png` 作为冷启动补充。

## 附：排除项

原探针 `AppLockGateRestoreProbeTest` 在 `locked=true` 下从未触发解锁，恢复后 content=0
只说明“锁着”，不能说明 saved state 安全。本轮的 `AppLockGateRestoreTest` 先断言真实解锁后
content 可见（`app-content`），再做恢复，因此红灯断言有效。
