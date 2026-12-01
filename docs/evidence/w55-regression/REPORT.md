# W55 regression report

> 归档说明：本目录是 2026-12-01 W55 真机回归证据的仓库副本。原报告中的 `/tmp/md/qa/regression/...` 路径对应本次采集；关键截图/布局 dump 已复制到本目录。

Build/evidence validity: current main APK `cba6519cc`, installed `2026-12-01 15:26:17`. All pre-15:26 evidence directories are stale and are not used for PASS/FAIL judgments.

## P0-2 Outbox terminal state (#2373 + #2374)
- Terminal state: **PASS**. In a clean Alice chat, baseline send reached SENT; offline send of `w55-clean-fail-single` changed in place to `Send failed` while chat remained open (first observed near T4:00). Long-press showed `RetryMessageDialog` with Delete/Retry actions.
- Recovery self-heal: **FAIL, with environment caveat**. Network was restored (`iptables -F OUTPUT`; no DROP remained), but after Retry the message remained FAILED. Force-restart plus another Retry also remained FAILED. App logcat was silent, consistent with the server restart invalidating the app session/token; therefore this recovery subcase is not clean enough to prove a product regression.
- Backlog observation (not a P0-2 criterion): the polluted queue showed 6 messages over 23 minutes with only 1 reaching `Send failed`, suggesting head-of-line blocking.
- Evidence: `/tmp/md/qa/regression/p0-2-clean-newapk/` (especially `monitor-*.png/xml`, `retry-dialog.png`, `failed-longpress.xml`, `recovery-*.png/xml`, and `recovery-restart/`).

## P0-3 Empty-identity red banner (#2359)
- **PASS**. Entered an empty Alice Chen chat with no device records: no identity/security warning. Offline state showed only `Real-time connection unavailable. Reconnecting…`, which is expected connectivity UI.
- Evidence: `/tmp/md/qa/regression/p1-6-newapk/alice-empty-chat.png` and `profile-alice.xml`; historical offline-banner capture is in `/tmp/md/qa/regression/p0-3-empty-identity/alice-historical-banner.xml`.

## P1-6 W33 smoke checks
- **PASS**. Light/dark multiselect docks captured after settling on the new APK: `/tmp/md/qa/regression/p1-6-newapk/40-multiselect-settled-light-new.png` and `41-multiselect-settled-dark-new.png`; pixel inspection found no continuous bright band (light dock background sampled around `(231,234,237)`, with surrounding dock colors similar).
- Landscape dock: **PASS**. `/tmp/md/qa/regression/p1-6-newapk/43-multiselect-landscape-light.png` shows the dock bottom-anchored (dock y≈810–986 in landscape), above navigation area and not over chat rows.
- Subtitle right edge: **PASS**. Node edge ended at x=1041 on a 1080-wide display, leaving 39px (~15dp); no clipping.

## P1-7 Date pill and image grid
- Date contrast: **PASS**. Light 14.80:1, dark 14.26:1; stable-state crops: `/tmp/md/qa/regression/p1-7-newapk/00-chatdetail-light-today-crop.png` and `01-chatdetail-dark-stable-today-crop.png`.
- Dark entry readability: **PASS with capture caveat**. Stable/1s captures show readable date pill; raw first-frame captures were missed or showed the chat list rather than chat content. Captures are `03-dark-cold-enter-1s.png`, `03-dark-cold-enter-stable.png`, and related `04-*` files.
- Nine-grid: **PASS with product constraint**. The app picker enforces 9 images, server allows 9, and the created nine-image post rendered 9 image nodes without an overflow label. Therefore the requested 17-image `(+N)` case is N/A as a product capability, not a truncation failure. Evidence: `/tmp/md/qa/regression/p1-7-newapk/21-ninegrid.png` and `22-explore-after-refresh.xml/png`.

## P2-12 Comment count
- **PASS**. Comment created via API for `W55 nine final`; detail and list API `commentCount` moved 0→1, and author-view UI showed Comment=1. After deletion, API moved 1→0 and re-entered UI showed Comment=0.
- Minor refresh observation: while the author post view stayed open, it continued displaying 1 after server deletion; closing/re-entering refreshed it to 0. This is view-refresh behavior, not a count discrepancy.
- Evidence: `/tmp/md/qa/regression/p2-12-comment-count/post-view-after-add.png`, `post-view-after-add.xml`, `post-view-after-delete-reenter.png`, `post-view-after-delete-reenter.xml`, and `p2-12-*.json`.

## Defects / observations
1. Outbox recovery self-heal: last observed FAILED after network restore, even after app restart and Retry. Current run was contaminated by a server restart/token invalidation; needs a clean rerun on a stable server before treating as a product FAIL.
2. Outbox backlog/head-of-line blocking: with several queued messages, only the first message reached terminal failure during the observation window.
3. Author post view does not live-refresh an externally deleted comment count; re-entry refreshes correctly.
