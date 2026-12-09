<div align="center">

# Ride Ez

**Hands-free ride filtering for inDrive drivers.**
Watches the request feed, finds rides going where *you* want to go, and accepts them before someone else does.

![Platform](https://img.shields.io/badge/platform-Android%207.0%2B-0E6B43)
![Language](https://img.shields.io/badge/language-Java-F5B700)
![Dependencies](https://img.shields.io/badge/runtime%20deps-0-141516)
![Version](https://img.shields.io/badge/version-2.4-0E6B43)

</div>

---

## The problem

On ride-hailing apps that use an open-bid model, every nearby request lands in one shared list and the **first driver to tap Accept gets the ride**. For a driver who only wants trips toward one area (heading home at the end of a shift, or working a single corridor), that means:

- **Staring at the phone while driving**, reading every card to find the one ride that's useful.
- **Losing the ride anyway**, because by the time you've read "Wah Cantt" on a card and reached for the screen, another driver has already accepted it.
- **Taking bad trips**, because there is no built-in way to say "only show me rides to these places, above this fare".

In practice it's unsafe, tiring, and costs real money in dead-heading and missed fares.

## The solution

Ride Ez is a small Android companion app that does the reading and tapping for the driver:

1. **Reads** the ride requests the inDrive driver app shows on screen, through Android's Accessibility API.
2. **Matches** each card's pickup and drop-off against the driver's areas, skip-list and minimum fare.
3. **Acts** in under a second: opens the matching ride, checks the area again on the detail screen, and presses **Accept**.

It never modifies inDrive, never talks to inDrive's servers, and never sends data anywhere. Everything happens on the phone, using only text that is already visible on screen.

```mermaid
flowchart LR
    A[inDrive request list] -->|accessibility events| B(Ride Ez watcher)
    B --> C{RideMatcher<br/>area · skip · fare}
    C -- no --> B
    C -- match --> D[Tap ride card]
    D --> E{Area on detail screen<br/>and Accept button?}
    E -- yes --> F[Press Accept<br/>beep + notification]
    E -- no / timeout --> B
```

## Highlights

| | |
|---|---|
| **Smart matching** | Whole-word, case-insensitive, punctuation-tolerant (`F10` = `F-10` = `F 10`). `Wah` matches "Wah Cantt" but not "Wahdat Road". Urdu works. |
| **Pickup vs drop-off aware** | Parses each card the way a driver reads it (fare, then pickup A, then drop-off B) and ignores tags, comments and "Fair price" labels. |
| **Safety double-check** | Before accepting, it confirms the area appears on the ride's own screen, so a list that scrolled mid-tap can't cause a wrong accept. |
| **Fare floor and skip list** | Ignore rides below a set fare, or ones that mention places you won't go. |
| **Deep list sweeps** | Optionally scrolls through the top 10 or 20 requests, not just the ones on screen, then returns to the top. |
| **Works in split screen** | Keep inDrive docked in half the screen and use the phone normally in the other half. |
| **Glanceable in the car** | Live overlay pill over inDrive, quick-settings tile, notification controls, alarm-volume beeps. |
| **Built-in simulator** | "Test drive" mode generates a fake request feed so you can verify the whole flow without a real passenger. |
| **Tiny and offline** | ~400 KB APK, zero third-party runtime dependencies, no network permission. |

## Quick start

1. Download the latest `RideEz.apk` from [Releases](../../releases) and install it (allow "Install unknown apps"), or `adb install -r RideEz.apk`.
2. Open Ride Ez. The **Before the first ride** card walks you through three permissions: the accessibility watcher, notifications, and background running.
3. Set your areas on the **Rules** tab (default: *Wah Cantt*).
4. Run a **Test drive** to see it work end to end.
5. Tap **Start watching**, then **Open InDrive**.

The full walkthrough, every setting, and troubleshooting are in the **[User Guide](docs/USER_GUIDE.md)**.

## How it's built

```
app/src/main/java/com/rideez/app/
├── RideWatcherService.java   Accessibility service: state machine, list sweeps, tapping
├── RideMatcher.java          Pure-Java parsing and matching rules (unit-tested)
├── OverlayHud.java           Floating live panel drawn over inDrive
├── Notifier.java             Foreground notification, ride alerts, Start/Stop action
├── ToggleTileService.java    Quick-settings tile
├── MainActivity.java         Road / Rules / Log tabs
├── TestDriveActivity.java    Request-feed simulator
├── Prefs.java, Store.java    Settings and ride history
└── Ui.java, Widgets.java     Design tokens and custom views (no AppCompat / Material)
```

- **Language:** Java 11, Android SDK 35, min SDK 24 (Android 7.0)
- **Dependencies:** none at runtime; JUnit 4 for tests
- **Architecture notes:** [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
- **Design system:** [DESIGN.md](DESIGN.md)
- **Developer setup:** [app/README.md](app/README.md)

### Build from source

Requires JDK 17+ and the Android SDK.

```powershell
./gradlew.bat testReleaseUnitTest assembleRelease
```

Output: `app/build/outputs/apk/release/app-release.apk`. See [app/README.md](app/README.md) for signing and release steps.

## Privacy

- No internet permission. Nothing leaves the device.
- Ride history and logs are stored locally and only shared if you tap **Share**.
- The accessibility service only acts while inDrive (or the built-in Test drive screen) is in the foreground.

## Limitations

- inDrive's screen layout isn't a public API. A redesign of their app can break card parsing until the matcher is updated. The **Log → Record the InDrive screen** tool exists to capture a new layout quickly.
- Android doesn't render apps that aren't on screen, so inDrive has to stay visible (full screen, split screen, or a floating window).
- Some OEM battery managers (Xiaomi, Oppo, Vivo) are aggressive about killing background services and need manual whitelisting.

## Roadmap

- [ ] Per-time-of-day rule profiles (e.g. "home areas only after 9 pm")
- [ ] Map-radius matching in addition to place names
- [ ] Weekly earnings and acceptance summary on the Road tab
- [ ] Layout auto-detection to survive inDrive UI updates without a new release

## Disclaimer

Ride Ez is an independent personal project. It is **not affiliated with, endorsed by, or connected to inDrive** in any way. "inDrive" is a trademark of its respective owner. Automating interactions with a third-party app may conflict with that app's terms of service. Use it at your own discretion and responsibility, and always follow local traffic laws.

Fonts: Barlow, Barlow Condensed and IBM Plex Mono, under the SIL Open Font License.
