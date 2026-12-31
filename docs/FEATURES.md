# Features

**English** · [Português (Brasil)](FEATURES.pt-BR.md)

This page describes what each OneHZ feature does and how it behaves. For install and
update instructions see [INSTALL](INSTALL.md); for devices and limitations see
[COMPATIBILITY](COMPATIBILITY.md).

All profiles apply only while OneHZ is enabled and connected to Shizuku.

---

## 1. Refresh-rate staircase (1 to 5 tiers)

**What it does:** each profile has one to five tiers. Every tier has a refresh rate and,
except the last one, a hold time.

**How it works:**

- a touch sets the first tier immediately;
- each hold time elapses and the next tier is applied;
- the last tier is the resting rate and has no time limit;
- a single-tier profile behaves as a fixed rate and does not start the touch monitor;
- tiers must descend (for example 120 → 60 → 30);
- hold times range from 0.5 s to 60 s in 0.5 s steps;
- while a finger is on the screen, the step-down is deferred (up to 20 rechecks of
  100 ms) so the UI does not drop while you are interacting.

## 2. Profiles: Economy, Balanced and Performance

**What it does:** stores reusable configurations and applies the selected one.

**How it works:**

- a fresh install creates three built-in profiles:
  - **Economy** — the lowest bands, generated from the panel minimum;
  - **Balanced** — the default profile, using the highest rate above 60 Hz when available;
  - **Performance** — preserves a 60 Hz-or-higher resting floor;
- the active profile is selected by the user on Home; the card shows the **selected** profile and, when they differ, the profile **in use**;
- the Home profile card has an **Automate this profile** shortcut that opens the activation rules;
- built-in profiles can be edited and restored to the device defaults;
- custom profiles can be created, renamed, edited, duplicated and deleted;
- a deleted profile can be restored with the short **Undo** action, including the app
  assignments it had;
- every profile stores its own video settings;
- per-app assignments reference a saved profile instead of copying its staircase.

On a panel with only two rates, the three profiles use the same two bands and differ only
by how long the maximum is held. The time at the minimum is the resting time until the
next touch, so there is only one adjustable hold on such panels.

## 3. Battery saver and the active profile

**What it does:** keeps the current behavior of switching to Economy while the system
battery saver is active.

**How it works:**

- the app listens to the system battery-saver broadcast and reapplies the policy;
- while battery saver is on, Economy is applied automatically unless the foreground app
  opts out with **“Keep this app’s profile during battery saver”**;
- when battery saver turns off, the selected profile returns;
- the behavior can be disabled in **Manage profiles → Automatic Economy**, so the selected profile is always used;
- while Economy is active, OneHZ disables Samsung's own battery-saver refresh-rate caps
  and **restores the original values** when the session ends. On Xiaomi, the HyperOS rate
  key is snapshotted and restored the same way. This prevents the system settings from
  staying modified after a crash or uninstall.

## 4. AOD rate

**What it does:** applies a fixed rate while the screen is off / Always On Display is
active.

**Master switch.** The AOD switch on the Home screen is the only master for this section.
Turning it off pauses both the rate and the brightness without resetting their choices.
The AOD detail screen has no duplicate master. The rate switch is available on every
supported device; only brightness is vendor-gated.

**How it works:**

- the AOD master is independent from the profiles;
- the AOD always uses the **lowest rate exposed by the panel**;
- when the screen turns off, timers and the touch monitor stop, so the device can enter
  Doze normally;
- turning the screen on resumes the active profile and applies the wake pulse.

## 5. AOD brightness

**What it does:** on Samsung, sets the AOD brightness from a percentage of the screen
brightness at lock time, with a safety band.

**Independent from the rate.** Brightness has its own switch and stays available when the
rate is off. It still obeys the AOD master switch on Home.

**How it works:**

- the app writes Samsung's `debug_aod_brightness` system setting (0–255);
- the AOD service reads that key when the AOD starts;
- OneHZ pre-writes the target while the screen is on, so it does not need to win a race
  during screen-off;
