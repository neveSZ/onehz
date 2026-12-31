# Backlog

OneHZ is a personal project. Items here are intentions, not commitments.

## Unlikely

These are documented as known limitations rather than promises.

### Support for other models

- OneHZ supports Samsung and Xiaomi/Redmi/POCO devices, plus an experimental
  capability-confirmed AOSP/LineageOS route (untested on physical hardware), with at least
  two refresh rates.
- LTPO is no longer required.
- Other models still need real-device validation; PRs with fixtures and testing are
  welcome.

### AOD brightness on Xiaomi

- Xiaomi controls AOD brightness in its own AOD process/light sensor
  (`aod_brightness_level` is a factory feature, not a Settings key).
- There is no tested Settings/Shizuku route, so the row is shown disabled with an
  explanation outside Samsung.

### Equal brightness at 30 Hz

- On the tested POCO X7 Pro, 30 Hz is dimmer at the panel level even though system
  brightness, framebuffer, and backlight are identical to 60/120 Hz.
- The vendor dimming/gamma routes reachable through Shizuku do not change it, and the
  root-only routes are out of scope.
- OneHZ keeps 30 Hz available and warns in the profile editor instead of faking a
  compensation by dimming the other rates.

## Non-goals

- Root-only features.
- AccessibilityService automation.
- Ads, analytics, or accounts.
- Paid features or a paywall.
- Automatic APK installation.
- Bundling Shizuku or other third-party apps.

## Ideas

- Thermal activation rule (`PowerManager.OnThermalStatusChangedListener`, event-driven, no
  polling) to switch to a cooler/economy profile when the device heats up. **Implemented in
  1.3.7.**
- Automation Intent helper in Settings → Automation to copy ready-to-use broadcast actions and
  extras (including custom `profileId` values) for Tasker/MacroDroid.
- Optional low-brightness activation rule (secondary, off by default, with hysteresis) to
  mitigate OLED flicker or low-Hz panel dimming at night.
- Optional Quick Settings tile (`TileService` with a native `showDialog` picker) to switch the
  active profile without opening the app.
- Global game rule (`ApplicationInfo.category == CATEGORY_GAME`) to apply a chosen profile or
  yield control to the system across all games without adding them one by one.
- Side-by-side profile comparison.
- Sleep: compare percent-per-hour in Doze with screen-off time without Doze.
- More granular per-app rules (for example per-orientation).
- Additional translations.

To propose something, open a feature request. Explain the problem and the device you can
test on.
