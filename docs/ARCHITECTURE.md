# Architecture

This document describes how OneHZ works internally. It is written for developers who
want to understand, audit, or modify the app.

## High-level diagram

```text
┌────────────────────────────── OneHZ app process ──────────────────────────────┐
│                                                                              │
│  MainActivity / Compose UI                                                   │
│        │                                                                     │
│        ├── PreferencesStore (DataStore + prefs)                              │
│        ├── ProfileStore (profiles, active profile, app assignments)          │
│        ├── Diagnostics (StateFlow, in-memory)                                │
│        └── OneHzEngine (HandlerThread "OneHzEngine")                         │
│                 │                                                            │
│                 ├── PolicyResolver (pure decision)                           │
│                 ├── SessionArbiter (settings dedupe/restore)                 │
│                 ├── AodBrightnessController (HandlerThread)                  │
│                 ├── DozeController (HandlerThread)                           │
│                 └── ShizukuGateway (binder, state, discovery)                │
│                          │                                                   │
│                          │ AIDL: IOneHzService                              │
│                          ▼                                                   │
│             Shizuku UserService process "onehz_core"                         │
│             (shell UID, or root if Shizuku runs as root)                     │
│                 │                                                            │
│                 ├── DirectSettingsClient (SettingsProvider Binder / cmd fb)  │
│                 ├── /dev/input/eventX via Os.poll (getevent -lt fallback)    │
│                 ├── ActivityTaskManager Binder (foreground + PiP / dumpsys)  │
│                 ├── dumpsys media_session / media.resource_manager / /proc   │
│                 └── cmd/dumpsys deviceidle (whitelist, force-idle, unforce)  │
└──────────────────────────────────────────────────────────────────────────────┘
```

## Processes and threads

- **App process:** UI, preferences, engine, AOD controller, diagnostics.
- **Update checker (`UpdateCenter`):** opt-in, runs on a background dispatcher only when
  the activity starts; no service, worker, or periodic task. It reads the public GitHub
  Releases API, respects the stored interval, caches the newest release in preferences,
  and exposes a `StateFlow` to Settings and Home.
- **`onehz_core` process:** Shizuku UserService. It exits when the app process dies
  through a binder death recipient (`try`/`finally` before `exitProcess(0)`), and runs a
  one-shot 30 s startup watchdog so an unregistered instance cannot remain orphaned.
- **`OneHzEngine` thread:** all engine state, timers, policy evaluation, and video
  probes. Touch callbacks are posted to this thread.
- **`OneHzAodBrightness` thread:** created lazily on Samsung devices only; content observer
  is registered only while AOD brightness is enabled.
- **`OneHzDoze` thread:** created lazily when Sleep is enabled (or has persisted state to
  clean up); audio callback is registered only while Sleep is active.
- **Shizuku executor:** a single-thread executor in `ShizukuGateway` serializes binder
  setup, discovery, and monitor start/stop.
- **OneHz watchdog:** one daemon scheduler in the privileged service owns command deadlines,
  startup orphan guard and input-monitor restart delays, instead of one transient thread per
  command.
- **Per-device `evdev` threads:** one monitor thread per accepted touchscreen inside the
  UserService, blocking in kernel `Os.poll()` on `/dev/input/eventX` plus a wakeup `Os.pipe()`
  (falling back to direct `getevent -lt` only if direct open is denied).
- **`OneHzForeground` thread:** task-stack foreground queries in the UserService, debounced
  at 80 ms and served through `TaskManagerForegroundResolver` (Binder). An AppOps foreground
  watcher (`android:get_usage_stats`, `WATCH_FOREGROUND_CHANGES`) reuses the same debounced
  query as a best-effort supplement when the platform allows it.
- **`OneHzPlayback` thread:** privileged media playback signals in the UserService, emitted
  from `IAudioService` callbacks (client UID, usage, content type and active state) and
  coalesced by `PlaybackSignals.diff` before forwarding to the engine.