- one write per transition; no polling during AOD;
- a minimum/maximum percentage band keeps the AOD readable;
- “Restore system brightness” removes the key and returns control to the system.

This feature is **Samsung-only**. On Xiaomi, where the vendor process controls AOD
brightness, the row is shown as a disabled switch that explains the panel manages it. If you uninstall OneHZ, disable AOD brightness
first. If the key stays behind, remove it with:

```powershell
adb shell settings delete system debug_aod_brightness
```

## 6. Per-app profiles

**What it does:** assigns a saved profile to an installed app.

**How it works:**

- an app references one of the saved profiles (built-in or custom);
- the app row and the assignment sheet state: “This app uses profile X. Editing it changes every app that uses it.”;
- the foreground app is read only when at least one assignment exists;
- on touch and on resume, the app asks the Shizuku service for the foreground package;
- there is no periodic polling;
- editing the referenced profile updates every app that uses it;
- deleting a profile reassigns its apps to Balanced;
- if the app has no assignment, the active profile applies;
- the exception is available both when the app is added and when its assignment is
  edited, as **“Keep this app’s profile during battery saver”**;
- during automatic Economy, an app only keeps its profile when that exception is on;
- the exception is disabled for the Economy profile, because there is no separate app
  profile to keep.

## 7. Video mode

**What it does:** keeps the refresh rate at the minimum configured in the active profile
while a video is playing.

**How it works:**

- the foreground app must hold a video decoder in Codec2;
- a MediaSession that exists but is paused is authoritative: it is not treated as
  playing;
- without a MediaSession, a started `USAGE_MEDIA` audio player confirms playback;
- audio-only apps, the camera, and games do not hold a video decoder, so they do not
  trigger the floor;
- a probe runs ~1.8 s after the finger lifts and on discrete events (touch-up, audio start/stop,
  foreground change and a bounded retry while media audio is active), with no periodic timer;
- the video minimum has priority over the profile while playback lasts;
- **Try to match video rate:** when enabled, the configured minimum becomes the fallback. If
  the app reports the video rate, Android chooses a compatible display rate. Apps that do not
  report a rate keep using the fixed minimum;
- the forced-app list is global and applies to every profile, but the rules, the minimum and
  the matching option are stored per profile.

The defaults enable MediaSession, the paused-session veto, and the decoder rule; the
media-audio rule is off. Every rule can be changed per profile in a focused detection
sheet; the card shows the active rule count and warns when no positive signal is enabled.
The forced-app list is global and opens from the same sheet. A picture-in-picture window is
detected from the pinned task and keeps the video floor while it is visible and playing; a
paused window releases the floor like a paused full-screen player.

## 8. Wake pulse

**What it does:** avoids rendering the lock screen and unlock animation at the resting
rate.

**How it works:** on screen-on/unlock, the first tier is applied for about one second.
The pulse is debounced (1.2 s) because `SCREEN_ON` and `USER_PRESENT` usually arrive
together.

## 9. Device-aware defaults

**What it does:** creates sensible profiles on a fresh install.

**How it works:**

- reads the panel rates from the static Samsung feature list or from the Xiaomi
  `Display.supportedModes` fallback;
- on a panel with two rates, all three profiles use the maximum and minimum and differ
  only by the hold at the maximum (1 s / 2 s / 5 s);
- on a panel with more rates:
  - **Economy**: maximum 1 s → 60 Hz (or the highest rate below 60) 6 s → minimum;
  - **Balanced**: maximum 2 s → highest rate above 60 Hz (or 60) 5 s → minimum;
  - **Performance**: maximum 5 s → highest rate above 60 Hz 8 s → 60 Hz or higher;
