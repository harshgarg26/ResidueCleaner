# Residue Cleaner

Rootless Android app (no Shizuku, no ADB) that finds leftover folders of uninstalled apps
by package-name prefix (default `com.company.app`), lets you browse their files, and delete them.

## Build (Windows)
1. Install Android Studio. Open the `ResidueCleaner` folder and let Gradle sync
   (accept any "update plugin" prompt if shown).
2. Build > Build APK(s), or press Run with your phone connected (USB debugging on).
3. Install the APK, open the app.

## First run
1. Tap **Storage access** and allow "All files access" (Android 11+). Allow the storage
   permission popup on Android 10.
2. Edit the prefix field if needed, tap **Scan**.
3. Tick items and tap **Delete selected**. Long-press an item to browse inside it
   (tap a folder to open, "Up" to go back, long-press an entry to delete just that).

Only top-level items whose name starts with your prefix are listed. "Only leftovers of
uninstalled apps" (on by default) hides folders whose package is still installed.

## What is searched
- Storage root (`/sdcard/com.company.app...`)
- `Android/media`
- `Android/data` and `Android/obb` (see limits below)

## Rootless limits (Android decides this, not the app)
| Android | Storage root + Android/media | Android/data, Android/obb |
|---|---|---|
| 10 | Works (legacy storage) | Works |
| 11-12 | Works with All files access | Often works because the app targets API 29 (legacy mode). If the scan reports "no access", try the **Android/data** / **Android/obb** buttons (system folder picker) |
| 13+ | Works with All files access | Normally blocked for every non-root, non-ADB app. The scan tells you when it is skipped |

On Android 13+ the leftovers that are reachable (storage root, Android/media) are still cleaned.
Android also removes `Android/data/<package>` itself when an app is uninstalled, so most
leftovers live in the storage root and `Android/media`.

Targeting API 29 is deliberate (see `app/build.gradle`). The app is meant for sideloading,
not the Play Store.

## Safety
- Deletion is permanent (no recycle bin).
- Folders of apps that are still installed are labelled INSTALLED and trigger an extra warning.
