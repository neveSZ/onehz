# Privacy Policy

**Last updated:** 2026-12-31

OneHZ is a local-first Android app. This document explains what the app does with your
data.

## Summary

- The `github` flavor requests the `INTERNET` permission **only for the optional update
  checker**, which is **off by default**.
- The `fdroid` flavor removes the update checker at compile time and **does not request the
  `INTERNET` permission at all** (100% offline).
- There is **no analytics, advertising, telemetry, crash reporting, or account system**.
- Configuration, Sleep measurements, and diagnostics stay on your device.

## Data stored on the device

OneHZ stores its settings in DataStore (migrated from legacy Android `SharedPreferences`):

- device profiles (Economy, Balanced, Performance and custom), the active profile,
  per-app assignments/targets, and activation rules (low battery, heating, charging, and
  time window);
- video settings (including the forced-video app list) and AOD settings (including the
  Samsung AOD night schedule);
- feature toggles, theme/language preferences, and `release_notes_seen_version` (so the
  one-time "What's new" dialog is shown only once per version);
- usage stats: daily time buckets per refresh rate, AOD, uncontrolled time, profile split,
  and local per-app foreground time (recorded from transitions already received by the
  engine, without `PACKAGE_USAGE_STATS` and pruned after 30 days);
- Sleep state and measurements: pause, time-window, and forced flags, plus a bounded local
  ledger of screen-off and device-idle spans with the battery level at the start and end
  of each session. It is used only to show the 24-hour totals in the app;
- session markers used to restore system settings after a crash;
- a small snapshot of the Samsung battery-saver settings and the HyperOS rate key that
  OneHZ changed;
- update-check settings (enabled, interval, channel, last attempt) and the last release
  metadata returned by GitHub (`github` flavor only).

This data is private to the app. The app has `allowBackup="false"` and excludes its
preferences from cloud backup and device transfer.

## Manual backup and restore

Settings → **Backup and restore** is user-initiated. OneHZ opens the Android system file
picker and writes or reads a JSON file at the location you choose. The file contains the
profiles, active profile, per-app assignments and their targets, activation rules, video
settings and the forced-video app list, AOD settings (including the Samsung AOD night
schedule), Sleep settings, and the master switch. It may therefore contain the package
names of apps you configured. The system Doze exception list is not included.

The file is not uploaded, synchronized or sent anywhere by OneHZ. You control where it is
stored and when it is deleted. The app does not request broad storage permission; access
is limited to the file selected in the system picker.

## Diagnostics

The diagnostics screen keeps up to 500 log entries **in memory only**. Nothing is
uploaded or written to storage. You can copy the report manually and choose whether to
share it in a bug report. Remove any personal information before posting.

## Update checks (opt-in, `github` flavor only)

The update checker exists only in the `github` flavor (it is removed at compile time in
`fdroid`). It is disabled until you enable it in **Settings → Updates** and accept
the explanation shown there. Android grants the `INTERNET` permission at install time;
the in-app option controls whether OneHZ uses it.

When enabled, the app contacts the public GitHub API **only when you open OneHZ**, at
most once per the chosen interval:

- stable channel: `https://api.github.com/repos/neveSZ/onehz/releases/latest`;
- stable plus pre-releases: `https://api.github.com/repos/neveSZ/onehz/releases`
  (the latest releases are compared locally).

The request includes the app version in the `User-Agent` header. Like any HTTPS request,
GitHub receives your IP address and that header. OneHZ does **not** send an account,
token, install identifier, device identifier, profile data, or telemetry. Release notes
are not stored; only the tag, URL, name, and pre-release flag of the newest release are
cached locally.

The checker never runs in the background, on a schedule, or from a service. If you
disable it, OneHZ stops making update requests. You can also open the GitHub Releases
page manually from Settings and About; that only hands the URL to your browser.

The channel can be set to stable only or to stable plus pre-releases. Pre-releases may be
less stable and are clearly marked in the app.

## Permissions

| Permission | Purpose |
|---|---|
| `QUERY_ALL_PACKAGES` | List installed apps so you can assign per-app profiles. |
| `RECEIVE_BOOT_COMPLETED` | Reapply the profile after a reboot. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | Keep the optional engine service alive. |
| `POST_NOTIFICATIONS` | Show the persistent service notification. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Optional battery exemption requested by you. |
| `INTERNET` | Optional GitHub update check (`github` flavor only, off by default; removed in `fdroid`). |
| Shizuku permission | Perform privileged display and settings operations. |

OneHZ does not use AccessibilityService, overlay, broad storage access, contacts,
location, camera, or microphone. Manual backup/restore uses the system file picker, not a
storage permission. The network is used only by the opt-in update check.

## External links

The About and Updates screens link to GitHub, GitHub Releases, GitHub Sponsors, LivePix,
Shizuku, and Adaptive Hz. Opening a link hands the URL to your browser; OneHZ does not
send data with it. Those sites have their own privacy policies.

## Changes

This policy will be updated before any new network feature is added.

## Contact

For privacy questions, open an issue at
<https://github.com/neveSZ/onehz/issues>. Do not include secrets or personal data.