- Economy video minimum is 30 Hz; Balanced and Performance use 60 Hz;
- unsupported rates are rejected in the editor;
- on the tested S25+ (10/20/24/26.67/30/40/48/60/80/120 Hz), the generated profiles are
  Economy 120 → 60 → 10, Balanced 120 → 80 → 10 and Performance 120 → 80 → 60.

Existing users keep their Normal/ECO staircases as Balanced/Economy and receive a new
Performance profile. The old video rules are preserved, while the video minimum follows
the new 30/60/60 defaults.

## 10. Guided setup

- Shizuku status and permission request (always shown first so capability-confirmed routes
  can be probed via Shizuku before finalizing compatibility);
- vendor/display compatibility check;
- battery-optimization exemption;
- Doze exception list (through Shizuku);
- notification permission;
- foreground-service notification (optionally pinned in Quick controls);
- an optional Quick Settings tile, shown as **Optional** or **Added**.

The optional step offers only the tile. Usage has its own bottom-bar tab, and activation
rules and Diagnostics live in Settings. No optional action completes setup; only **Finish
and enable** does (gated on both Shizuku ready and compatibility OK).

## 11. No wake locks

The optional foreground service keeps the engine alive without holding a wake lock. The
phone still enters Doze. Screen state changes are handled by system broadcasts, not by
polling.

## 12. Diagnostics

Settings → System → **Diagnostics**.

- in-memory log (up to 500 entries), not uploaded and not persisted;
- filters by tag and text;
- engine state, applied/observed Hz, last write, video detail, touch monitor state,
  screen brightness/mode, battery-saver state, and the active rate route;
- a **Tests** card at the top of the summary runs the first/resting tier and full-cycle
  display tests, plus the Doze test; with Sleep off, the Doze test offers **Open Sleep**;
- “Verify display control” and “Restore system brightness” safety actions;
- diagnostic report can be copied manually for a bug report.

## 13. Appearance

System, light, dark, and AMOLED themes. AMOLED uses true black on OLED panels.

## 14. Backup and restore

**What it does:** exports and imports the complete behavior configuration.

**How it works:**

- Settings → Data → **Backup and restore** writes a versioned JSON file through the
  system file picker, without storage permissions;
- the file includes all profiles, the active profile, app assignments and their targets,
  activation rules, video settings, AOD settings, Sleep settings, the master switch, and
  the forced-video app list;
- app targets use profile schema 2, which still reads schema 1 files, and the backup keeps
  the same compatibility;
- the system Doze exceptions, Sleep measurements, the pause/forced state and the
  notification pin are transient/system state and are not included;
- theme, language, diagnostics, update cache, the release-notes seen version, and internal
  system-restore snapshots are not included;
- a backup created before Sleep settings existed does **not** change the current Sleep
  settings on import;
- import replaces the current behavior configuration after a confirmation;
- profiles whose rates are not supported by the current panel are adapted to the nearest
  supported rate, and the result summary reports how many were adapted;
- app assignments pointing to a missing profile fall back to Balanced.

## 15. Languages

Portuguese (Brazil), English, Spanish, German, Russian, Simplified Chinese, and
Indonesian. See [translation status](TRANSLATIONS.md).

## 16. Sleep (forced Doze)

Optional and off by default. The first enable asks for confirmation because notifications
and internet calls can be delayed. The Sleep switch on Home is the only master. With Sleep
off, the detail keeps the behavior options and wake-up list visible and editable, and
shows the compact measurement summary; only pause/resume requires Sleep to be on. The
Doze test lives in Diagnostics, not on this screen. The detail shows a compact note when
Sleep is off, a status line only for active, paused or failure states, and one dismissible
warning inside the "How it works" card.

When the screen turns off, OneHZ asks the platform to
enter Doze immediately instead of waiting for the inactivity timers:

- deep idle (default) or light idle;
- guards re-evaluated while the screen is off: pause for one hour, a time window that may
  cross midnight, charging, and music playback;
- a **Doze while charging** switch (on by default) that keeps idle while plugged in; turn
  it off to pause while charging;
