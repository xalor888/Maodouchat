# Release smoke evidence

Build: `8451ea61f` (`origin/main`, includes #2414 / #2415 / #2416)

Device: `emulator-5554`, Android 14 / API 34, user 10, 1080x2340 @ 440.
Account: `Qamedia C` (`u_579bc9fc-c18a-4ba0-9cd6-a42c72f98174`), data preserved with
`adb install -r`.

See `docs/release-smoke.md` for the check matrix and conclusions.

## Screenshots

| Check | Files |
| --- | --- |
| 1 cold start | `screenshots/final-01-cold-start.png` |
| 2 main screens | `screenshots/final-02a-contacts.png`, `screenshots/final-02b-explore.png`, `screenshots/final-02c-settings.png`, `screenshots/final-02d-chats-return.png` |
| 3 direct chat | `screenshots/final-03a-chat-open.png`, `screenshots/final-03c-chat-sent.png`, `screenshots/final-03d-longpress.png`, `screenshots/final-03e-message-actions.png`, `screenshots/final-03f-message-actions-closed.png` |
| 4 attachment | `screenshots/final-04a-photo-picker.png`, `screenshots/final-04b-image-compose.png`, `screenshots/final-04c-image-1s.png`, `screenshots/final-04d-image-7s.png`; RED: `screenshots/red-01-image-send-failed.png` |
| 5 group | `screenshots/final-05b-group-sent.png`, `screenshots/final-05c-group-members.png`, `screenshots/final-05d-group-members-closed.png` |
| 6 chat detail | `screenshots/final-06a-chatdetail-menu.png`, `screenshots/final-06b-starred.png`, `screenshots/final-06c-conversation-settings.png`, `screenshots/final-08b-media-center.png` |
| 7 settings | `screenshots/final-07a-security.png`, `screenshots/final-07b-notifications.png`, `screenshots/final-07c-privacy.png` |
| 8 notification / media | `screenshots/final-08-notification-center.png`, `screenshots/final-08b-media-center.png` |

## Logs

| File | Content |
| --- | --- |
| `logcat/final-01-cold-start.logcat` | cold-start window |
| `logcat/final-02-main-screens.logcat` | four-tab window |
| `logcat/final-03-direct-chat.logcat` | direct-chat send + message actions windows |
| `logcat/final-04-attachment.logcat` | image picker / upload / finalize window |
| `logcat/final-05-group.logcat` | group send + member list window |
| `logcat/final-06-chatdetail.logcat` | chat detail + media center window |
| `logcat/final-07-settings.logcat` | settings secondary pages window |
| `logcat/final-08-notification-media.logcat` | notification center + media center window |
| `logcat/final-full.logcat` | full final-build logcat from cold start through all checks |
| `logcat/final-stability.txt` | FATAL / ANR counts for the full log |
| `logcat/red-01-image-send-failed.logcat` | pre-#2416 attachment failure (RED) |
| `logcat/04-attachment.log` | raw pre-#2416 logcat around the attachment failure |
| `logcat/build-2416.logcat` | offline debug build log for the final commit |