## UI state and preferences
- **Preferences:** `OneHzPreferences` and `SleepPreferences` keep their synchronous
  `SharedPreferences`-style API, backed by `PreferencesStore`. DataStore is the source of
  truth; an in-memory snapshot serves the engine and the UI. On first start the old
  `onehz_prefs.xml` is migrated once and the XML is cleared.
- **UI state:** screens collect the `StateFlow`s owned by `Diagnostics`,
  `ShizukuGateway`, and `UpdateCenter` through small ViewModels
  (`HomeViewModel`, `DiagnosticsViewModel`, ...) and
  `collectAsStateWithLifecycle`, so collection stops when the screen is not visible.
- **Icons:** Material Symbols Outlined are bundled as vector drawables and exposed by
  `AppIcons` (`scripts/generate-material-symbols.py`), so the app no longer depends on
  `compose-material-icons-extended`. Loaded app icons are kept in a 96-entry LRU.

## Caches and hot paths

The policy path is called on every touch edge, tier change and app switch, so the static
inputs are cached:

- `ProfileStore` keeps the decoded and normalized state keyed by the stored JSON blob and
  the panel rates. Every `save` refreshes it, so edits, imports and resets are immediate.
- `ActivationRulesStore` caches its small JSON the same way.
- `DisplayProfileResolver` caches the vendor route and `DisplayRates` caches the rate list.
  Both are invalidated from `OneHzApp.onConfigurationChanged` (folding/unfolding or a panel
  mode change). An unsupported detection is not cached so a transient boot read can recover.
- `SessionArbiter.audit` runs at most once every 15 seconds; the engine reconciles the
  activity resume (state + foreground/video) at most once every 5 seconds. Screen-on keeps
  the immediate path.
- Video verdicts are cached in the privileged service for 800 ms keyed by foreground package,
  PiP package and config, checked before any dump runs. There is no periodic video recheck
  timer; the engine reacts to touch-up, entering the resting step, foreground changes and both
  `audio-start` and `audio-stop` events from `AudioPlaybackCallback`.

See `docs/PERFORMANCE.md` for the baseline, the remaining work and the measurement protocol.

## AIDL boundary

`IOneHzService` is deliberately narrow and validated on the privileged side:

- device listing and touch monitoring;
- foreground package and task-stack foreground changes;
- Doze exception list and device-idle commands (force, unforce, state);
- refresh-rate settings (allowlisted keys);
- display mode;
- global settings (allowlisted Samsung and HyperOS keys, read/write);
- video detection;
- privileged playback monitoring (`IPlaybackCallback`) for the video path;
- AOD brightness key;
- client registration and destroy.

Every string/int is validated against a regex or a fixed allowlist before a command is
built. There is no shell interpolation of user input.

`IOneHzService` API changes must increment `API_REVISION` in `ShizukuGateway`. The
UserService version is `VERSION_CODE * 100 + API_REVISION`, which makes Shizuku restart
an outdated service after an app update.

## Profiles and app assignments

`ProfileStore` owns a versioned JSON blob in the preferences store (DataStore):

- three built-in profiles (`economy`, `balanced`, `performance`);
- custom profiles;
- the active profile id;
- per-app assignments that reference a profile by id;
- the automatic-Economy flag.

Built-in profiles that were never customized are regenerated from the current panel.
Customized built-ins and custom profiles are kept. Deleting a custom profile reassigns its
apps to Balanced. App assignments never copy a staircase, so editing a shared profile
updates every app that references it.

`ProfileCodec` serializes the same model for the preferences store and for the backup file.
`ProfileDefaults` is pure and generates the three profiles from a rate list; it is covered
by unit tests for two-rate and multi-rate panels.

## Policy precedence

`PolicyResolver.decide()` is pure and unit tested:

1. **Screen off** → AOD at the panel minimum if enabled; otherwise idle.
2. **Activation guards and rules** (`ActivationRulesLogic.evaluate()`): low-battery guard,
   thermal guard (`guard:thermal`), time window and charging, in that order. A rule points
   at a saved profile, so the same precedence applies before battery saver, app assignments
   and the selected profile.
