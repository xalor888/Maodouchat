# P0-12 GREEN evidence

## JVM / Robolectric

```sh
./gradlew :app:testDebugUnitTest \
  --tests "com.maodouchat.ui.navigation.CallAcceptRouteSourceTest" \
  --tests "com.maodouchat.ui.navigation.IncomingCallExitGuardTest" \
  --tests "com.maodouchat.ClientArchitectureTest" \
  --offline --max-workers=2
```

```
CallAcceptRouteSourceTest          tests=3  failures=0 errors=0
IncomingCallExitGuardTest          tests=1  failures=0 errors=0
ClientArchitectureTest             tests=27 failures=0 errors=0
```

The rebased branch keeps #2513's `IncomingCallRouteController` seam and its
`app/src/androidTest/.../IncomingCallRouteTest.kt` (accepting keeps the route, failed
accept returns home, back while ringing rejects); `:app:compileDebugAndroidTestKotlin`
passes. The #2517 delta makes `exitRoute` idempotent so BackHandler + delayed disconnect
+ hang-up cannot pop twice.

`./gradlew :app:lintDebug --offline` passed.

## Real device call (emulator-5558, H2 server on 8080)

Started the real server with seeded demo users:

```sh
APP_ENV=development HOST=0.0.0.0 PORT=8080 \
JWT_SECRET=e2e-local-secret-12345678901234567890 \
DATABASE_URL='jdbc:h2:mem:p012-call-e2e;DB_CLOSE_DELAY=-1' \
DATABASE_DRIVER=org.h2.Driver SEED_DEMO_USERS=true \
bash -c 'cd server && exec ../gradlew run --no-daemon --console=plain'
```

Logged the app in as `alex@example.com` (u1), then logged in as `alice@example.com`
(u2) over HTTP, created a direct chat and sent a real `offer` to u1.

Ringing (`device-emulator-ringing.txt`):

```
Call id=TC@3, state=RINGING,
  tpac=ComponentInfo{com.maodouchat/com.maodouchat.telecom.MaodouchatConnectionService},
  prop=[ self_mng], voip=true
```

App UI while ringing:

```
text="Alice Chen"
text="Incoming call…"
content-desc="Accept"
```

After tapping Accept (`device-emulator-accept-no-pop.txt`), 5 seconds later:

```
topResumedActivity=com.maodouchat/.MainActivity
text="Alice Chen"
content-desc="Hang up"
(no Chats / Search chats — the route did not pop)
```

Logcat shows the call actually moved into media setup after accept
(`WebRtcNativeLibraryLoader` downloaded/loaded `libjingle_peerconnection_so.so`,
`PeerConnectionFactory` network/signaling/worker threads ready), not a route teardown.
The later disappearance of the remote peer (no real second WebRTC endpoint) ended the
call; the P0-12 regression — immediate pop on the first recomposition after
`consumePending()` — was not observed.
