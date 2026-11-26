# Performance and resource use

OneHZ is event-driven: no polling loop, no wake lock, no periodic alarm and no background
network. This document records the hot paths, the caches that keep them cheap and how to
measure them.

## Hot paths

1. **Touch → policy → settings write.** A touch edge posts to the `OneHzEngine` thread, which
   resolves the policy and asks `SessionArbiter` to write the rate. The profile state and the
   panel capabilities are cached (see below), so this path no longer decodes JSON or queries
   the vendor on every touch.
2. **OneHZ app resume.** Reopening the app reconciles the system state and refreshes the
   foreground/video at most once every five seconds. Screen-on keeps the immediate path.
3. **Foreground changes.** The task-stack listener triggers a structured read through the
   privileged ActivityTaskManager binder. No shell dump is spawned while that route works;
   `dumpsys activity activities` remains the fallback for builds where the hidden API fails.
4. **Video detection.** A privileged probe runs on touch-up (1.8 s later), when the staircase
   reaches its resting step, on playback-audio transitions and on a bounded retry while audio
   is active. `media_session`, `ps`, the codec list and audio are read directly and parsed
   in-process. Failed dumps return `UNKNOWN` instead of a false negative. The privileged
   service caches a positive verdict for 10 s and a negative one for 800 ms.
   **Try to match the video** keeps the configured minimum as fallback and lets Android choose
   a compatible rate from the reported video rate; it does not add polling or MediaCodec probes.
5. **Notification.** The service coalesces rate changes to one post per second, skips
   identical content and bypasses the window for state changes (pause, idle, AOD, profile).
   The pin/active check ignores posts from the last three seconds so our own update is never
   mistaken for a dismissal.
6. **UI lists.** App icons live in a 96-entry LRU; the diagnostics log reuses one formatter
   per thread, copies the list once and remembers the filtered result. Privileged reads for
   the System changes screen and the diagnostics actions run on `Dispatchers.IO`, with a
   loading state instead of a frozen frame.

## Caches and invalidation

| Cache | Key | Invalidation |
|---|---|---|
| `ProfileStore` | stored JSON + panel rates | `save`, blob change, `invalidate()` |
| `ActivationRulesStore` | stored JSON | `set`, blob change |
| `DisplayProfileResolver` | process | configuration change, unsupported results are not cached |
| `DisplayRates` | profile | configuration change |
| video verdict | package + config | 10 s positive / 800 ms negative |
| foreground package | time | 250 ms in the privileged service |
| icon bitmaps | package | LRU eviction (96 entries) |

The display caches are cleared from `OneHzApp.onConfigurationChanged`, which covers folding
and unfolding as well as a panel mode change. The profile cache is refreshed by `save`, so
editing a profile, importing a backup or restoring defaults is visible immediately.

## Remaining work (tracked in the 1.3.1 plan)

- **P-09**: the Samsung peak/min pair is written with two `settings` processes; wrapping both
  in a shell would add a third process, so the pair is left as is. The arbiter lock is kept
  because `release`/`restorePending` can run from another thread while an apply is in flight.

Reviewed and intentionally left as is:

- **P-12/P-29**: Usage and Home summaries operate on at most 20 sleep records and a few rate
  buckets; the 30 s refresh is a UX requirement. The per-row profile lookup is O(1) since
  the profile cache.
- **P-14**: the one-time DataStore read is part of the 216 ms cold start; moving it would add
  a loading gate to every synchronous preference read.
- **P-15**: the profile and display caches make the first decode on a screen the only one.
- **P-17/P-21/P-27/P-30**: binder reads at screen transitions, the touch parser (already
  edge-only), DataStore writes at human rates and the remaining correctness nits have no
  measurable impact this release.
- **P-23**: grouping the engine flows is a UI refactor with no measurable cost in the current
  screens.
- **P-26**: no native or Java leak was found; the two-process footprint is the Shizuku
  design plus Compose.

## Measuring

Use the protocol in the 1.3.1 plan (`onehz-1.3.1-performance-plan.md`): five runs per
scenario, median, both test devices. Useful commands:

```powershell
adb shell dumpsys meminfo io.github.nevesz.onehz
adb shell dumpsys notification --noredact | grep -m1 'android.text=String'
adb shell "settings get system peak_refresh_rate; settings get secure miui_refresh_rate"
adb shell dumpsys batterystats --charged > bstats.txt
Select-String bstats.txt 'NotificationManagerService:post:io.github.nevesz'
```

The app itself never polls; a snapshot of CPU, memory and probes should be taken while
interacting with the device, not while it is idle.
