# P0-23 RED evidence

Base: `e7458f0cd` (`origin/main` at branch start).

With the pre-fix navigation code, the new source-level regression gate fails 3/3:

```
TwoPaneChatDetailReuseSourceTest > twoPaneRouteCarriesMessageId FAILED
TwoPaneChatDetailReuseSourceTest > twoPaneHostUsesNonReusingNavigationAndForwardsCallbacks FAILED
TwoPaneChatDetailReuseSourceTest > mainContainerAndTopLevelSecretChatUseReplacingNavigation FAILED
```

The old code navigated to the same `chat_detail/{chatId}` / `chat_detail_two_pane/{chatId}`
route with `launchSingleTop = true`, which reuses the top `NavBackStackEntry` and its
`SavedStateHandle`; `ChatDetailViewModel` only reads `chatId` in `init`, so the right pane
kept the previous conversation and secret-chat navigation reused the normal-chat VM.
