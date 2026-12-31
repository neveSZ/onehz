# FAQ

**English** · [Português (Brasil)](FAQ.pt-BR.md)

### Is OneHZ free?

Yes. All features are free and open source (MIT). Donations through
[GitHub Sponsors](https://github.com/sponsors/neveSZ) or <https://livepix.gg/onehz> are
optional and never unlock features.

### Does OneHZ need root?

No. It uses **Shizuku**, which can run through wireless debugging or root. Root is not
required.

### Why Shizuku instead of accessibility?

AccessibilityService can interfere with banking apps and other sensitive applications.
OneHZ deliberately avoids it. Shizuku provides a narrower, explicit privileged channel.

### Why only Samsung and Xiaomi/Redmi/POCO?

The validated display control uses vendor-specific settings: Samsung's `refresh_rate_mode`
plus `peak/min`, and HyperOS's `miui_refresh_rate` (or `user_refresh_rate`). Starting in
`1.3.2`, OneHZ also includes a capability-based AOSP/LineageOS route confirmed
through Shizuku, though it has not yet been validated on a physical device. Devices without
a confirmed route remain blocked instead of pretending to work.

### Why does the display need two refresh rates?

The staircase switches between rates. A single-rate panel has nothing to switch to, so
the app fails closed. **LTPO is not required**; a 120/90/60/30 panel is enough.

### What are Economy, Balanced and Performance?

They are three built-in profiles generated from the panel:

- **Economy** uses the lowest useful bands and is applied automatically while the system
  battery saver is on;
- **Balanced** is the default profile and uses the highest rate above 60 Hz when available;
- **Performance** keeps a resting floor of 60 Hz or higher.

You can select the active profile on Home, edit any built-in profile and restore it to the
device defaults. Custom profiles are also supported.

### Why does the card show one profile selected and another in use?

When **Automatic Economy** is on and the system battery saver is active, OneHZ uses
Economy even if another profile is selected. The Home card shows the selected profile and
the profile in use. Turn off **Automatic Economy** in **Manage profiles** to always use the
selected profile.

### Why does my app profile become Economy with battery saver on?

When the system battery saver is on and **Automatic Economy** is enabled, Economy applies
to every app unless the app keeps its own profile. Open **Apps → Configured**, tap the app
and turn on **“Keep this app’s profile during battery saver”**. The same switch is offered
when you add the app. The app row then shows **Keeps its profile** instead of the Economy
badge.

### What happens on a panel with only two refresh rates?

All three profiles use the same two bands and differ only by how long the maximum is held
(1 s / 2 s / 5 s). The minimum is the resting rate until the next touch, so there is only
one adjustable hold on those panels.

### What refresh rate does AOD use?

The lowest rate exposed by the panel. There is no separate AOD frequency picker. If the
panel rejects a very low rate in AOD, the engine falls back to 30 Hz and logs the failure.

### Can I hide the refresh rate from the notification?

Yes. Settings → Quick controls → **Show refresh rate** turns it off and the notification
keeps only the profile name. The option, like **Pin notification**, is only available while
OneHZ notifications are enabled; the **Notifications** row in the same section can request
the permission or open the system page. State changes (pause, AOD, idle) always update the
notification immediately; rate changes are coalesced to at most one per second.

### The notification updates late. Why?

Android may throttle an app that is still subject to battery optimization while it runs in
the background, so the engine keeps the rate correct but the notification text lags. Settings
→ Quick controls shows **Battery optimization is on** in that case; **Allow** opens the
system exemption dialog. On HyperOS, also set the app to **No restrictions** and enable
**Autostart**, because the vendor power manager keeps its own restrictions. Keeping OneHZ
exempt is what makes the background updates prompt; the app still works without it.

### Can I back up my settings?

Yes. Settings → Data → **Backup and restore** exports a versioned JSON file through the
system file picker. It includes all profiles, app assignments and their targets, activation
rules, video settings and the forced-video app list, AOD settings (including the Samsung
AOD night schedule), Sleep settings and the master switch. Theme, language, diagnostics,
Sleep measurements, the release-notes seen version and the system Doze exceptions are not
included. Importing
replaces the current behavior configuration and adapts unsupported rates to the current
panel. A backup created before
Sleep settings existed does **not** change the current Sleep settings.

### Does AOD brightness work on Xiaomi?

No. Xiaomi's AOD brightness is automatic and controlled by the AOD process/light
sensor (`aod_brightness_level` is a factory feature, not a Settings key). The Samsung
`debug_aod_brightness` route does not exist there, so the brightness row is shown as a
disabled switch that explains the panel manages it.

### Why is the screen darker at 30 Hz on Xiaomi?

On the tested POCO X7 Pro the 30 Hz panel mode itself is dimmer: system brightness,
framebuffer, and reported backlight are identical to 60/120 Hz, but the panel/vendor PQ
applies a different gamma. The vendor knobs reachable through Shizuku (`shell`, no root)
do not change it, so no app can compensate. OneHZ keeps 30 Hz available and shows a
warning in the profile editor. See
[COMPATIBILITY](COMPATIBILITY.md#30-hz-brightness-on-hyperos).

### Which device was tested?

A Samsung Galaxy S25+ (`SM-S936B`), Android 17, One UI 9.0, build `S936BXXSEDZK4`,
and a POCO X7 Pro (`2412DPC0AG`, `rodin`), Android 17, HyperOS 3.0
(`OS3.0.304.0.WOJMIXM`). See [COMPATIBILITY](COMPATIBILITY.md).

### How do I get beta builds?

Beta builds are published as pre-releases on the same
[releases page](https://github.com/neveSZ/onehz/releases):

- install the APK manually from the pre-release, or
- enable **stable + pre-releases** in the in-app update checker, or
- enable pre-releases for the OneHZ source in Obtainium.

A beta uses the same signing key and a higher `versionCode` than the current stable, so
it installs over the stable release and keeps your settings. The next stable has a higher
`versionCode`, so installing it over the beta returns you to the stable channel.

### What changed in 1.3.0?

- Quick controls: one-hour pause, an on/off Quick Settings tile, a state-aware notification
  with an optional pinned mode, and launcher shortcuts. Pause restores the system values
  and resumes on its own.
- Usage is the third bottom-bar tab (Home, Apps, Usage, Settings). It refreshes on return
  and every 30 seconds while visible, and shows time per rate, AOD and uncontrolled time
  for today and seven days, plus the Sleep/Doze summary and session history. The Sleep
  detail keeps a compact summary and links to the Usage tab. With OneHZ off and no data,
  the tab offers **Enable OneHZ**.
- Activation rules for low battery, charging and a time window; per-app fixed rates and a
  system-default target. Profile schema 2 still reads schema 1.
- Settings is organized into General, Quick controls, Automation, Data, System, Updates and
  About; there is no Advanced section. The optional setup step is only the Quick Settings
  tile, and only **Finish and enable** completes setup.
- The Doze test moved from the Sleep screen to the **Tests** card in Diagnostics; with Sleep
  off it offers **Open Sleep**. The Home profile card has **Automate this profile**, which
  opens the activation rules.
- Picture-in-picture is detected from the pinned task, and Samsung gets an AOD night
  schedule.
- System changes lists the keys OneHZ may write and restores the captured values.
- Export a backup before downgrading: older versions cannot read schema 2 app targets.

### What changed in 1.2.2-beta.2?

- The per-app battery-saver exception is now offered when an app is added, not only when
  its assignment is edited. The app row shows **Keeps its profile** instead of **Economy
  ignored**.

### What changed in 1.2.1?

- The AOD rate switch is available on every supported device. Non-Samsung devices show
  the AOD brightness row as a disabled switch with an explanation.
- The Sleep detail was redesigned: one master on Home, behavior options always available,
  one dismissible warning, a status line only for active/paused/failure states, and
  consistent icons on the switches.
- Video settings are clearer: the minimum rate is separate from the detection rules, and
  the rules plus the global forced-app list open in a focused sheet.
- Preferences moved to DataStore with a one-time migration. Export a backup before
  downgrading, because the legacy XML is cleared after the migration.
- Baseline Profile, bundled icons, edge-to-edge, ViewModels, and release tooling.
- Distributed through ShizuStore (recommended), GitHub Releases, and Obtainium.

### What changed in 1.2.1-beta.1?

- The Home AOD switch is now the only AOD master; the detail screen no longer repeats it.
- AOD rate and brightness are independent again. Turning the rate off no longer hides
  brightness or its restore action.
- The AOD master is migrated from the old rate/brightness choices, and existing backups
  stay compatible.
- With Sleep off, the detail keeps the behavior options, wake-up apps and measurements
  visible and editable; test and pause require Sleep on.
- The Home Sleep subtitle now says "Off" when Sleep is disabled.

### What changed in 1.2.0?

- Reusable **Economy, Balanced and Performance** profiles, plus custom profiles.
- Manual profile selection with optional **Automatic Economy** while the system battery
  saver is on.
- Per-app assignments now reference a saved profile instead of copying its staircase.
- Per-profile video minimum and detection rules; the forced-app list is global.
- AOD always uses the panel minimum; the AOD brightness action now has a system restore.
- Optional **Sleep** (forced Doze) with a first-enable warning, guards and local
  measurements.
- Backup includes Sleep settings; a backup without Sleep does not change them.
- Home was reorganized; AOD and Sleep now have detail screens.
- Portuguese profile names are **Economia / Equilibrado / Desempenho**.

### What is Sleep (Doze)?

Sleep is an optional feature that asks Android to enter **Doze** as soon as the screen
turns off. Doze is Android's deep sleep state. Regular calls and alarms still work, but
notifications and internet calls (WhatsApp, Telegram, etc.) may be delayed. Sleep is off
by default, asks for confirmation before the first enable, and can be paused for one hour
at any time. See [SLEEP](SLEEP.md).

### Will updating change my profiles?

The staircases are kept, but the model changes. Normal becomes Balanced, ECO becomes
Economy, and a new Performance profile is created. Copied per-app profiles become
references to a matching profile (or to a deduplicated custom profile). Preferences are
migrated to DataStore on the first start; the old XML is cleared, so downgrading after the
migration shows defaults for settings changed later. If you want the old layout back, edit
the profiles or restore the built-ins to their device defaults.

### Why did OneHZ show a "What's new" dialog after updating?

The first normal open after a version change shows the current release notes once, in the
app language (the same short text as the store listing), with English as the fallback.
Dismiss it with **Got it**; reopening the app does not show it again. A fresh install skips
the dialog because Setup is the onboarding, and the notes stay available from **Settings →
About → What's new in this version**. **Full changelog** opens `CHANGELOG.md` on GitHub.

### Why does control stop after a reboot?

Shizuku may need to be restarted after a reboot (wireless debugging/ADB). OneHZ
reconnects when Shizuku becomes available and fails closed until then.

### Why didn't the per-app profile apply right after opening the app?

Older versions re-read the foreground app only on touch-down, so an app opened from the
launcher, recents, or a notification could still be treated as the previous app until you
touched inside it. OneHZ now follows task-stack changes while the screen is on and falls
back to a touch-up read when the platform rejects that listener. If it still happens,
touch once inside the app and send a diagnostics report.

### Why is OneHZ not on Google Play?

It uses Shizuku, `QUERY_ALL_PACKAGES`, and a battery-optimization exemption, and it
modifies hidden Samsung and HyperOS settings. Distribution through ShizuStore, F-Droid,
GitHub Releases and Obtainium keeps the project simple and transparent.

### Does OneHZ collect data?

No personal data is collected. The optional update checker uses the internet only after
you enable it; there are no analytics, ads, or telemetry. See [PRIVACY](../PRIVACY.md).

### How do I open Diagnostics?

Open **Settings → System → Diagnostics**. The report is generated locally, can be paused or
cleared from that screen, and is only shared when you copy it.

### The AOD brightness is stuck after uninstalling. What do I do?

Run:

```powershell
adb shell settings delete system debug_aod_brightness
```

or reinstall OneHZ and use **Settings → System → Diagnostics → Restore system brightness**.

### Why is the battery-saver profile called Economy?

“Economy” is the user-facing name for the lowest-band profile. “ECO” remains only in old
changelog entries and internal legacy keys; it is no longer the profile name.

### Why does the rate not change in some apps?

Some apps/games set their own preferred frame rate or use surface-level frame-rate
overrides. OneHZ controls the system peak/min values; it cannot override every app-level
decision. Please report the app and the diagnostic state.

### Does it work with another refresh-rate controller?

No. Running two controllers at the same time causes conflicting writes. Disable the
other one.

### The rate stayed at a fixed value after the app was killed. How do I restore it?

Open OneHZ again; on the next Shizuku connection it restores the pending session. If that
does not work, on Samsung run:

```powershell
adb shell settings put secure refresh_rate_mode 2
adb shell settings delete system peak_refresh_rate
adb shell settings delete system min_refresh_rate
```

On Xiaomi/Redmi/POCO, check the keys with:

```powershell
adb shell settings get secure miui_refresh_rate
adb shell settings get secure user_refresh_rate
```

Grant the optional battery exemption to reduce the chance of the app being killed.

### Why is 1 Hz not listed?

OneHZ lists the rates exposed by the system for the current panel. On the tested S25+,
the system exposes 10 Hz as the minimum even though the panel is LTPO. The app does not
invent rates the firmware does not report.

### Can I build it myself?

Yes. See [BUILDING](BUILDING.md). You need JDK 25, SDK 37.1, and build-tools 36.0.0.

### Can I use it on another Samsung or Xiaomi model?

Yes, if it has at least two refresh rates and the vendor route exists. It is untested
on other models. Report your model, build, panel rates, and diagnostics if you try.

### Why are other languages marked as AI-generated?

Because they are. The author reviewed Portuguese (Brazil). English, Spanish, German,
Russian, Simplified Chinese, and Indonesian were generated with AI and have not been
reviewed by native speakers. Corrections are welcome.

### Does Sleep force Doze? Will I miss notifications?

Sleep is optional and off by default. When enabled, it asks Android to enter Doze as soon
as the screen turns off, so network and background work wait for the maintenance windows.
Traditional calls and alarms still wake the device, but an incoming VoIP call that depends
on a background connection may not arrive until the next maintenance window. Use **Pause
for 1 hour**, the time window, or add the app to **Apps that can wake** when you
need it in real time.

### Does Sleep pause when music is playing?

By default, yes: the music guard pauses Doze while audio is playing. Turn on **Doze with
music** in the Sleep detail to keep idle even during playback. Some devices may interrupt
streaming or background audio in deep idle, so the option is off by default. The guard is
re-evaluated when playback starts or stops and when the charger is connected or removed;
you do not need to turn the screen off again.

### Does Sleep keep Doze active while charging?

By default, yes. **Doze while charging** stays on, so the charger does not pause Sleep.
Turn it off in the Sleep detail to pause Doze while the device is plugged in. The charger
state is re-evaluated when the cable is connected or removed.

### How are the Sleep numbers measured?

Everything is local. “Last 24 hours” is a rolling window: screen-off and Doze time are the
sums of the recorded spans clipped to that window. “Last rest” is the most recent
continuous screen-off period of at least 30 minutes; screen-on gaps shorter than two
minutes are merged. The battery rate is the session's level drop per hour and is shown as
`—` for sessions shorter than 15 minutes or when the level increased (charging). The
figures include the Always On Display and are measured by OneHZ, not by the system; they
are never uploaded. If the app was not running for the whole window, the totals are
prefixed with “partial”.

### How do I pause OneHZ quickly?

Use **Pause for 1 hour** on the Home card, the notification action or the launcher
shortcut (the Quick Settings tile toggles OneHZ on and off). Pausing restores the system
values and resumes on its own; **Resume now** ends it early.

### What do activation rules do?

They temporarily choose a saved profile based on low battery, heating, the charger or a
time window. They live in **Settings → Automation → Activation rules**. The low-battery
and thermal guards have hysteresis, and the active reason appears in Diagnostics and the
activity is counted in Usage.

### Can an app use a fixed rate instead of a profile?

Yes. An app assignment can follow a saved profile, pin a fixed rate or hand control back
to the system. Fixed rates ignore the video floor while that app is in the foreground.

### What does the System changes screen show?

The keys OneHZ may write, the current value and the captured original. It lives in
**Settings → System**. **Restore everything** turns control off first and restores the rate,
battery-saver and AOD brightness values. The panel report contains no installed-app list or
personal data.

### Does Usage collect per-app data?

Starting in `1.3.2`, Usage records local per-app time from the foreground
transitions the engine already receives — without polling and without `Usage Access`
(`PACKAGE_USAGE_STATS`). Everything stays on the device and is pruned after 30 days. When
continuous foreground tracking is inactive, the card marks per-app data as partial.

### Can another app control OneHZ?

Yes, through the explicit pause, resume, profile and toggle broadcasts documented in
[FEATURES](FEATURES.md#22-automation). No data is returned and no privileged operation is
exposed.
