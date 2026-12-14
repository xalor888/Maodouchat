# P0-09 RED evidence

Base: `b961a386a` (`origin/main` at branch start).

Command (only the new source-level regression test, before the fix):

```sh
./gradlew :app:testDebugUnitTest \
  --tests "com.maodouchat.session.RebuildStorageLifecycleSourceTest" \
  --offline --max-workers=2 \
  -Dorg.gradle.jvmargs="-Xmx4096m -Dfile.encoding=UTF-8" \
  -Pkotlin.compiler.execution.strategy=in-process
```

Result (`jvm-source-gate.txt`): 4 tests, 4 failed.

- `rebuild delegates to ordered lifecycle that restarts runtime` FAILED:
  old `rebuildLocalStorage` closed/nulled storage but never opened a new DB or restarted
  `MessagingV2Runtime`.
- `app level repositories are not lazy caches over the closed database` FAILED:
  `notificationCenter` / `userRepository` / `chatRepository` were `by lazy` and kept
  DAOs from the closed SQLCipher instance.
- `notification center resolves database provider per operation` FAILED:
  `NotificationCenterRepository` cached `AppDatabase by lazy(databaseProvider)`.
- `login success hook ensures runtime is started` FAILED:
  there was no unified login hook to re-start a runtime created after rebuild.
