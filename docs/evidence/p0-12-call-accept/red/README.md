# P0-12 RED evidence

History: `origin/main` already contains the first P0-12 fix (`d2ccdf5f7` / #2513:
entry snapshot + BackHandler + the `IncomingCallRouteController` seam). #2517 was
rebased on top of that fix; its remaining delta is the idempotent route-exit guard,
because BackHandler / delayed DISCONNECTED / hang-up can race and pop the route twice.

With `CallNavigation.kt` temporarily restored to current `origin/main` (i.e. without
`IncomingCallExitGuard`), the source-level gate fails:

```
CallAcceptRouteSourceTest > incomingRouteSnapshotsPendingCallForTheEntryLifetime FAILED
    java.lang.AssertionError: 来电页退出必须经过幂等的 IncomingCallExitGuard
3 tests completed, 1 failed
```

The original pre-#2513 failure (old code re-read `peekPending()` on every recomposition
and popped immediately after `consumePending()`) is preserved in `jvm-source-gate.txt`.
#2517 keeps that fix (`remember(entryId)`, `BackHandler`,
`IncomingCallRoute(navController, entryId)`) and adds the guard.