3. **Battery saver active and automatic Economy enabled**:
   - app assignment with `ignoreEco` → the assigned profile;
   - otherwise → Economy.
4. **Foreground app with an assignment** → the assigned profile.
5. **Selected profile**.
6. Missing/empty profile → idle.

“Idle” means OneHZ releases the session and returns the display to the system adaptive
range.

### Thermal guard

`ThermalGuard` is pure and event-driven. It uses `PowerManager.OnThermalStatusChangedListener`
registered only while the thermal rule is enabled (no polling, no wake lock). The Android
thermal API reports throttling levels (`NONE`..`SHUTDOWN`), not degrees Celsius. Entry is at
the configured level (Moderate or Severe by default in the UI); release requires dropping
one level below the threshold (LIGHT has no extra hold level), and invalid readings keep the
previous state. If the device never reports a level above `NONE`, the rule does nothing.

## Display control

`SessionArbiter` writes:

```text
settings put secure refresh_rate_mode 2
settings put system peak_refresh_rate <hz>
settings put system min_refresh_rate <hz>
```

The logical mode `2` is Samsung's adaptive mode. Writes are deduplicated per epoch:
reapplying the same value performs zero binder calls. `bumpEpoch()` invalidates the
cache after a real state change.

On release:

```text
settings put secure refresh_rate_mode 2
settings delete system peak_refresh_rate
settings delete system min_refresh_rate
```

Deleting peak/min lets the system use its stock adaptive range instead of replaying
captured values (which could be our own AOD state).

### Xiaomi/HyperOS route

HyperOS does not use Samsung's peak/min pair. OneHZ writes a single secure setting:

```text
settings put secure miui_refresh_rate <hz>
```

On HyperOS 1 the key may be `user_refresh_rate`; the resolver picks whichever exists.
Before the first write, the original value (or its absence) is snapshotted, and release
replays that snapshot exactly, deleting the key when it did not exist.

### Samsung battery-saver keys

While battery saver is active, Samsung may apply its own refresh-rate cap. OneHZ reads
the current values of these firmware keys, writes `0` only where needed, and stores the
original values in preferences:

```text
pms_settings_refresh_rate_enabled
pms_settings_refresh_rate_cover_enabled
psm_refresh_rate_tag
psm_refresh_rate_cover_tag
```

These are literal Samsung firmware names, not OneHZ's profile names. The backup survives
process death and is restored on release/reconnect. If a restore write fails, the backup
is kept for the next connection.

## Touch pipeline

- `getevent -lp` lists input devices.
- `TouchDeviceSelector` accepts only devices with `BTN_TOUCH`,
  `ABS_MT_POSITION_X/Y`, and `INPUT_PROP_DIRECT`, rejecting pointers, touchpads,
  proximity nodes, and known non-touch names.
- `/dev/input/eventX` is opened directly per accepted touchscreen with `Os.poll()` + `Os.read()`
  into a fixed reusable buffer (`BinaryEvdevParser`) and a wakeup pipe (`Os.pipe()`) for
  instant teardown on screen-off. Direct `getevent -lt <path>` + `MtTouchParser` remains an
  automatic fallback if direct open is denied.
- Both parsers track MT-B slots and `ABS_MT_TRACKING_ID`; `BTN_TOUCH` is a fallback
  for drivers without tracking ids.
- The UserService emits only DOWN/UP edges; MOVE events are not forwarded.
- `ShizukuGateway` aggregates all devices and calls the engine only when the whole set
  transitions between “no finger” and “touching”.

Monitoring starts only when the active profile has more than one tier, video mode is
enabled, or at least one app assignment exists. It stops on screen-off, idle, and service
loss.