- a **Doze with music** switch (off by default) that keeps idle even during audio;
- `unforce` on screen-on, when the feature is disabled, and after a crash or reboot;
- verification through the real device-idle state, with an explicit "The phone did not
  enter Doze" message instead of a false success;
- a wake-up list that adds apps to the system Doze exception list through Shizuku;
- local measurements: the detail shows a compact summary (screen-off, Doze and last
  session); the full 24-hour rows and the session history live in the Usage tab.

No wake lock is held and nothing is polled. The measurements are local and labelled as
measured by OneHZ; they include the Always On Display time. The detail links to the Usage
tab for the full breakdown. See [SLEEP.md](SLEEP.md).

## 17. Quick controls

**Pause.** Next to the master switch, **Pause for 1 hour** stops control and restores the
system values. The card shows the deadline and a **Resume now** action. The pause is
time-boxed and survives a restart; the engine resumes on its own.

**Quick Settings tile.** The OneHZ tile turns the app on and off; pause and resume stay in
the notification, Home and the launcher shortcut. Settings → Quick controls has an **Add
tile** action that asks the system to place it. The tile reports when Shizuku is
unavailable.

**Notification.** The foreground notification shows the active profile and the current
rate, and exposes **Pause for 1 hour** / **Resume now** plus **Disable**. Settings → Quick
controls → **Show refresh rate** can hide the rate and keep only the profile. With the rate
on, updates are coalesced to at most one per second; state changes (pause, AOD, idle,
profile) are immediate. While a video keeps a floor, the shown rate is the applied one; in
AOD the notification reads **AOD** instead of “Inactive”.

**Notifications access.** Settings → Quick controls → **Notifications** shows whether OneHZ
can post its notification and opens the permission or the system page. **Pin notification**
and **Show refresh rate** only work while notifications are enabled; disabling them turns
the stored pin off. The foreground service keeps running either way.

**Pin notification.** Settings → Quick controls → **Pin notification** is off by default.
When off, the notification can be swiped away and stays hidden until OneHZ is opened again.
When on, a confirmation explains that Android 14 and later still allows the swipe and
OneHZ restores the notification immediately; it does not keep the service alive or change
battery use. Turn it off in the same place at any time.

**Battery optimization.** While notifications are on and OneHZ is still optimized by the
system, Settings → Quick controls shows a warning that the notification updates may be
delayed in the background. **Allow** opens the system exemption dialog; the first visit also
asks once with the same action, and **Not now** keeps only the warning. The warning
disappears as soon as the app is exempt. On HyperOS, also set the app to **No restrictions**
and enable **Autostart**, because the vendor power manager is not covered by the standard
exemption. The exemption is optional: OneHZ works without it.

**App shortcuts.** Long-press the launcher icon for **Pause 1 h**, **Economy** and
**Diagnostics**. Using a shortcut keeps the current OneHZ screen open: Pause and Economy
show their confirmation toast and Diagnostics opens the Diagnostics screen on the same app
instance.

None of these entries polls, holds a wake lock or adds a new permission.

## 18. System changes and panel report

Settings → System.

**System changes** lists the keys OneHZ may write through Shizuku, the current value and the
original value when the session kept a backup. Samsung shows the rate keys, the AOD
brightness key and the battery-saver keys; HyperOS shows the active rate key. The row also
reports whether OneHZ is in the Doze exception list.

**Restore everything** turns the master switch off, stops the engine and restores the
captured rate, battery-saver and AOD brightness values. Profiles, app assignments and Sleep
settings stay saved, so it is safe to enable OneHZ again later.

**External changes.** If another app rewrites a key, the session audit reapplies the
OneHZ values and records the event; the screen shows a warning until it is opened again.

**Panel report** exports a plain-text file with the app version, device, vendor, panel
rates, gate verdict, Shizuku state, Doze exception and the keys above. It contains no
installed-app list or personal data.

## 19. Usage

