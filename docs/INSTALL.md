# Install and update

**English** · [Português (Brasil)](INSTALL.pt-BR.md)

OneHZ is distributed as a signed APK on GitHub Releases, ShizuStore, F-Droid and
Obtainium. It is not on Google Play, and it requires Shizuku.

## Requirements

- Samsung phone, Xiaomi/Redmi/POCO phone (HyperOS/MIUI), or a capability-confirmed
  AOSP/LineageOS ROM (experimental, untested) whose display exposes at least two refresh rates.
- Android 12 (API 31) or newer.
- Shizuku installed and running.
- The same signing key for every update.

Supported devices and the eligibility gate: [COMPATIBILITY](COMPATIBILITY.md).

## Shizuku

OneHZ was tested with the **thedjchi fork `v13.7.0-thedjchi`** (S25+ and POCO X7 Pro):
<https://github.com/thedjchi/Shizuku/tree/v13.7.0-thedjchi>

It was also tested with **Shizuku-Next `v14.0.48-next`** on the S25+:
<https://github.com/rushiranpise/Shizuku-Next/tree/v14.0.48-next>

The official [Shizuku](https://github.com/RikkaApps/Shizuku) app was not tested. Official
13.6.0 has a known UserService failure on MediaTek devices
(<https://github.com/RikkaApps/Shizuku/issues/1198>); on those devices use one of the
tested forks. Forks use a different signing key, so uninstall the current Shizuku before
installing one.

Start Shizuku through wireless debugging or root. After a reboot, Shizuku may need to be
started again; OneHZ reconnects when it becomes available and fails closed until then.

OneHZ does **not** use `AccessibilityService`. Accessibility services can interfere with
banking apps and other sensitive applications, and everything privileged goes through
Shizuku instead.

## Install

1. Install Shizuku and start it.
2. Download the APK from [ShizuStore](https://shizustore.com/apps/onehz),
   [GitHub Releases](https://github.com/neveSZ/onehz/releases), [F-Droid](https://f-droid.org/packages/io.github.nevesz.onehz/),
   or add the repository to Obtainium.
3. Open the APK and install it. Android may ask you to allow installs from that source.
4. Open OneHZ and allow the Shizuku permission.
5. Follow the setup screen: compatibility, Shizuku, optional battery/Doze/notification
   permissions.
6. Turn on the master switch.

Sleep (forced Doze) is optional, off by default, and needs no extra setup; it uses the
existing Shizuku permission.

> If you are coming from a debug build signed with a different key, uninstall it first:
> `adb uninstall io.github.nevesz.onehz`.

## Beta builds

Beta builds are published as **pre-releases** on the same releases page and use the same
package name and signing key. **1.3.7 is the current stable.**

- Stable and beta cannot be installed side by side.
- A beta `versionCode` is higher than the current stable, so you can install it over the
  stable release and keep your settings.
- The future stable release has a higher `versionCode` than the beta, so beta users can
  move back to stable by installing it over the beta.
- In the app update checker, select **stable + pre-releases** to be notified about beta
  releases. The stable channel never offers a pre-release.
- Obtainium can also track pre-releases; enable that option in the app source settings.

## ShizuStore (recommended)

[ShizuStore](https://shizustore.com/apps/onehz) lists OneHZ and downloads the APK from
the official GitHub release. The signature is the same, so updates work in place, and the
store can check for new versions. Install it from
<https://github.com/timschneeb/ShizuStore/releases/latest>.

ShizuStore is the recommended way to install and update OneHZ. GitHub Releases, F-Droid
and Obtainium remain supported alternatives.

## Automatic updates with Obtainium

[Obtainium](https://obtainium.imranr.dev/) can track OneHZ releases and notify you when a
new version is available:

1. Install Obtainium.
2. Add `https://github.com/neveSZ/onehz` as an app source.
3. Let Obtainium check for updates and install new releases.

GitHub Releases, ShizuStore and Obtainium use the same signed APK and signing key. With
[F-Droid Reproducible Builds](FDROID.md#reproducible-builds), F-Droid also keeps the same
upstream signing key when the build matches byte-for-byte, so updates work across all four
channels. The optional in-app update checker (`github` flavor only) is separate: it only
opens the GitHub release page when you enable it. ShizuStore is the recommended way to
install and receive updates; Obtainium can also track releases.

## Update

Install the new APK over the old one. Updates require the same signing key. Your
settings and profiles are kept. If Shizuku is running, the app reconnects automatically.

Starting with 1.2.1, preferences are migrated to DataStore on the first launch. The
legacy `onehz_prefs.xml` is cleared after the migration, so downgrading to 1.2.0 or
1.2.1-beta.1 later shows defaults for settings changed after the migration. Export a
backup before downgrading.

OneHZ can optionally check GitHub for a newer release when you open the app. The check
is **off by default**: enable it in **Settings → Updates**, accept the explanation, and
choose the interval (24 hours, 3 days, 7 days, or 30 days) and the channel (stable only
or stable plus pre-releases). It never runs in the background.

The in-app checker only notifies you about a release; it never downloads or installs an
APK.

## Uninstall

1. Turn off AOD brightness and use “Restore system brightness” (Samsung).
2. Uninstall the app.
3. If the AOD key remains:
   `adb shell settings delete system debug_aod_brightness`.

## Verify the APK

Every release includes a `.sha256` file next to the APK.

```powershell
Get-FileHash .\OneHZ-<version>.apk -Algorithm SHA256
apksigner verify --print-certs .\OneHZ-<version>.apk
```

The signing certificate SHA-256 is:

`D8:E8:24:B2:5F:6B:1D:29:75:BD:72:D6:89:5F:C4:7F:7B:EB:C2:05:78:41:F7:83:3C:25:67:0A:C2:04:F8:0A`

If the fingerprint does not match, do not install the APK. Only install builds from the
official GitHub Releases page, ShizuStore, F-Droid, or Obtainium tracking this
repository.

## Recovery commands

Reset Samsung refresh-rate keys to the system default:

```powershell
adb shell settings put secure refresh_rate_mode 2
adb shell settings delete system peak_refresh_rate
adb shell settings delete system min_refresh_rate
```

Inspect the HyperOS keys (Xiaomi/Redmi/POCO):

```powershell
adb shell settings get secure miui_refresh_rate
adb shell settings get secure user_refresh_rate
```

Reset AOSP/LineageOS `Settings.System` refresh-rate keys:

```powershell
adb shell settings delete system peak_refresh_rate
adb shell settings delete system min_refresh_rate
```

OneHZ snapshots and restores these keys on release; the commands above are only for
manual recovery after the app was killed or uninstalled at an unusual moment.

Other questions are answered in the [FAQ](FAQ.md).
