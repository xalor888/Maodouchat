# P0-09 GREEN evidence

## JVM regression tests

```sh
./gradlew :app:testDebugUnitTest \
  --tests "com.maodouchat.session.RebuildStorageLifecycleSourceTest" \
  --tests "com.maodouchat.session.LocalStorageRebuildCoordinatorTest" \
  --tests "com.maodouchat.ClientArchitectureTest" \
  --offline --max-workers=2 \
  -Dorg.gradle.jvmargs="-Xmx4096m -Dfile.encoding=UTF-8" \
  -Pkotlin.compiler.execution.strategy=in-process
```

Result (`jvm-test-summary.txt`):

```
RebuildStorageLifecycleSourceTest     tests=4  failures=0 errors=0
LocalStorageRebuildCoordinatorTest    tests=3  failures=0 errors=0
ClientArchitectureTest                tests=27 failures=0 errors=0
```

`LocalStorageRebuildCoordinatorTest` asserts:

- exact order `stop-runtime → stop-sender-key → cancel-work → close-database →
  clear-references → open-database → start-runtime`;
- the old repository still points at the closed DB (why references must be cleared),
  while the rebuilt repository points at a fresh open DB;
- after rebuild, `syncNow()` is no longer a direct `started=false` return and is invoked.

`MaodouchatApp.kt` shrank from 673 to 661 lines; both hotspot cap maps were tightened to 661.

Full `./gradlew :app:testDebugUnitTest` also passed:

```
classes=419 tests=5828 skipped=1 failures=0 errors=0
BUILD SUCCESSFUL in 30m 12s
```

See `jvm-full-unit-tests.txt`.

`./gradlew :app:lintDebug --offline` passed (see `lint-debug.txt`).

## Emulator instrumented rebuild (emulator-5558, Android 36)

The rebuild test is opt-in because it closes/reopens the real local DB:

```sh
adb -s emulator-5558 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5558 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5558 logcat -c
adb -s emulator-5558 shell am instrument -w -r \
  -e class com.maodouchat.session.LocalStorageRebuildInstrumentedTest \
  -e p009Rebuild true \
  com.maodouchat.test/androidx.test.runner.AndroidJUnitRunner
```

Result (`device-emulator-rebuild-instrumented.txt`):

```
OK (1 test)   Time: 0.609
```

Logcat proves the ordered lifecycle and the runtime restart inside the app process:

```
I/MessagingV2Runtime: started generation=1                 (initial runtime)
I/MaodouchatApp: rebuildLocalStorage step=STOP_MESSAGING_RUNTIME
I/MaodouchatApp: rebuildLocalStorage step=STOP_SENDER_KEY_RETRY
I/MaodouchatApp: rebuildLocalStorage step=CANCEL_BACKGROUND_WORK
I/MaodouchatApp: rebuildLocalStorage step=CLOSE_DATABASE
I/MaodouchatApp: rebuildLocalStorage step=CLEAR_REFERENCES
I/MaodouchatApp: rebuildLocalStorage step=OPEN_DATABASE
I/MaodouchatApp: rebuildLocalStorage step=START_RUNTIME
I/MessagingV2Runtime: started generation=1                 (new runtime after rebuild)
D/MessagingV2Runtime: syncNow generation=1                 (no longer `started=false` early return)
```

The test also asserts the DB object changed and is open, the three app-level
repositories were replaced, `chatRepository.getActiveChats()` can still be collected,
and `notificationCenter.snapshot()` does not hit a closed DB.

After an emulator reboot the first instrumentation attempt hit Android's 30s
`failed to complete startup` ANR while ART was still unzipping the 53MB debug APK
(`ApplicationLoaders.getClassLoader` in the ANR stack, before any app code). Running
`adb shell cmd package compile -m speed -f com.maodouchat` (and the test APK) removed
that environmental startup cost; the final run above is the post-dexopt result.

## Message send limitation

The debug APK points at `http://10.0.2.2:8080`. No backend is listening there during
this run (`curl localhost:8080/api/health` → connection refused; emulator ping to
`10.0.2.2` lost 100%, see `backend-unavailable.txt`). A live send/receive message was
therefore not verified; no result is fabricated here. The rebuild path itself is verified
on-device through the instrumented test and the runtime/database/repository assertions.
