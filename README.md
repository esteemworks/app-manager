<p align="center">
  <img src="art/readme-banner-1920.png" alt="EsteemWorks for Android TV: four tiles in Ember" width="100%">
</p>

# EsteemWorks for Android TV

Installs the EsteemWorks apps on an Android TV, like Andito and Laterna, and keeps them up to date, from the family's
catalog on GitHub. One app on the TV, and the others come from here. Made with AI.

| Get it | How |
| --- | --- |
| The APK | `EsteemWorks-<version>.apk` from the [releases](../../releases/latest): from a USB stick, a phone or `adb install` |
| From Andito or Laterna | About, "Get EsteemWorks" |

**State:** 0.1.0, tried on a Chromecast with Google TV (Android 14). Needs Android 9 or later.

| Part | Where |
| --- | --- |
| Rules | `STANDARD.md` of EsteemWorks.Kit: section 10 (apps for Android TV, "The family on the TV") and section 11 (the family catalog) |
| Look | `tv/STYLESHEET.md` of the kit; the design in Claude Design, "EsteemWorks App-Manager für TV" |
| Talks to | GitHub only: the catalog on `esteemworks.github.io/catalog/` and the APKs from the apps' releases. Nothing about the user ([PRIVACY.md](PRIVACY.md)) |
| Catalog | The builder and its format in [`catalog/`](catalog/README.md); it runs in the website's repository |

## What it does

- **Apps:** what of the family is on this device, and what could be. Each app has a page with Install, Update, Open,
  Uninstall, What's new and Source code
- **States:** up to date, update ready, from another source (signed with another key: Reinstall), under an old id
  (installs the new one beside it, then offers to remove the old one), not for this device
- **Checks:** every download against its SHA-256, its package name and its signing certificate before Android sees
  it ([SECURITY.md](SECURITY.md))
- **Updates:** every 6 hours with a network, and after a restart, the apps it installed itself, without a question on Android 12 and later; installed while the TV rests (screen off), never into the app in use, and at once while the manager is open.
  Itself last. Switchable under Settings
- **Device:** tags of section 11 from what the device reports (Android TV, Google TV, Fire TV, car, phone, tablet);
  settable by hand
- **Family contract:** the apps open it on their own page with `io.github.esteemworks.action.APP` and the extra
  `io.github.esteemworks.extra.APP` (the catalog id)

## Code

| File | What |
| --- | --- |
| `Catalog.kt` | Reads `android.json`, keeps the last good copy; debug builds fall back to `app/src/debug/assets/catalog-sample.json` |
| `Device.kt` | The device's tags and the build and file that fit it |
| `Installed.kt` | What is on the device, per app: state, installed version, whether updates can be silent |
| `Installer.kt` | Download, checks, Android's installer session, removal, reinstall |
| `CheckJob.kt` | The check for updates every 6 hours, and `Planner`, which plans it after a restart and an update |
| `AppsActivity.kt`, `Ui.kt` | The screen, the sheets and the drawing |

## Build

```
gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Kotlin and the platform's own views, no libraries, like Andito: TVs with 1.4 to 1.8 GB of memory.

## Release

1. Once: `tools\new-release-key.ps1 -Secrets` makes the key (password in Windows' Credential Manager, the file in the
   private OneDrive) and fills the repository's secrets. Its certificate's SHA-256 goes into
   `.github/workflows/release.yml` (`CERT_SHA256`) and into Andito's `Updates.kt` (`MANAGER_CERT`)
2. Raise `versionCode` and `versionName` in `app/build.gradle.kts`, write the section in `CHANGELOG.md`
3. Tag `v<versionName>` and push the tag: the workflow builds, checks the signature and publishes the release with
   `esteemworks-app.json`, which puts the manager into the catalog once the repository is public

## Made with AI

EsteemWorks for Android TV was written with Claude (Anthropic) under the author's direction, review and testing on
real TVs. The app itself contains no AI and sends no data to AI services.

<p align="center"><sub>An app of</sub><br>
  <a href="https://esteemworks.github.io/"><picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://esteemworks.github.io/assets/img/esteemworks-wordmark-ember-dark.svg">
    <img src="https://esteemworks.github.io/assets/img/esteemworks-wordmark-ember-light.svg" alt="EsteemWorks" height="28">
  </picture></a>
</p>