Per-app assignments also need foreground updates while the screen is on. The UserService
registers a task-stack listener and reports the top package when it changes; the engine
re-evaluates the policy and re-anchors the staircase. The package is read through the
privileged ActivityTaskManager binder, with `dumpsys activity activities` as fallback. When the
platform rejects the hidden listener, the engine falls back to one uncached foreground read
after touch-up. There is no periodic foreground polling.

## Video detection

The UserService resolves both the foreground package and any pinned/PiP task in a single
`ActivityTaskManager` Binder call (`TaskManagerForegroundResolver.snapshot()`), keeping
`dumpsys activity activities` (capped at 1 MB for large One UI dumps) as fallback. Candidate
codec or audio PIDs are matched by reading `/proc/<pid>/cmdline` in-process instead of spawning
`ps -A` (kept as fallback). Failed dumps return `UNKNOWN` instead of a false negative, and the
engine retries a bounded number of times while playback audio is active.

1. `dumpsys media_session` — the app's session state (when MediaSession is enabled);
2. `dumpsys media.resource_manager` — processes holding a video codec (when the codec
   rule is enabled);
3. `dumpsys audio` — started `USAGE_MEDIA` players (only when no playing session already
   confirmed playback).

Default rules, stored per profile and editable in the profile editor:

- a session that exists but is paused is authoritative → not playing;
- the foreground app must hold a video decoder;
- with a playing session, the codec is enough;
- without a session, a started media player confirms playback (off by default);
- audio-only apps, camera, and games do not hold video decoders.

The forced-app list is global. The engine combines the active profile's rules with that
list into `VideoConfig`, which is sent to the privileged service over the binder. Package
names are validated and the list is capped at 64 entries. The activity dump also reports
the pinned task; `PipSignals` extracts its package and the engine keeps the video floor
while that picture-in-picture window is visible. With no positive signal enabled, video is
not detected except for forced apps.

The local `AudioManager.AudioPlaybackCallback` filters active players by media usage
(`USAGE_MEDIA`, `USAGE_GAME`, `USAGE_UNKNOWN`) before considering playback active, keeping
`isMusicActive` as fallback. While video mode is enabled and the screen is on, the
UserService also registers a privileged `IAudioService` playback callback and reports only
changes in `(uid, usage, contentType, active)`; the engine matches the UID against the
foreground package and reuses the same probe path. This is additive: a rejected listener
leaves the local callback in place. `DozeController` keeps its own global `isMusicActive`
guard and is not affected by the foreground-scoped signal.

The result is cached for 800 ms in the UserService, keyed by package, PiP package and config.
When the configuration changes the engine re-probes immediately instead of waiting for
a touch; otherwise it probes on touch-up, entering the resting step, foreground changes,
`audio-start` / `audio-stop` transitions and bounded retries while media audio is active, with
no periodic polling timer. With **Try to match video rate**, the configured minimum becomes
the fallback and Android may select a compatible rate reported by the app; the engine does not
read `MediaCodec` or poll SurfaceFlinger.

## Backup

`BackupManager` writes a versioned JSON file through the Storage Access Framework. The
file contains profiles, app assignments and their targets, activation rules, Sleep
settings, the master switch, AOD settings and the forced video list. App targets use
profile schema 2, which still reads schema 1 files. The notification pin is deliberately
excluded, along with internal system-restore snapshots, update caches, logs and
diagnostics. On import, unsupported rates are adapted to the current panel and missing
profile references fall back to Balanced.

## AOD rate

The AOD is a fixed-rate layer applied while the screen is off. Its rate is always the
lowest rate exposed by the panel; there is no user-selected AOD frequency. If a very low
rate is rejected by the panel, the diagnostic log records the failure and the engine can
fall back to 30 Hz.

## AOD brightness

Samsung's AOD service reads `debug_aod_brightness` (Settings.System, 0–255) when the AOD
starts. OneHZ:

1. observes interactive screen brightness changes (debounced 600 ms);
2. computes the target from a percentage with a safety band;
3. pre-writes the key while the screen is on;
4. rechecks once on `SCREEN_OFF`;
5. removes the key when the feature/master is disabled or the user restores it.

