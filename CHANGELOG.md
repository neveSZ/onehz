# Changelog

All notable changes to OneHZ are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project adheres to
[Semantic Versioning](https://semver.org/).

## [1.3.7] - 2026-12-31

### Added

- **Heating rule:** choose a saved profile for when the system reports thermal throttling
  (Moderate or Severe). It is event-driven, uses Android's thermal level rather than degrees
  Celsius, releases with hysteresis, and does nothing if the device never reports a level
  above 0.
- **More responsive video and per-app detection:** media playback is filtered by usage,
  privileged playback signals identify the foreground app's player, and an AppOps foreground
  watcher supplements the task-stack listener when the platform allows it.

### Changed

- F-Droid badge replaces the Obtainium badge in the READMEs; store descriptions and short
  summaries were refreshed in all seven languages.
- Video detection documentation now reflects the event-driven probes (no periodic 12 s
  recheck).
- **Video floor on apps with unpublished MediaSession state:** a `NONE(0)` or `STOPPED(1)`
  state no longer counts as paused, so apps such as YouTube Shorts keep the video minimum
  while a decoder and audio are active.

## [1.3.6] - 2026-12-27

### Fixed

- **AOSP/LineageOS setup now works from the start:** the Shizuku connection step is shown
  before the device check, so you can grant access from OneHZ instead of enabling it by hand
  in the Shizuku app. The compatibility result updates automatically as soon as Shizuku
  connects, without rotating the screen or restarting the app.
- **Android 12–15 AOSP devices are now recognized:** setup detects the AOSP display route on
  those versions as well as on Android 16.

## [1.3.5] - 2026-12-20

### Added

- **Indonesian UI and store listing:** Indonesian (`id`) translations for the app, status
  manifest, and Fastlane listing, with localized store screenshots.
- **In-app release notes after an update:** the first open after a version change shows the
  same short notes as the store listing once, in the app language. A fresh install skips the
  dialog because setup is the onboarding, and the notes remain available in Settings → About
  → What's new in this version. The notes come from the Fastlane changelogs packaged at build
  time, with English as the fallback.

### Fixed

- **Back no longer walks through stale pages or stacked copies:** `MainActivity` is now
  `singleTop`, and the notification and shortcut intents reuse the existing instance. Tapping
  the notification no longer stacks copies with their own saved pages, shortcut actions are
  consumed after handling so theme or language recreations do not replay them, and the Sleep
  link to Usage lands on Usage instead of a stale Diagnostics overlay.
- **Static launcher shortcuts preserve the current page:** static shortcut intents are always
  launched with `NEW_TASK | CLEAR_TASK`, which destroyed the app task before the action ran.
  Pause, Economy and Diagnostics now pass through an invisible trampoline activity with an
  empty task affinity that forwards the action to the existing `MainActivity`, keeping the
  page open with a single instance.

## [1.3.4] - 2026-12-10

Patch release fixing silent refresh-rate write failures, the permanent Sleep
"Partial data" badge, and charging-session labeling in Usage.

### Fixed

- **Refresh-rate settings writes no longer fail when a key is absent:** the privileged
  service crashed with a `NullPointerException` while remembering the original value of a
  missing setting (`ConcurrentHashMap` rejects null values), so refresh-rate writes — and
  their restores — failed silently until the keys happened to exist again. Absent settings
  are now remembered as an empty sentinel and deleted again on restore
  (`RememberedSetting`, `OneHzUserService`), and privileged write failures are logged by
  `ShizukuGateway` instead of being swallowed.
- **Sleep "Partial data" badge now clears after 24h of coverage:** the badge was derived
  from the oldest *retained* record, but the ledger keeps only the last 20 sessions, so it
  never cleared for anyone with frequent screen-off events. The ledger now persists its
  start epoch (`SleepPreferences.recordsEpochAt`) and `SleepLedger.usage` compares the
  window against it.
- **Charging sessions are labeled in Usage:** sleep records now store whether the device
  was charging (`SleepRecord.charging`, backward-compatible encoding). The Usage card and
  the session details show a charging note instead of silently omitting consumption,
  which cannot be measured while energy is flowing in.

## [1.3.3] - 2026-12-06

Patch release preparing OneHZ for official F-Droid distribution with a dedicated offline
flavor and Reproducible Build support.

### Added

- Dedicated `distribution` product flavors (`github` default and `fdroid`) sharing the same
  application ID (`io.github.nevesz.onehz`).
- `fdroid` flavor ships a no-op `UpdateCenter`, omits `UpdateChecker` (`api.github.com`) from
  the compiled bytecode, hides the **Updates** section in Settings and the GitHub Releases link
  in About, and removes `android.permission.INTERNET` from the merged manifest (100% offline
  APK with zero Anti-Features).
- `docs/FDROID.md` documenting the flavor split, Reproducible Builds and the `fdroiddata`
  submission recipe.

### Changed

- Disabled `vcsInfo` in release builds alongside `dependenciesInfo` for Reproducible Builds.
- CI now builds, tests and lints both `github` and `fdroid` flavors and asserts via `aapt2`
  that the `fdroid` APK does not declare `android.permission.INTERNET`.
- Release workflow publishes both `OneHZ-<version>.apk` (`github` flavor) and
  `OneHZ-<version>-fdroid.apk` (`fdroid` flavor, signed with the same release key for F-Droid
  Reproducible Builds).
- Refreshed Fastlane and README screenshots (`1170×2340`) across all six locales (`en-US`,
  `pt-BR`, `es-ES`, `de-DE`, `ru-RU` and `zh-CN`), replacing the temporary English fallbacks.

## [1.3.2] - 2026-12-05

Stable release combining all features and fixes prepared in `1.3.2-beta.1` with a major
event-driven performance and latency overhaul across the privileged Shizuku service and the
engine.

### Performance

- **Direct Binder settings (`DirectSettingsClient`):** the privileged Shizuku service now reads,
  writes and deletes refresh-rate settings directly through Android's `SettingsProvider`
  (`IContentProvider.call`) over Binder instead of forking `/system/bin/settings` (`sh` + `cmd`)
  on every touch, keeping `/system/bin/cmd settings` as an automatic fallback. Hot-path HyperOS
  writes (`writeSecureSetting`) no longer perform a synchronous read-back on every touch.
- **Direct binary `evdev` touch reader (`BinaryEvdevParser`):** touchscreen events are read
  directly from `/dev/input/eventX` via `Os.poll` + `Os.read` into a reused fixed buffer with an
  `Os.pipe()` wake-up descriptor for instant shutdown on screen-off, eliminating the child
  `getevent` process and per-line String/Regex allocations during scrolling. Direct
  `getevent -lt` (without `sh -c`) remains an automatic fallback.
- **Structured Binder foreground and PiP snapshot:** fixed `TaskManagerForegroundResolver`
  calling `ActivityTaskManager.getService() as? IBinder` (which previously always failed and
  fell back to `dumpsys activity activities`), and extended it to resolve both the focused app
  and any pinned (PiP) task in a single Binder call. Foreground debounce lowered from 250 ms to
  80 ms; the 1 MB `activityDump` cap is preserved on the fallback path.
- **Zero-timer event-driven video detection:** removed the periodic 12 s `videoRecheck` loop.
  `AudioPlaybackCallback` now reacts to `audio-stop` (350 ms debounce) in addition to
  `audio-start`, touch-up and foreground transitions. The privileged video probe checks its
  short TTL cache (800 ms) before running any dump and resolves candidate codec/audio PIDs via
  `/proc/<pid>/cmdline` instead of spawning `ps -A` (kept as fallback).
- **Filtered battery observer & lean hot path:** `ACTION_BATTERY_CHANGED` is registered only
  when the low-battery guard is enabled and drops temperature/voltage/current ticks that do not
  change percentage or charging state; charging-only rules use `ACTION_POWER_CONNECTED` /
  `ACTION_POWER_DISCONNECTED`. Hot-path `applyCurrent()` reuses cached power-save, battery,
  time-window and observed-rate state instead of running per-touch Binder IPCs or `Calendar`
  allocations.
- **Lazy threads, ring-buffer diagnostics and thread-safe stats:** `AodBrightnessController`
  and `DozeController` start their `HandlerThread` lazily and only register their
  `ContentObserver` / `AudioPlaybackCallback` when supported and enabled. `Diagnostics.log` uses
  an O(1) `ArrayDeque` ring buffer and emits list snapshots only when observed. `RateStats` and
  `AppUsage` use thread-safe `java.time` day caching and skip redundant accounting when the
  current sample or foreground app has not changed.

### Fixed

- Guarded `OneHzUserService` `clientDeath` and `destroy()` cleanup in `try`/`finally` before
  `exitProcess(0)` and added a 30 s startup registration watchdog so stale `onehz_core`
  instances cannot remain orphaned in the background.
- Prevented battery ticks or video verdicts from re-triggering rest-step video checks when
  already idle.

### Included from `1.3.2-beta.1`

- **Try to match video rate** per profile, per-app Usage attribution without Usage Access,
  separate requested/applied/observed rates via `DisplayManager.DisplayListener`, durable
  restore read-back, complete backup including Samsung AOD night schedule, capability-gated
  AOSP/LineageOS route (untested on physical hardware), and German (`de`), Russian (`ru`) and
  Simplified Chinese (`zh-CN`) UI translations alongside copy refinements across all locales.

## [1.3.2-beta.1] - 2026-12-05

### Added

- Profile video settings now offer **Try to match video rate**. When enabled, the configured
  minimum becomes the fallback and Android may choose a compatible rate reported by the app.
- A capability-based AOSP/LineageOS refresh-rate route using `Settings.System` peak/min keys.
  It is gated by a privileged capability check and is **not validated on a physical
  AOSP/LineageOS device in this beta**.
- A dedicated foreground resolver through ActivityTaskManager, with the activity dump kept as
  fallback, plus foreground source in diagnostics.
- Per-app time attribution from foreground transitions already delivered to the engine, without
  Usage Access or polling.
- German (`de`), Russian (`ru`), and Simplified Chinese (`zh-CN`) UI translations
  (AI-generated, not yet reviewed by native speakers).

### Changed

- Requested, applied and observed refresh rates are reported separately in diagnostics.
- Settings restoration is confirmed by read-back before pending markers are cleared.
- Physical display mode changes are observed through `DisplayManager.DisplayListener`, without
  `dumpsys` polling.
- Deep and light Doze requests are verified against their own idle state; Sleep pause expires
  through one scheduled callback.
- Battery, charger and time-window rules are re-evaluated from events without polling.
- The Samsung AOD night schedule is included in versioned backups, and imports roll back on
  failure.
- The UserService restores settings it captured before the first privileged write when its
  client dies.

### Fixed

- Video probing retries briefly when a new active media player starts, instead of relying on a
  global `isMusicActive` transition that could never occur.
- Large privileged dumps on One UI are no longer treated as truncation/failure.
- The video floor survives playback starting without a touch and stable positive verdicts are
  reasserted.
- Foreground attribution is seeded when the engine starts with the screen already on.
- UI copy and state display fixes: Doze exception status in System changes, video summary when
  Video mode is off, pluralization of active video rules, friendly app labels in Usage, and
  copy/translation consistency across locales.

## [1.3.1] - 2026-11-24

### Added

- Settings → Quick controls → **Notifications** enables or reviews the app notification
  access without going back to the setup.
- **Show refresh rate** in the notification: on shows the profile and the applied rate, off
  keeps only the profile. Rate updates are coalesced to one per second; state changes are
  immediate.
- **Battery optimization warning**: while notifications are on and OneHZ is still optimized,
  Settings → Quick controls shows a warning and **Allow** opens the system exemption dialog.
  The first visit also asks once; **Not now** keeps only the warning. The warning disappears
  when the app is exempt. On HyperOS, also set **No restrictions** and **Autostart**.

### Changed

- Pin notification and the refresh-rate option are only available while OneHZ notifications
  are enabled; turning notifications off clears the stored pin.
- Usage lists the refresh rates from the lowest to the highest instead of by time used, so
  the order no longer changes between visits.

### Fixed

- The bottom-bar labels stay on one line at a 200% font scale instead of wrapping the
  Settings label into two lines.
- The notification shows **AOD** while the screen is off instead of "Inactive".
- A notification hidden because OneHZ notifications were disabled is no longer mistaken for
  a dismissed one, so enabling access again restores it.
- Video mode now follows the foreground app even without per-app assignments, so leaving a
  video app for an audio app without touching the screen releases the video floor.
- Pausing a video releases the floor on builds whose media-session dump lists the sessions
  stack without the summary header (seen on Android 16 / HyperOS 3); a paused player no
  longer counts as video until playback resumes.
- A paused picture-in-picture window releases the video floor; only a window that is playing
  keeps it.

### Performance

- The profile JSON, activation rules and the vendor/rate detection are cached and only
  rebuilt when their source changes. The caches are cleared on a configuration change.
- Reopening the app reconciles the system state and refreshes the foreground/video at most
  once every five seconds; the session audit runs at most every fifteen seconds.
- Video: the touch-down probe was removed, a positive verdict is reused for ten seconds and
  a negative one for 800 ms. One activity dump now serves the foreground and the PiP task,
  and the remaining dumps are parsed in-process, so a probe costs about five processes
  instead of eleven.
- AOD brightness ignores targets within two raw units of the applied one, uses a 600 ms
  debounce and no longer reads the key back after writing it.
- The notification coalesces rate changes to one post per second, skips identical content
  and ignores the dismissal fallback for three seconds after its own post.
- The privileged service no longer compiles regexes per call or per `ps` line and uses the
  monotonic clock for its TTLs.
- App icons use a 96-entry LRU; the diagnostics log reuses one time formatter per thread and
  remembers its filter.
- Privileged reads for System changes and the diagnostics actions run off the main thread;
  the screen shows a loading indicator instead of freezing.
- The privileged service uses one watchdog thread for command deadlines and monitor
  restarts, and decodes command output without an extra copy.
- `docs/PERFORMANCE.md` records the hot paths, the caches and the measurement protocol.

## [1.3.0] - 2026-11-23

### Added

- One-hour master pause next to the master switch, with a deadline, a resume action and
  automatic resume. Pausing restores the captured system values.
- Quick Settings tile for enable and disable, with a Shizuku-unavailable state. Pause and
  resume stay in the notification, Home and the launcher shortcut.
- Foreground notification with the active profile and rate, pause/resume and disable.
- Optional pinned notification: when enabled, a swiped notification is restored right
  away; off by default.
- Launcher shortcuts for pause, Economy and diagnostics.
- System changes screen with the keys OneHZ may write, current and original values,
  restore-all, an external-change warning and a sanitized panel report export.
- Usage screen with time per rate, Always On Display and uncontrolled time, plus the
  profile split, for today and the last seven days. It also hosts the Sleep/Doze summary
  and session history; the Sleep detail keeps a compact summary and links to Usage. Usage
  has its own tab in the bottom bar and refreshes when it opens and every 30 seconds while
  visible, with a manual refresh action and a single empty state that can enable OneHZ.
- Setup offers the Quick Settings tile as an optional step that shows whether the tile was
  already added. No optional step completes the setup.
- Activation rules: low-battery guard with hysteresis, charging and a time window, each
  pointing at a saved profile.
- Per-app fixed rates and a system-default target, with schema 2 profile and backup files
  that still read schema 1. Backups also include activation rules.
- Suggested filter for unassigned games, players and camera apps.
- Explicit automation broadcasts for pause, resume, profile selection and toggle.
- Picture-in-picture detection from the pinned task; the video floor stays active while a
  PiP window is visible.
- Samsung AOD night brightness schedule and AOD rate reapply after a Doze maintenance
  window.

### Changed

- Profile duplication and a short undo for profile deletion, including app assignments.
- The foreground notification is dismissible by default; the pin option keeps it visible.
  It updates from state transitions instead of showing a static message.
- Activation rules, app targets and usage are included in Diagnostics or the existing
  settings flow without adding new permissions.
- Settings is grouped into General, Quick controls, Automation, Data, System, Updates and
  About. The catch-all "Advanced" section is gone, and the tile action lives in Quick
  controls with an added/not-added state.
- Diagnostics shows the tests first, including the Doze test, and offers a shortcut to
  Sleep when it is off. The Sleep screen links to Diagnostics instead of embedding a test.
- The active profile card on Home links to activation rules with an "Automate this
  profile" action.
- Baseline Profile regenerated for 1.3.0; cold start median is 216 ms on the tested POCO.

### Fixed

- The foreground notification is removed when the service stops.
- A late notification refresh can no longer re-post the foreground notification after OneHZ
  is disabled.
- Leaving a Doze maintenance window reapplies the AOD rate instead of waiting for another
  screen cycle.
- App targets are applied when the app comes to the foreground.

## [1.2.2-beta.2] - 2026-11-23

### Changed

- The per-app battery-saver exception is offered when an app is added, not only when the
  assignment is edited. The add sheet and the edit sheet now show the same switch, and the
  chosen value is kept when the app is saved with a new custom profile.
- The app row badge now reads **Keeps its profile** instead of **Economy ignored**, and uses
  the normal accent color instead of the warning color.

## [1.2.2-beta.1] - 2026-11-22

### Added

- **Doze with music** switch in Sleep. When enabled, Doze ignores audio playback and
  stays active; when disabled, Doze pauses with music. The option is off by default and
  warns that audio may fail on some devices.
- Diagnostics now report the foreground app, its source (task-stack listener or touch
  probe), the active profile, the active layer and the app layer.

### Changed

- Sleep now keeps Doze active while charging by default. The old "Pause while charging"
  switch became **Doze while charging**; explicit 1.2.1 choices are preserved when
  upgrading, and new installs start with it on.
- Switch descriptions now explain the effect of the current state across Home, AOD, Sleep,
  video, profiles, apps, and update settings. Titles stay stable.
- Sleep idle commands prefer `cmd deviceidle` and fall back to `dumpsys`, cutting the
  common command path in half.
- Idle confirmation runs at 0/400/1200 ms, stops at the first success, and skips the large
  state dump when the public deep-idle check already confirms it.

### Fixed

- Sleep re-evaluates charging, music, pause, and preference changes while the screen is
  off. Music stopping or the charger being unplugged now forces Doze without another screen
  cycle; music starting or the charger being plugged in leaves idle.
- Music playback is observed through the platform callback instead of being read only at
  screen-off, with a short debounce and no polling.
- Leaving idle after a guard change now also sends `deviceidle motion`; `unforce` alone
  could keep the device in IDLE while the screen stayed off.
- A delayed idle verification can no longer overwrite the state after screen-on or after a
  guard change.
- The old pause-with-music preference and 1.2.x backups migrate to the positive Doze with
  music switch without changing the user's previous choice.
- Diagnostics is always available from Settings. The hidden seven-tap unlock and the
  one-way hide toggle were removed, so a fresh install can reach the engine report without
  a gesture.
- Per-app profiles are applied when an app comes to the foreground, even before the first
  touch inside it. The privileged service follows task-stack changes; if the platform
  rejects that listener, the engine falls back to one uncached foreground read after
  touch-up.
- The touch monitor stays active while app assignments exist, so a fixed single-step app
  profile can be left without losing foreground detection.

## [1.2.1] - 2026-11-22

First stable release of the 1.2.1 patch. Includes the AOD/Sleep fixes from 1.2.1-beta.1
and a broad internal modernization: storage, UI state, icons, edge-to-edge, Baseline
Profile, and release tooling.

### Added

- Baseline Profile module, generator, and `profileinstaller` integration.
- `scripts/validate-version.py` and `scripts/bump-version.py`, also used by CI.
- Secret scanning (gitleaks) and dependency review in CI.
- `scripts/generate-material-symbols.py` for the bundled icon set.

### Changed

- Preferences moved to DataStore behind a synchronous facade, with a one-time
  migration from the legacy `onehz_prefs.xml`. Downgrading after the migration
  restores defaults, so export a backup before installing this release.
- Screens collect state through small ViewModels with
  `collectAsStateWithLifecycle`.
- Edge-to-edge layout, predictive back, and theme-driven system bars.
- Text fields use `TextFieldState`; sliders use `SliderState`/`RangeSliderState`.
- Compiled against SDK 37.1 with AGP 9.5.2, Gradle 9.9.2, and Kotlin 2.4.21.
- Package queries use the typed `ApplicationInfoFlags` APIs.
- Bottom sheets use explicit `SheetState`s instead of the deprecated helper.
- The Sleep detail screen uses the shared "How it works" card, a compact note only when
  Sleep is off, a status line only for active/paused/failure states, one dismissible
  warning, consistent icons on its switches, and less repeated copy.
- Primary switches now use icons consistently; sub-options stay icon-free.
- The video card now separates the minimum rate from the detection rules. The rules and
  the global forced-app list open in a focused sheet, and the card shows the active rule
  count plus a warning when no positive signal is enabled.

### Fixed

- The AOD rate switch is available on every supported device. Devices without the
  Samsung AOD brightness key now show an explanation instead of hiding the option.

### Removed

- `compose-material-icons-extended`; the 57 used icons are bundled as vector
  drawables.

## [1.2.1-beta.1] - 2026-11-22

First beta of the 1.2.1 patch. Fixes the AOD switch hierarchy and keeps the Sleep
options available while the feature is off.

### Fixed

- The Home AOD switch is now the only AOD master. Turning it off pauses rate and
  brightness without resetting their choices; the detail screen no longer duplicates the
  master.
- AOD rate and brightness are independent again: turning the rate off no longer hides
  brightness or its restore action.
- AOD master migration derives the new switch from the existing rate/brightness choices.
  Backups without the new field remain compatible.
- Sleep detail no longer duplicates the Home master switch. With Sleep off, behavior
  options, wake-up apps and historical measurements remain visible and editable; test and
  pause actions require Sleep on.
- The Home Sleep subtitle now says "Off" when Sleep is disabled instead of describing
  Doze.

### Changed

- Backup includes the AOD master switch (`aodMasterEnabled`).

## [1.2.0] - 2026-11-22

First stable release after 1.1.0-beta.1. Adds reusable profiles, backup and Sleep, and
reviews the Home hierarchy, naming and content.

### Added

- AOD and Sleep now open dedicated detail screens; Home keeps a compact status summary.
- “Automatic Economy” toggle in **Manage profiles**.
- First-enable confirmation for Sleep, with the notification/VoIP warning before the
  feature is turned on.
- “Restore system brightness” action in the AOD detail screen.
- “Video” shortcut in the profile card; per-profile video rules stay in the editor and
  the forced-app list is clearly global.
- Migration banner explaining Normal/ECO → Equilibrado/Economia and the new Desempenho
  profile.
- Dedicated **Backup and restore** screen with explicit “Includes” / “Does not include”
  lists and a localized import result dialog.

### Changed

- Home now shows the real control state, the selected profile and, when different, the
  profile in use.
- Portuguese names are **Economia / Equilibrado / Desempenho**; “ECO” and “Normal” are no
  longer used in the UI.
- AOD no longer says “screen off (AOD)”; it always uses the panel minimum and explains it.
- Sleep status and measurement labels are clearer: “In Doze for…”, “Last sleep session”,
  “Battery use”, “Partial data”.
- Apps explain that an assignment references a profile and that editing it affects every
  app that uses it.
- Setup explains that the Doze exception is for OneHZ only and is not the Sleep feature,
  and links to the Shizuku setup guide.
- Fastlane descriptions and screenshots updated for 1.2.0; Spanish store listing added.

### Fixed

- Importing a backup created before Sleep existed no longer disables/reset Sleep or
  wrongly reports “Sleep settings restored”.
- Import errors are localized instead of showing `invalid-backup` / `file-too-large`.
- The profile card no longer overflows when the automatic-Economy badge is shown (POCO).
- Plural handling for profile deletion and backup counts (including `many` in PT/ES).
- Unused legacy strings removed; the AOD profile picker strings are gone.

### Feature set

- Economy, Balanced and Performance profiles generated from the device panel.
- Manual active-profile selection with automatic Economy while the system battery saver
  is on.
- Custom profiles with create, rename, edit and delete actions.
- “Restore default” for the three built-in profiles.
- Per-app assignments that reference a saved profile instead of copying its staircase.
- Per-profile video settings: enabled flag, minimum refresh rate and detection rules.
- AOD now always uses the lowest rate exposed by the panel.
- Backup and restore through a versioned JSON file using the Storage Access Framework.
- Configuration backup now includes the Sleep settings; the system Doze whitelist is not
  included.
- Import adapts unsupported refresh rates to the current panel and reports the result.
- Migration from the legacy Normal/ECO profiles and copied per-app staircases.
- Sleep: optional forced Doze on screen-off, with deep/light idle, pause, a cross-midnight
  time window, charging and music guards, a wake-up app list, and local 24-hour
  measurements (screen-off time, Doze time, rest periods and battery rate).

### Changed

- The Home profiles section now shows the active profile with a quick switcher and a
  separate management screen.
- Per-profile enable switches were replaced by one master switch and an active-profile
  selection.
- The AOD frequency picker was removed; the minimum is shown instead.
- The default video rules enable MediaSession, paused-session blocking and the video codec
  rule, leaving the media-audio rule off.
- The per-app ECO exception and the active-profile badge now use the Economy name.

## [1.1.0-beta.1] - 2026-11-21

First beta after 1.0.1. Adds Xiaomi/Redmi/POCO support, removes the LTPO requirement,
and makes video detection configurable.

### Added

- Xiaomi/Redmi/POCO support through `secure/miui_refresh_rate` (HyperOS 2/3) and
  `secure/user_refresh_rate` (HyperOS 1 fallback).
- Capability-based compatibility gate: Samsung or Xiaomi/Redmi/POCO with at least two
  refresh rates.
- Exact snapshot/restore of the HyperOS rate key on release and after a crash.
- HyperOS diagnostics route and observed-rate reporting.
- Default profiles: normal **device maximum → 60 Hz → minimum** (2 s / 5 s) and ECO
  **60 Hz → minimum** (2 s).
- Profile editor warning on Xiaomi when a step uses 30 Hz: the panel can reduce the
  brightness and OneHZ cannot compensate.
- Diagnostics now report screen brightness/mode, battery-saver state, and the active
  rate route.
- Configurable video detection rules: MediaSession, paused-session veto, video decoder,
  and media audio can each be enabled or disabled from the new detection settings sheet.
- Forced app list: packages that are always treated as video while in the foreground.
- The video configuration travels to the Shizuku UserService over the binder, with
  validated package names and a 64-app cap.
- A configuration change re-probes video immediately instead of waiting for a touch.

### Changed

- LTPO is no longer required; a multi-rate panel is enough.
- The AOSP/generic backend was removed. Unsupported manufacturers are blocked and
  warned instead of receiving experimental writes.
- AOD brightness is Samsung-only and is hidden on Xiaomi.
- `BootReceiver` and the keep-alive service respect the strict gate.
- The Home ECO badge follows the system battery-saver broadcast while the app is open,
  instead of waiting for the next resume.
- Version 1.1.0-beta.1 (`versionCode 1010001`).

### Known limitations

- On the tested POCO X7 Pro, 30 Hz is dimmer at the panel level. System brightness,
  framebuffer, and backlight are identical to 60/120 Hz, and the vendor knobs reachable
  through Shizuku do not change it. See [COMPATIBILITY](docs/COMPATIBILITY.md#30-hz-brightness-on-hyperos).

## [1.0.1] - 2026-11-21

### Added

- Optional GitHub update check, enabled only after explicit consent.
- Automatic checks happen only when the app opens, respecting a user-selected minimum
  interval (24 hours, 3 days, 7 days, or 30 days).
- Update channel setting: stable only, or stable plus pre-releases.
- Dismissible Home banner and a Settings status card with a manual "Check now" action.
- SemVer comparison with pre-release support, ETag caching, and release-link
  validation.
- Manual GitHub Releases links in Settings and About.
- GitHub Sponsors and LivePix support links, with clear regional labels in the app and
  README.
- Standardized the About → Credits section with consistent titles and subtitles.

### Changed

- Added the `INTERNET` permission, used only by the opt-in update checker.
- Updated privacy documentation and README permissions.
- Version 1.0.1 (`versionCode 1000200`).

## [1.0.0] - 2026-11-21

First public stable release.

### Added

- Refresh-rate staircase with 1–5 tiers per profile.
- Independent normal, ECO (battery saver), and AOD profiles.
- AOD brightness control with a safety band and system restore action.
- Per-app profiles with optional “Ignore ECO” exception.
- Video mode floor based on MediaSession, Codec2, and AudioService signals.
- Wake/unlock pulse.
- Device-aware default profiles from Samsung's panel rate list.
- Guided setup for LTPO compatibility, Shizuku, battery optimization, Doze, and
  notifications.
- Optional foreground service without wake locks.
- In-memory diagnostics with log filters, test actions, and report copy.
- System, light, dark, and AMOLED themes.
- Portuguese (Brazil), English, and Spanish translations.
- GitHub Actions CI and signed release workflow.
- Bilingual README, MIT license translation, third-party notices, credits, and project
  documentation.

### Changed

- Battery-saver mode is named **ECO** throughout the app and codebase.
- All user-facing text moved to string resources; diagnostics and code use English.
- Release version is now `1.0.0` (`versionCode 10000`).
- Release builds keep R8 and resource shrinking; APK is about 3.1 MB.
- Signing supports environment variables for CI and keeps the keystore outside the repo.
- Documented that OneHZ includes portions derived from Adaptive Hz (MIT), added the
  `NOTICE` file, and completed third-party notices (AndroidX, Compose, Kotlin,
  kotlinx.coroutines).

### Fixed

- Foreground-app lookup no longer risks truncating `dumpsys activity` output.
- Samsung battery-saver refresh-rate settings are snapshotted and restored.
- Foreground service type is guarded for Android 12–13.
- Boot receiver is no longer exported.
- Backup/device-transfer rules were added.
- Removed legacy preference migration and unused token-mode code.

### Known limitations

- Tested only on Samsung Galaxy S25+ (`SM-S936B`), Android 17 / One UI 9.0.
- Samsung LTPO devices only.
- Shizuku must be running; it may need to be restarted after a reboot.
- PiP video is not detected yet.
- Other devices, brands, and WQHD+ are untested.

[1.3.6]: https://github.com/neveSZ/onehz/releases/tag/v1.3.6
[1.3.5]: https://github.com/neveSZ/onehz/releases/tag/v1.3.5
[1.3.3]: https://github.com/neveSZ/onehz/releases/tag/v1.3.3
[1.3.2]: https://github.com/neveSZ/onehz/releases/tag/v1.3.2
[1.3.2-beta.1]: https://github.com/neveSZ/onehz/releases/tag/v1.3.2-beta.1
[1.3.1]: https://github.com/neveSZ/onehz/releases/tag/v1.3.1
[1.3.0]: https://github.com/neveSZ/onehz/releases/tag/v1.3.0
[1.2.2-beta.2]: https://github.com/neveSZ/onehz/releases/tag/v1.2.2-beta.2
[1.2.2-beta.1]: https://github.com/neveSZ/onehz/releases/tag/v1.2.2-beta.1
[1.2.1]: https://github.com/neveSZ/onehz/releases/tag/v1.2.1
[1.2.1-beta.1]: https://github.com/neveSZ/onehz/releases/tag/v1.2.1-beta.1
[1.2.0]: https://github.com/neveSZ/onehz/releases/tag/v1.2.0
[1.1.0-beta.1]: https://github.com/neveSZ/onehz/releases/tag/v1.1.0-beta.1
[1.0.1]: https://github.com/neveSZ/onehz/releases/tag/v1.0.1
[1.0.0]: https://github.com/neveSZ/onehz/releases/tag/v1.0.0
