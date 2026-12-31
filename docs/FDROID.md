# F-Droid Distribution Guide

OneHZ ships two product flavors under the `distribution` dimension with the same package name
(`io.github.nevesz.onehz`):

| Flavor | Update checker | `INTERNET` permission | Target channels |
|---|---|---|---|
| `github` (default) | Included (opt-in, off by default) | Declared in `app/src/github/AndroidManifest.xml` | GitHub Releases, Shizu Store, F-Droid, Obtainium |
| `fdroid` | Removed at compile time (no-op stub) | **Not declared** (100% offline APK) | Official F-Droid repository |

## Why a dedicated `fdroid` flavor

- F-Droid manages app updates itself, so the `fdroid` flavor removes `UpdateChecker` (the
  GitHub API client), hides the **Updates** section in Settings, removes the GitHub Releases
  shortcut in About, and omits `android.permission.INTERNET` from the merged manifest.
- `dependenciesInfo` (`includeInApk = false`, `includeInBundle = false`) and
  `vcsInfo` (`include = false`) are disabled in `app/build.gradle.kts` to support
  **Reproducible Builds**.
- All dependencies are FOSS (`androidx.*`, `kotlinx-coroutines`, and `dev.rikka.shizuku`, MIT).
  There are no proprietary blobs, analytics, or trackers — resulting in **zero Anti-Features**.

The official F-Droid badge is used in the READMEs, linking to
<https://f-droid.org/packages/io.github.nevesz.onehz/> (see
<https://f-droid.org/docs/Badges/>).

## Reproducible Builds

F-Droid's best practice is **Reproducible Builds**: F-Droid compiles `assembleFdroidRelease`
from source on its own buildserver and verifies that the resulting unsigned APK matches
`OneHZ-<version>-fdroid.apk` published on GitHub Releases byte-for-byte. When it matches,
F-Droid keeps the upstream release signature (`AllowedAPKSigningKeys`), allowing users to
upgrade seamlessly across GitHub Releases, Shizu Store, Obtainium, and F-Droid without
uninstalling.

## `fdroiddata` recipe (`metadata/io.github.nevesz.onehz.yml`)

After publishing a release tag that includes this flavor split (with both
`OneHZ-<version>.apk` and `OneHZ-<version>-fdroid.apk` attached on GitHub Releases), fork
<https://gitlab.com/fdroid/fdroiddata>, create branch `io.github.nevesz.onehz`, and add
`metadata/io.github.nevesz.onehz.yml`:

```yaml
Categories:
  - System
License: MIT
AuthorName: neveSZ
AuthorEmail: fdroid@neves.business
WebSite: https://github.com/neveSZ/onehz
SourceCode: https://github.com/neveSZ/onehz
IssueTracker: https://github.com/neveSZ/onehz/issues
Changelog: https://github.com/neveSZ/onehz/blob/HEAD/CHANGELOG.md
Donate: https://github.com/sponsors/neveSZ

AutoName: OneHZ

RepoType: git
Repo: https://github.com/neveSZ/onehz.git
Binaries: https://github.com/neveSZ/onehz/releases/download/v%v/OneHZ-%v-fdroid.apk

Builds:
  - versionName: 1.3.6
    versionCode: 1030700
    commit: 8bb3e0ebb4e4a0128d75b0ed93a00c8feb92038d
    subdir: app
    sudo:
      - apt-get update
      - apt-get install -y openjdk-25-jdk-headless
      - update-alternatives --auto java
    gradle:
      - fdroid

AllowedAPKSigningKeys: d8e824b25f6b1d2975bd72d6895fc47f7bebc2057841f7833c25670ac204f80a

AutoUpdateMode: Version
UpdateCheckMode: Tags ^v[\d.]+$
UpdateCheckData: version.properties|versionCode=(\d+)|.|versionName=(.+)
CurrentVersion: 1.3.6
CurrentVersionCode: 1030700
```

> **Buildserver toolchain notes:**
> - This example mirrors the live fdroiddata submission. Keep only the latest version in
>   `Builds` before merge, and use the full commit hash of the release prepare commit.
> - The buildserver already provides `platforms;android-37.1` and `build-tools;36.0.0`, so no
>   `prebuild` sdkmanager step is needed. JDK 25 is installed via `sudo` (Debian OpenJDK)
>   until the buildserver image preinstalls it.
> - If you prefer F-Droid to sign with its own key instead of Reproducible Builds, remove the
>   `Binaries:` and `AllowedAPKSigningKeys:` lines above.

## Updating the metadata for a release

The block above mirrors the live `metadata/io.github.nevesz.onehz.yml` in the fdroiddata fork.
For each new stable release, after the GitHub tag is published:

1. Replace the single `Builds` entry: `versionName`, `versionCode`, and `commit` set to the
   full hash of the release preparation commit (the commit that bumps `version.properties`
   and the changelogs, not a tag or branch).
2. Set `CurrentVersion` and `CurrentVersionCode` to the same version. Keep `Repo`,
   `Binaries`, `AllowedAPKSigningKeys` and the update-check fields unchanged.
3. Push the update to the `io.github.nevesz.onehz` branch of your fork (or update the open
   merge request) and wait for the fdroiddata pipeline to pass. Reviewers ask for the MR to
   track the latest release while it is under review.

## Testing locally with `fdroidserver` (Docker)

Follow the [Submitting to F-Droid Quick Start Guide](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/):

```bash
git clone --depth=1 https://gitlab.com/<your-user>/fdroiddata.git
cd fdroiddata
git checkout -b io.github.nevesz.onehz
# Copy metadata/io.github.nevesz.onehz.yml into metadata/

docker run --rm -itu vagrant --entrypoint /bin/bash \
  -v "$PWD:/build:z" \
  registry.gitlab.com/fdroid/fdroidserver:buildserver

# Inside the container:
fdroid readmeta
fdroid lint io.github.nevesz.onehz
fdroid build -v -l io.github.nevesz.onehz
```

Once `fdroid readmeta`, `fdroid lint`, and `fdroid build` pass cleanly, push the branch to your
GitLab fork and open a Merge Request against `fdroid/fdroiddata`.
