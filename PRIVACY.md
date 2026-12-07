# Privacy

EsteemWorks has no server of its own, no account, no telemetry, no crash reporting and no ads. Everything it stores
stays on the device. It talks to GitHub only, and sends nothing about you.

## Connections

| Host | When | What it is for |
| --- | --- | --- |
| `esteemworks.github.io` | When the app opens, when you choose "Check for updates", and every 6 hours in the background (on an unmetered network) | The family's catalog, `catalog/android.json`: which apps exist and where their files are |
| `github.com` and GitHub's download host `objects.githubusercontent.com` | When you install or update an app, and in the background for automatic updates (on by default, switchable under Settings) | The app's APK and its banner from the app's release |

Only the requests themselves are sent, with the app's name and version as the user agent. GitHub sees your network's
address, as with any visit. No identifier, no cookie, no list of your apps.

## What EsteemWorks reads

| What | Why |
| --- | --- |
| Which of the family's apps are installed, their versions and signing certificates | To show what is on the device, what can be updated, and whether a copy came from another source (`QUERY_ALL_PACKAGES`). Other apps are looked at only as far as Android needs to answer that |
| What kind of device this is (Android TV, Google TV, Fire TV, phone, tablet, car) | To offer only builds that fit. You can set it by hand under Settings |

## What stays on the device

The settings (automatic updates, pre-releases, the kind of device), the time of the last check and the last catalog,
in the app's private storage. Downloads are deleted once Android has installed them. Uninstalling EsteemWorks deletes
all of it; the apps it installed stay.

## AI

EsteemWorks was written with Claude (Anthropic) under the author's direction. The app itself contains no AI and sends
nothing to an AI service.

## Contact

Questions about privacy: open an issue in this repository, or report privately as in [SECURITY.md](SECURITY.md).
