# P0-10 RED evidence

Base: `032004a6502fc4b58b99d1307390e6282c48d8a8` (`origin/main`).

Command (after adding only the source-level regression test, before the fix):

```sh
./gradlew :app:testDebugUnitTest \
  --tests "com.maodouchat.bootstrap.PushDaemonProcessGateSourceTest" \
  --offline --max-workers=2 \
  -Dorg.gradle.jvmargs="-Xmx4096m -Dfile.encoding=UTF-8" \
  -Pkotlin.compiler.execution.strategy=in-process
```

Result (`jvm-source-gate.txt`):

```
PushDaemonProcessGateSourceTest > onCreate gates subprocess before app bootstrap FAILED
    java.lang.AssertionError at PushDaemonProcessGateSourceTest.kt:28
1 test completed, 1 failed
```

The assertion message is `onCreate 顶部必须调用 shouldRunAppBootstrap 进程门禁`:
the old `MaodouchatApp.onCreate()` contains no process-name check, so the test fails
before the fix and passes after it.
