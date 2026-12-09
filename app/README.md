# `app` module: developer notes

How to build, test, sign and release Ride Ez. For how the code fits together, read [docs/ARCHITECTURE.md](../docs/ARCHITECTURE.md).

## Requirements

- JDK 17 or newer
- Android SDK with platform 35 and build-tools
- `local.properties` in the repo root pointing at the SDK (Android Studio creates it; it is git-ignored):

  ```properties
  sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk
  ```

## Common tasks

| Task | Command |
|---|---|
| Unit tests | `./gradlew.bat testReleaseUnitTest` |
| Debug build | `./gradlew.bat assembleDebug` |
| Release build | `./gradlew.bat assembleRelease` |
| Install on a connected phone | `adb install -r app/build/outputs/apk/release/app-release.apk` |

On macOS or Linux use `./gradlew` instead of `./gradlew.bat`.

## Signing

Release builds are signed with `keystore/rideez.keystore` when that file exists. It is **not** in the repository. Without it, release builds fall back to the standard Android debug key, which is fine for local testing but will not install over a copy signed with the release key.

To produce updates that install over existing installs:

1. Place the release keystore at `keystore/rideez.keystore`.
2. Never change it. Android refuses an update signed with a different key, and the only way out is an uninstall, which wipes the driver's rules and history.

## Releasing a new version

1. Bump `versionCode` (by 1) and `versionName` in [`build.gradle`](build.gradle).
2. Run `./gradlew.bat testReleaseUnitTest assembleRelease`.
3. Install over the previous version on a real phone and do a Test drive.
4. Rename the APK to `RideEz.apk` and attach it to a new GitHub release tagged `v<versionName>`.

## Source layout

```
src/main/
├── AndroidManifest.xml
├── assets/fonts/             Barlow, Barlow Condensed, IBM Plex Mono (OFL)
├── java/com/rideez/app/      All app code (see below)
└── res/
    ├── drawable/             Launcher and tile icons (vector)
    ├── values/               Strings and the base theme
    └── xml/accessibility_config.xml
src/test/java/com/rideez/app/
└── RideMatcherTest.java      JVM unit tests for the matcher
```

| File | What it holds |
|---|---|
| `RideWatcherService.java` | The state machine, card detection, list sweeps and tapping |
| `RideMatcher.java` | Parsing and matching rules. No Android code |
| `OverlayHud.java` | Floating panel over inDrive |
| `Notifier.java` | Notifications and the Start/Stop receiver |
| `ToggleTileService.java` | Quick-settings tile |
| `MainActivity.java` | Road / Rules / Log UI |
| `Widgets.java`, `Ui.java` | Custom views and design tokens (see [DESIGN.md](../DESIGN.md)) |
| `TestDriveActivity.java` | The request-feed simulator |
| `Prefs.java`, `Store.java` | Settings, history, log |

## Adapting to an inDrive layout change

1. On a phone, use **Log → Record the InDrive screen in 5 s** on the request list, then again on a ride's detail sheet.
2. Share the dump file to your machine. It contains each window's node tree with text, view IDs and bounds.
3. Add the new card text as a fixture in `RideMatcherTest` and make it fail.
4. Adjust `RideMatcher` (address detection, fare patterns, meta-line filtering) until it passes, then re-run the full suite.
5. If card detection itself broke (not just parsing), the node-walking code lives in `RideWatcherService.scanList` and `collectTextNodes`.

## Accessibility service config

[`res/xml/accessibility_config.xml`](src/main/res/xml/accessibility_config.xml) subscribes to window state/content changes, scrolls and window changes, and requests:

- `canRetrieveWindowContent`: read the node tree
- `canPerformGestures`: fallback taps when a node has no click action
- `flagRetrieveInteractiveWindows`: see inDrive's pane in split screen
- `flagIncludeNotImportantViews` and `flagReportViewIds`: inDrive marks some text views as unimportant for accessibility
