# Performance and resource use

OneHZ is event-driven: no polling loop, no wake lock, no periodic alarm and no background
network. This document records the hot paths, the caches that keep them cheap and how to
measure them.

## Hot paths

1. **Touch → policy → settings write.**
   - Inside the privileged Shizuku UserService, touch edges are read directly from
     `/dev/input/eventX` using `Os.poll` + `Os.read` into a reused fixed buffer
     (`BinaryEvdevParser`), with zero child `getevent` processes and zero per-event String or
     Regex allocations during scrolling. Direct `getevent -lt` remains an automatic fallback if
     direct device open is denied.
   - A touch edge posts to the `OneHzEngine` thread, which resolves the policy using cached
     `ProfileStore`, `ActivationRulesStore`, `DisplayRates`, `ecoActive` and battery state (no
     per-touch `PowerManager`, `BatteryManager`, `DisplayManager` or `Calendar` work on the hot
     path).
   - `SessionArbiter` writes refresh-rate settings through `DirectSettingsClient`, which invokes
     Android's `SettingsProvider` (`IContentProvider.call`) directly over Binder inside the
     privileged process — zero subprocess forks per touch (with `/system/bin/cmd settings` as
     automatic fallback). On HyperOS, hot-path writes trust the Binder/exit result instead of
     performing a synchronous read-back on every touch; on-demand verification stays in
     `verifySettings()` / `audit()`.
2. **OneHZ app resume.** Reopening the app reconciles the system state and refreshes the
   foreground/video at most once every five seconds. Screen-on keeps the immediate path.
3. **Foreground and PiP changes.** The `ITaskStackListener` callback triggers a structured read
   through `TaskManagerForegroundResolver` (`ActivityTaskManager` Binder, debounced at 80 ms),
   returning both the focused package and any pinned (PiP) task in a single Binder call without
   spawning `dumpsys activity activities`. An AppOps foreground watcher
   (`WATCH_FOREGROUND_CHANGES`) reuses the same debounced query as a best-effort supplement.
   `dumpsys activity activities` (with its 1 MB cap for large One UI dumps) remains the
   automatic fallback if the Binder route fails.
4. **Video detection (zero periodic timer).** A privileged probe runs only on discrete events:
   touch-up (1.8 s later), entering the resting step, local `AudioPlaybackCallback` start and
   stop transitions (`audio-start` / `audio-stop`), privileged foreground-scoped playback
   signals (`playback-start`), foreground changes and a bounded retry while media audio is
   active. There is no periodic video recheck timer while playing.
   - The privileged service checks its short TTL cache (800 ms) using the Binder task snapshot
     before running any dump.
   - Process PIDs for active video codecs or media players are resolved by reading
     `/proc/<pid>/cmdline` in-process for only the candidate PIDs instead of spawning `ps -A`
     (kept only as a fallback if procfs is unreadable).
   - Failed dumps return `UNKNOWN` instead of a false negative.
   - **Try to match video rate** keeps the configured minimum as fallback and lets Android choose
     a compatible rate from the reported video rate; it does not add polling or MediaCodec probes.
5. **Battery and idle controllers.**
   - `ACTION_BATTERY_CHANGED` is registered only when the low-battery guard is enabled, and
     temperature/voltage/current ticks that do not change percentage or charging state are
     dropped before posting to the engine thread. Charging-only rules rely on
     `ACTION_POWER_CONNECTED` / `ACTION_POWER_DISCONNECTED`.
   - `AodBrightnessController` and `DozeController` start their `HandlerThread` lazily and only
     register their `ContentObserver` / `AudioPlaybackCallback` when the feature is supported
     and enabled, so non-Samsung devices never spawn `OneHzAodBrightness` and disabled Sleep
     never wakes on audio events.
6. **Notification and diagnostics.**
   - The keep-alive service coalesces rate changes to one notification post per second, skips
     identical content and bypasses the window for state changes (pause, idle, AOD, profile).
     The pin/active check ignores posts from the last three seconds so our own update is never
     mistaken for a dismissal.
   - `Diagnostics.log` appends to an O(1) bounded `ArrayDeque` ring buffer and only allocates a
     snapshot list for `Diagnostics.entries` when an observer is actively collecting the flow
     (or when `syncEntries()` / `report()` is called).
   - `RateStats` and `AppUsage` use thread-safe `java.time` day-boundary caching and skip
     redundant span accounting when the active `(mode, hz, profileId)` or foreground package is
     unchanged.
   - App icons live in a 96-entry LRU; privileged reads for the System changes screen and the
     diagnostics actions run on `Dispatchers.IO`.

## Caches and invalidation

| Cache | Key | Invalidation |
|---|---|---|
| `ProfileStore` | stored JSON + panel rates | `save`, blob change, `invalidate()` |
| `ActivationRulesStore` | stored JSON | `set`, blob change |
| `DisplayProfileResolver` | process | configuration change, unsupported results are not cached |
| `DisplayRates` | profile | configuration change |
| `DirectSettingsClient` | `IContentProvider` handle | `DeadObjectException` / `destroy()` |
| video verdict | package + PiP + config | 800 ms |
| foreground package | time | 250 ms in the privileged service (fallback path) |
| icon bitmaps | package | LRU eviction (96 entries) |

The display caches are cleared from `OneHzApp.onConfigurationChanged`, which covers folding
and unfolding as well as a panel mode change. The profile cache is refreshed by `save`, so
editing a profile, importing a backup or restoring defaults is visible immediately.

## Lifecycle and safety

- `OneHzUserService` wraps `clientDeath` and `destroy()` cleanup in `try`/`finally` before
  `exitProcess(0)` and runs a one-shot 30 s startup watchdog so an instance that never receives
  `registerClient()` cannot remain alive as an orphaned background process.
- On screen-off or stop, each `evdev` monitor is woken immediately via an internal `Os.pipe()`
  descriptor in `Os.poll()` so `/dev/input/eventX` is closed without blocking.

## Measuring

Useful commands for live inspection and verification on Android 12+ devices:

```powershell
adb shell dumpsys meminfo io.github.nevesz.onehz
adb shell dumpsys meminfo io.github.nevesz.onehz:onehz_core
adb shell ps -A -o PID,UID,RSS,NAME | Select-String "onehz|getevent"
adb shell dumpsys notification --noredact | Select-String -Pattern "android\.text=String" | Select-Object -First 1
adb shell "content call --uri content://settings/system --method GET_system --arg peak_refresh_rate; content call --uri content://settings/secure --method GET_secure --arg miui_refresh_rate"
adb shell dumpsys batterystats --charged > bstats.txt
Select-String bstats.txt 'NotificationManagerService:post:io.github.nevesz'
```

The app itself never polls; a snapshot of CPU, memory and probes should be taken while
interacting with the device, not while it is idle.
