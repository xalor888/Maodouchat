# P0-23 GREEN evidence

## JVM / Robolectric

```sh
./gradlew :app:testDebugUnitTest \
  --tests "com.maodouchat.ui.navigation.TwoPaneChatDetailReuseSourceTest" \
  --tests "com.maodouchat.ui.navigation.TwoPaneChatDetailNavigationTest" \
  --tests "com.maodouchat.ui.navigation.AdaptiveShellLayoutTest" \
  --tests "com.maodouchat.ClientArchitectureTest" \
  --offline --max-workers=2
```

- `TwoPaneChatDetailReuseSourceTest`: 3/3
- `TwoPaneChatDetailNavigationTest`: 2/2
  - two-pane Alice → Bob replaces the old entry and carries `messageId=m2`;
  - normal chat → secret chat replaces the normal entry (previous back stack is `root`).
- `AdaptiveShellLayoutTest`: existing Compact/Expanded/width-switch regressions still pass.
- `ClientArchitectureTest`: 27/27, including hotspot caps and UI persistence budget.

## Device, phone + tablet

The shared emulator-5558 kept being uninstalled by other workers, so verification used an
isolated `matrixshots` AVD on `emulator-5572` with the same real H2 server (port 8080,
seeded `alex`/`alice`/`bob`) already used for call testing.

Phone form (`device-phone-chat-list.txt`, `phone-chat-list.png`):

```
Physical size: 1080x2400
Physical density: 420        # ≈ 411dp → Compact
text="Chats"
text="Alice Chen"
content-desc="Chats" / "Contacts" (bottom nav)
```

Tablet form (`device-tablet-two-pane.txt`, `tablet-two-pane.png`,
`tablet-alice-open.png`, `tablet-bob-open.png`, `tablet-secret-chat.png`):

```
Override size: 1600x2560
Override density: 240        # ≈ 1067dp → Expanded
text="Chats"
text="No conversation selected"
text="Select a conversation to start chatting"
```

After tapping `Alice Chen`, the right pane header is `Alice Chen`; after tapping
`Bob Smith`, the right pane header becomes `Bob Smith` (new entry/VM, not the old
chatId). From the `Bob Smith` conversation, `More → Start secret chat → Done → OK`
switches the right pane header to `Secret chat`, proving the single-chat → secret-chat
navigation also replaced the entry/VM.

`lintDebug` passed; screenshots and exact UI-tree excerpts are in this directory.
