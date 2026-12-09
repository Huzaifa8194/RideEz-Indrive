# Architecture

Ride Ez is a single-module Android app with no runtime dependencies. All the interesting work happens inside one accessibility service; everything else is controls and feedback around it.

```mermaid
flowchart TB
    subgraph Android
        AX[Accessibility framework]
        WM[Window manager]
    end

    subgraph RideEz[Ride Ez process]
        RWS[RideWatcherService<br/>state machine + sweeps]
        RM[RideMatcher<br/>pure Java]
        HUD[OverlayHud]
        N[Notifier]
        T[ToggleTileService]
        MA[MainActivity]
        TD[TestDriveActivity]
        P[(Prefs)]
        S[(Store<br/>history + log)]
    end

    AX -- window events + node tree --> RWS
    RWS -- card text lines --> RM
    RM -- Verdict --> RWS
    RWS -- click / scroll / gesture --> AX
    RWS --> HUD --> WM
    RWS --> N
    RWS --> S
    P --> RWS
    MA --> P
    T --> P
    N --> P
    TD -. fake inDrive screen .-> AX
```

## Components

| Component | Responsibility |
|---|---|
| `RideWatcherService` | Accessibility service. Receives window events, walks the node tree of inDrive's window, finds ride cards, runs the sweep, taps, and drives the accept state machine. |
| `RideMatcher` | Turns a list of on-screen text lines into a parsed card (fare, pickup, drop-off) and a verdict. Has no Android imports so it runs on the JVM in unit tests. |
| `OverlayHud` | `TYPE_ACCESSIBILITY_OVERLAY` panel drawn over inDrive: current rules, rows read with their verdicts, start/stop. Collapses to a pill. |
| `Notifier` | Foreground status notification, per-ride heads-up alerts, and the Start/Stop broadcast receiver. |
| `ToggleTileService` | Quick-settings tile mirroring the watching state. |
| `MainActivity` | Road / Rules / Log tabs and the setup checklist. Built from plain `View`s; no AppCompat or Material. |
| `TestDriveActivity` | Simulated request feed with the same text shape as inDrive, so the full flow can be exercised without real passengers. |
| `Prefs` | Typed wrapper over `SharedPreferences`. Every setting is read live, so changes apply mid-drive. |
| `Store` | In-memory event bus, ride history and rolling log, persisted to app storage. |

## The watch loop

A heartbeat runs every 600 ms and schedules a scan; accessibility events also schedule one, throttled by the **Check the screen** interval (120 / 250 / 500 ms).

Each scan:

1. Collects the interactive windows and keeps the one that belongs to inDrive (or Test drive). If none is on screen, the notification switches to "Waiting".
2. Finds ride cards: clickable containers whose text contains a fare.
3. Flattens each card into reading-order text lines and passes them to `RideMatcher.evaluate`.
4. Skips cards already tapped in the last 90 s, keyed by `RideMatcher.identity` (which ignores ticking text such as "2 min ago").
5. On the first `MATCH`, taps the card and moves to `AWAIT_SHEET`.

### Accept state machine

```mermaid
stateDiagram-v2
    [*] --> WATCH
    WATCH --> AWAIT_SHEET: matching card tapped
    AWAIT_SHEET --> COOLDOWN: Accept pressed
    AWAIT_SHEET --> WATCH: no Accept in 7 s\n(or area missing on re-check)
    COOLDOWN --> WATCH: 20 s elapsed
    COOLDOWN --> [*]: Stop after one ride
```

In `AWAIT_SHEET` the service looks for a button whose label starts with one of the configured Accept prefixes. If **Check the area again first** is on, the keyword must also appear in the sheet's text, which guards against the list shifting between the scan and the tap.

### List sweeps

Only about three cards fit on screen. With **Top 10** or **Top 20** selected, the service runs a small sweep state machine alongside the scan:

```
IDLE (pause 2.5 s at the top) → DOWN one page per step → UP to the top → IDLE
```

- It scrolls with `ACTION_SCROLL_FORWARD` / `BACKWARD` on the list node, so in split screen only inDrive's pane moves.
- It waits 450 ms after each scroll for the list to settle before reading.
- It stops going down once enough distinct rides were read, the list stops growing, or 10 pages were scrolled.
- A match anywhere during the sweep is tapped immediately; afterwards the next sweep starts from the top.

## Matching rules

`RideMatcher` mirrors how a driver reads a card:

```
[~477 m] [PKR 2,452] [Fair price] [Pickup (Area, City)] [Drop-off (Area, City)] [Ride A/C] [comment]
```

- The **first fare** found anchors the card. Fares are recognised with `PKR`, `Rs`, `₨` or `روپے`, as a prefix or a suffix.
- The **first two address-like lines after the fare** are pickup (A) and drop-off (B). Distance/time lines, IDs, tags and comments are filtered out.
- Text is normalised (lower-case, hyphens and spaces collapsed) and keywords match on **word boundaries**, so `f10` matches "F-10 Markaz" and `wah` does not match "Wahdat".
- Precedence: **exclude** list → **keyword** (in the selected field) → **minimum fare**.
- If the layout can't be parsed confidently and the mode is *Both*, it falls back to searching the whole card text.

Verdicts: `MATCH`, `NO_KEYWORD`, `EXCLUDED`, `FARE_TOO_LOW`. These are what the overlay shows as MATCH / NO / SKIP / LOW.

## Tests

`app/src/test/java/com/rideez/app/RideMatcherTest.java` covers the matcher against card text captured from the real app:

- parsing list cards and the detail sheet
- pickup / drop-off / both modes
- comments and tags never treated as addresses
- sector names with and without hyphens (`F10`, `F-10`)
- `Cantt` alone not matching "Chaklala Cantt" when the keyword is "Wah Cantt"
- whole-word matching, exclude precedence, minimum fare
- stable ride identity while time text ticks
- fare formats, Urdu keywords, unparsed-layout fallback

Run them with:

```powershell
./gradlew.bat testReleaseUnitTest
```

## Design decisions

- **Accessibility, not screen-scraping or a modified client.** The accessibility tree gives structured text and real click actions, works across screen sizes and languages, and doesn't touch the other app's package or network traffic.
- **No dependencies.** Fewer things to break on low-end phones, a ~400 KB APK, and fast cold start in the car.
- **Pure-Java matcher.** The part most likely to need changes when inDrive updates its layout is isolated and testable on a laptop in milliseconds.
- **One fixed signing key.** Drivers sideload updates; a stable key means every new APK installs over the old one and keeps their rules.
