# P0-10 GREEN evidence

## JVM tests

Command:

```sh
./gradlew :app:testDebugUnitTest \
  --tests "com.maodouchat.AppBootstrapGateTest" \
  --tests "com.maodouchat.bootstrap.PushDaemonProcessGateSourceTest" \
  --tests "com.maodouchat.ClientArchitectureTest" \
  --offline --max-workers=2 \
  -Dorg.gradle.jvmargs="-Xmx4096m -Dfile.encoding=UTF-8" \
  -Pkotlin.compiler.execution.strategy=in-process
```

Result (`jvm-test-summary.txt`):

```
AppBootstrapGateTest                        tests=3  failures=0 errors=0
PushDaemonProcessGateSourceTest             tests=2  failures=0 errors=0
ClientArchitectureTest                      tests=27 failures=0 errors=0
```

`MaodouchatApp.kt` shrank from 684 to 673 lines; both hotspot cap maps were
tightened to 673 (`ClientArchitectureTest` passes).

Full `./gradlew :app:testDebugUnitTest` also passed:

```
classes=417 tests=5821 skipped=1 failures=0 errors=0
BUILD SUCCESSFUL in 22m 36s
```

See `jvm-full-unit-tests.txt`.

## Emulator (emulator-5558, Android 36 userdebug)

APK: `app/build/outputs/apk/debug/app-debug.apk` (`build-debug.txt`).

1. `device-emulator-pushdaemon.txt`
   - `am startservice .../PushDaemonService` started PID 16909 in
     `com.maodouchat:pushdaemon`.
   - `I/MaodouchatApp(16909): skip bootstrap in com.maodouchat:pushdaemon`
   - `/proc/16909/fd` contains no `maodouchat.db`.
   - The attempted background FGS restart is denied by Android 12+ background
     start rules (pre-existing behavior, caught and logged).
2. `device-emulator-subprocess-clean.txt` + `emulator-daemon-fd.txt`
   - Clean rerun while the main process stayed alive: daemon PID 17070,
     only the skip-bootstrap log plus `daemon restarting keepalive service`;
     no SQLite / MessagingV2Runtime log from that PID, no
     `/data/data/com.maodouchat/databases` fd.
3. `device-emulator-main-control.txt` + `main-process-chats.png`
   - Main process PID 16921 holds `databases/maodouchat.db`,
     `maodouchat.db-wal` and `maodouchat.db-shm`; chat list renders from the
     local SQLCipher DB. No crash.
   - The emulator has no working real-time connection
     (`Real-time connection unavailable. Reconnecting...`), so sending a live
     message was not verified.
4. `device-emulator-daemon-wakeup-foreground.txt`
   - With the app foreground, the daemon's explicit
     `startForegroundService(PushKeepAliveService)` succeeds:
     `isForeground=true`, `startRequested=true` in `dumpsys activity services`.

## Physical device (68d27120, Android 37 user)

`device-physical-68d27120.txt`: debug APK installed successfully. A direct
`am startservice` from the shell is rejected because the service is
`android:exported="false"` and the phone is a non-root user build
(`Requires permission not exported from uid 10292`). Explicit subprocess
verification therefore uses the rootable emulator above; the same APK installs
and runs on the phone.
