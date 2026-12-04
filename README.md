# EsteemWorks for Android TV

Finds, installs and updates the apps of the EsteemWorks family on an Android TV, from the family's catalog on
GitHub. One app on the TV, and the others come from here.

**State:** 0.1.0, being built. Private until the author decides otherwise.

| Part | Where |
| --- | --- |
| Rules | `STANDARD.md` of EsteemWorks.Kit: section 10 (apps for Android TV, "The family on the TV") and section 11 (the family catalog) |
| Look | `tv/STYLESHEET.md` of the kit; the design in Claude Design, "EsteemWorks App-Manager für TV" |
| Talks to | GitHub only: the catalog on `esteemworks.github.io/catalog/` and the APKs from the apps' releases. Nothing about the user |

## Build

```
gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

Kotlin and the platform's own views, no libraries, like TV Home: TVs with 1.4 to 1.8 GB of memory.