Usage is the third bottom-bar tab (Home, Apps, Usage, Settings), so the quantitative data
is one tap away. The screen shows how long OneHZ spent at each rate today and in the last
seven days, plus the Always On Display time, the uncontrolled time and the profile split.
The rates are listed from the lowest to the highest, so the layout is stable regardless of
which tier was used the most. It also contains the Sleep/Doze summary, the session
history, and per-app time for the last seven days, so the quantitative data lives in one
place. The Sleep detail keeps a compact summary and links here.

The tab refreshes when you return to it, every 30 seconds while it is visible, and through
the refresh button. With no data it shows a single empty state; when OneHZ is off, that
state offers **Enable OneHZ**.

Rate data is recorded from engine transitions only, stored locally in daily buckets, and
pruned after 30 days. Nothing is uploaded. Per-app attribution uses only the foreground
transitions the engine already receives — the task-stack listener or post-touch probe —
without polling and without `PACKAGE_USAGE_STATS`. When continuous foreground tracking is
inactive, the card marks per-app data as partial. The Doze numbers are the same local
records the Sleep screen uses.

## 20. Activation rules

Settings → Automation → **Activation rules**. The Home profile card opens the same screen
through **Automate this profile**. Optional rules can switch to a saved profile based on
the environment. Rules never copy a profile, so editing it changes every rule and app that
points at it.

- **Low battery guard.** Uses a profile at or below a configurable threshold (5-50%, step
  5). A 4-point hysteresis avoids oscillating around the limit.
- **While charging.** Uses a profile while the charger is connected.
- **Time window.** Uses a profile inside a window that may cross midnight.
- **Heating.** Uses a profile when the system reports thermal throttling, at the chosen level
  (Moderate or Severe). It is based on Android's thermal level, not degrees Celsius, and
  releases with hysteresis; if the device never reports a level above 0, it does nothing.

Precedence: pause and AOD first, then the low-battery guard, heating, the time window,
charging, the foreground-app assignment, and finally the selected profile. The active layer is
shown in Diagnostics and the activity is counted in Usage.

## 21. App targets

An app assignment can point at a saved profile, pin a fixed rate, or hand control back to
the system. Fixed rates lock the refresh rate while the app is in the foreground and skip
the video floor; the system-default target releases the OneHZ values for that app. Editing
a referenced profile still changes every app that points at it, and backups keep the target
type. Profile schema 2 reads schema 1 files and the backup keeps the same compatibility.

## 22. Automation

OneHZ accepts explicit broadcasts for automation tools. The actions map to existing user
actions and return no data:

```text
io.github.nevesz.onehz.action.PAUSE_TIMED   extra: minutes (1-1440, default 60)
io.github.nevesz.onehz.action.RESUME
io.github.nevesz.onehz.action.SET_PROFILE   extra: profileId
io.github.nevesz.onehz.action.TOGGLE
```

Send an explicit broadcast to `io.github.nevesz.onehz` (for example with `am broadcast -a
... -n io.github.nevesz.onehz/.engine.OneHzActionReceiver`). The receiver only selects
saved profiles and pause/toggle state; there is no privileged operation.

## 23. AOD night schedule (Samsung)

On Samsung panels with AOD brightness support, a night window can use a different
brightness inside the safety band. The value is chosen when the screen turns off, uses the
same band and is clamped like the base percentage. Changing the window applies on the next
lock; nothing is written while the screen is off.

## 24. In-app release notes

The first normal open after an update shows a one-time **What's new** dialog with the
current version's Fastlane changelog — the same short text as the store listing — in the
app language, with English as the fallback. A fresh install skips the dialog because Setup
is the onboarding; opening the app from a shortcut defers it to the next normal open. The
same dialog is always available from **Settings → About → What's new in this version**, and
its **Full changelog** button opens `CHANGELOG.md` on GitHub. The seen version is stored
locally (`release_notes_seen_version`) and is not part of backups.
