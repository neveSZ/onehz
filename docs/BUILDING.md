# Building OneHZ

## Requirements

| Tool | Version |
|---|---|
| JDK | **25** (the Gradle daemon toolchain is set to 25) |
| Android SDK platform | **37.1** |
| Build tools | **36.0.0** |
| Gradle | wrapper included (9.9.4) |

The project uses AGP 9.5.3, Kotlin 2.4.21, Compose, and `compileSdk` 37.1 / `targetSdk` 37.
`minSdk` is 31.

## Android SDK

Install the required packages with `sdkmanager`:

```powershell
sdkmanager "platforms;android-37.1" "build-tools;36.0.0" "platform-tools"
```

Create `local.properties` with your SDK path (never commit it):

```properties
sdk.dir=C\:\\Users\\you\\AppData\\Local\\Android\\Sdk
```

## Build and test

The app has two `distribution` product flavors:

- `github` (default): includes the opt-in GitHub update checker and `INTERNET` permission.
- `fdroid`: removes the update checker and `INTERNET` permission for F-Droid distribution.

```powershell
.\gradlew.bat testGithubDebugUnitTest testFdroidDebugUnitTest
.\gradlew.bat lintGithubDebug lintFdroidDebug
.\gradlew.bat assembleGithubDebug assembleFdroidDebug
```

Debug APKs are written to `app/build/outputs/apk/<flavor>/debug/`.

Release builds, with R8 and resource shrinking:

```powershell
.\gradlew.bat assembleGithubRelease assembleFdroidRelease
```

Release APKs are written to `app/build/outputs/apk/github/release/` and
`app/build/outputs/apk/fdroid/release/`. See [FDROID](FDROID.md) for F-Droid submission and
reproducible builds.

## Signing

The keystore and its password **must stay outside the repository**. The build looks for
signing values in this order:

1. environment variables;
2. `keystore.properties` in the repository root;
3. `%USERPROFILE%\keys\onehz\keystore.properties`.

Environment variables:

```text
ONEHZ_KEYSTORE_FILE
ONEHZ_KEYSTORE_PASSWORD
ONEHZ_KEY_ALIAS
ONEHZ_KEY_PASSWORD
```

A properties file looks like:

```properties
storeFile=onehz-release.jks
storePassword=...
keyAlias=onehz
keyPassword=...
```

`storeFile` may be absolute or relative to the properties file. See
[keystore.properties.example](../keystore.properties.example).

> Never commit `keystore.properties`, `*.jks`, or `*.keystore`. They are ignored by Git.

## Versioning

`version.properties` is the single source of truth:

```properties
versionName=1.3.0
versionCode=1030100
```

The release workflow checks that the tag (`v1.3.0`) matches `versionName`. The
full versionCode scheme is documented in [RELEASING](RELEASING.md#versioning).

## R8

Release builds use R8 full mode by default, plus resource shrinking. The rules in
`app/proguard-rules.pro` keep AIDL stubs, the UserService, Shizuku, and Binder plumbing.
Do not remove these keeps without testing a full release build on a device.

The current APK is about **4 MB**. `mapping.txt` is generated under
`app/build/outputs/mapping/<flavor>Release/`; keep it for crash deobfuscation and do not commit
it.

## Baseline Profile

Release builds consume a Baseline Profile from
`app/src/<flavor>Release/generated/baselineProfiles/baseline-prof.txt` (`githubRelease` and
`fdroidRelease`). Regenerate it on a device after changing startup code; see
[BASELINE_PROFILE](BASELINE_PROFILE.md).

## In-app release notes assets

The `generateReleaseNotes` Gradle task is wired to each release variant and copies
`fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt` into the generated
`assets/release-notes/<tag>.txt` files (`en`, `pt-BR`, `es`, `de`, `ru`, `zh-CN`, `id`).
Missing locale files fall back to the English changelog; if the English file is missing, the
in-app release notes stay hidden. The task follows `version.properties`, so the packaged
notes always match the current version code.

## Troubleshooting

- **Unsupported class file / JDK error:** install JDK 25 and check
  `gradle/gradle-daemon-jvm.properties`.
- **`platform android-37.1 not found`:** install the SDK platform above.
- **Release APK unsigned:** no signing values were found. Check the properties/env
  variables.
- **`INSTALL_FAILED_UPDATE_INCOMPATIBLE`:** the installed APK uses a different signing
  key. Uninstall it first.
- **Shizuku service keeps restarting:** increment `API_REVISION` in `ShizukuGateway`
  after changing the AIDL interface.
- **Build cache weirdness:** run `.\gradlew.bat clean` and rebuild.