The write is deduplicated by target and a “written” preference allows cleanup after a
crash.

## Sleep (forced Doze)

`DozeController` runs on its own handler thread. `SCREEN_OFF` anchors the session after
the AOD brightness key and the AOD rate have been applied; charging, audio, pause and
preference events then re-evaluate the same decision while the screen stays off.

```text
cmd deviceidle force-idle [light]         # deep when no argument is given
cmd deviceidle unforce
cmd deviceidle motion                     # returns to INACTIVE off-screen
dumpsys deviceidle force-idle [light]     # fallback for builds without cmd
dumpsys deviceidle                        # reads mState= and mLightState=
```

The decision is pure (`DozeDecisionResolver`): master switch, feature switch, pause, time
window, charging, Doze with music, and service availability. When the service is not
available, the controller waits and retries once the binder reconnects while the screen is
still off.

An `AudioManager.AudioPlaybackCallback` is registered on the controller thread and
debounced for 200 ms. The plug state and audio state are cached from their events so a
re-evaluation does not repeat binder or sticky-broadcast reads. A guard that starts
blocking runs `unforce` followed by `motion`, because `unforce` alone can leave the state
at IDLE while the screen is off. A guard that stops blocking forces idle without the
screen-off settling delay.

`cmd`/`dumpsys` exit with 0 even for an unknown subcommand, so success is confirmed through
the printed `mState` and `mLightState` values (with `PowerManager.isDeviceIdleMode()` as a
quick deep check). Verification runs at 0/400/1200 ms and stops at the first confirmation.
A failed confirmation shows “The phone did not enter Doze” and is written to diagnostics.

Whitelist changes use `cmd deviceidle whitelist` and are confirmed by reading the list
back; `dumpsys deviceidle sys-whitelist` exits without changing anything on some builds.

The screen-off read uses the sticky battery broadcast
(`EXTRA_PLUGGED`/`EXTRA_STATUS`), because `BatteryManager.isCharging()` is not updated on
some vendor builds; while the screen is off, the plug state comes from the power
connect/disconnect broadcasts and is cached.

Screen-on dispatches `unforce` on the controller thread, so the wake pulse and the
refresh-rate write are not delayed by the shell call. The forced flag is persisted:
`onDestroy`, disabling the feature, a service restart, and a reboot all clear it, so a
crash cannot leave the device forced.

`SleepLedger` stores screen-off and idle spans, capped and encoded in preferences. “Last
24 hours” clips every span to the rolling window; rest periods merge screen-on gaps
shorter than two minutes before applying the 30-minute minimum. The battery rate is the
session delta per hour and is omitted when the session is shorter than 15 minutes or the
level increased.

## Fail-closed behavior

- No vendor/display eligibility → no control.
- Shizuku missing/dead → stop control, release settings, show a warning.
- Touch discovery failure → retry with backoff while monitoring is still wanted.
- Task-stack listener unavailable → fall back to the touch-up foreground probe; the AppOps
  foreground watcher, when accepted, is an additive best-effort signal.
- Privileged playback listener unavailable → the local `AudioPlaybackCallback` remains the
  video trigger.
- Thermal listener unavailable or rule disabled → thermal rule stays inactive; the profile
  is unchanged.
- Privileged video dumps fail → report `UNKNOWN`; clear the floor only after repeated failure.
- No positive video signal enabled → no video, except for packages in the forced list.
- Settings write failures → keep the pending restore marker.
- Sleep disabled, engine stopped, or service destroyed → send `unforce`.
- Forced idle not confirmed by the device-idle state → report failure instead of success.

## 1.3.0 components

- `core/RateStats` accumulates applied-rate time from engine transitions in daily buckets
  and persists a small JSON blob on a debounced schedule.
- `SleepLedger` is the single source for screen-off and Doze spans. Usage and the Sleep
  detail read the same records, so the 24-hour rows, the session history and the compact
  summary share one computation.
- `core/ActivationRules` keeps the battery, charging and time-window rules, the hysteresis
  and the pure precedence evaluator used by `PolicyResolver`.
- `core/AppTarget` is a sealed target on every app assignment: saved profile, fixed rate or
  system default. `ProfileCodec` schema 2 reads schema 1.
- `core/PipSignals` parses the pinned task from the activity dump; the engine keeps the
  video floor while that picture-in-picture window is visible.
- `core/SystemChanges` reads the keys OneHZ may write, restores them and builds the panel
  report; `SessionArbiter.audit` marks external changes.
- `ui/tile/OneHzTileService` and `engine/OneHzActionReceiver` reuse the same preference and
  engine actions as the app.
- `OneHzKeepAliveService` builds the notification from `engine/NotificationContent`, which
  maps the diagnostics state to paused, inactive, AOD or active and resolves the profile
  name only when it changes. Rate changes are coalesced to one post per second; state
  transitions are immediate and identical content is not posted again. The service removes
  the notification when it stops. `ui/components/NotificationAccess` is the single check for
  the app notification state (app level plus the OneHZ channel) and is shared with the setup.
- `engine/NotificationPinPolicy` decides whether a dismissed foreground notification may be
  posted again. When pinned, the service restores it; otherwise the dismissal is respected
  until the app is opened again. Both the pin and the optional rate are inactive while the
  system blocks OneHZ notifications, and the stored pin is cleared in that case.

## 1.3.5 components

- `core/ReleaseNotes` maps a language tag to the generated asset tag and decides whether the
  first open of a version shows the notes, records the version silently, or does nothing.
  The build's `generateReleaseNotes` task copies the Fastlane changelogs of the current
  `versionCode` into `assets/release-notes/<tag>.txt` per release variant, with English as the
  fallback; if English is missing, the dialog stays hidden. `MainActivity`/`OneHzShell` show
  the dialog once in the main shell; `AboutScreen` reopens it.
- Static launcher shortcuts target `ShortcutTrampolineActivity` (empty `taskAffinity`), which
  forwards the allowed action to `MainActivity` with `NEW_TASK | SINGLE_TOP | CLEAR_TOP`.
  `MainActivity` is `singleTop`, the persistent notification uses `SINGLE_TOP | CLEAR_TOP`,
  and shortcut actions are consumed after handling; the Diagnostics shortcut drives the
  shell's diagnostics overlay instead of recreating the activity. The Sleep → Usage link
  clears the settings overlay before selecting the Usage tab.

## 1.3.6 components

- `ShizukuGateway.displayRouteVersion` is incremented after each privileged display-route
  probe or reset, once the vendor and rate caches have been invalidated. The UI helpers in
  `ui/components/DisplayGateState` recompute `DisplayGate`, `DisplayProfileResolver` and
  `DisplayRates` when that version or the lifecycle resume changes, so setup and home screens
  do not keep the pre-Shizuku result.
- `SetupScreen` always shows the Shizuku connection step; Finish remains gated on both
  `gate.eligible` and `ShizukuState.READY`, preserving fail-closed behavior.
- `AospRoute` accepts either the Android 16+ `mSupportedRefreshRates` marker or the
  `mSupportedModesByDisplay`/`mDefaultModeByDisplay` fields printed by the Android 12–15
  `DisplayModeDirector`, together with the `SettingsObserver` refresh-rate policy fields.
  `OneHzUserService.displayCapabilities()` filters the dump in the shell so the probe is not
  affected by the size of the full `dumpsys display` output.

## Security notes

- `INTERNET` is declared only in the `github` flavor for the opt-in update checker
  (removed at compile time in `fdroid`); there is no background network use.
- No AccessibilityService.
- Command allowlists for secure/global/system keys.
- Device paths must match `/dev/input/event[0-9]+`.
- Package names must match a package-name regex.
- `exec` has a deadline, a bounded read, and kills the child on timeout.
- The UserService exits with the app.
