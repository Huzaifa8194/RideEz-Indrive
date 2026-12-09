# Ride Ez user guide

Everything a driver needs to install, set up and run Ride Ez. For what the project is and why it exists, see the [main README](../README.md).

- [Install](#install)
- [First-time setup](#first-time-setup)
- [How a ride gets accepted](#how-a-ride-gets-accepted)
- [Using your phone while it watches](#using-your-phone-while-it-watches)
- [The three tabs](#the-three-tabs)
- [Test drive](#test-drive)
- [Troubleshooting](#troubleshooting)

## Install

1. Copy `RideEz.apk` to your phone and open it. Allow "Install unknown apps" when asked.
   - Or, with USB debugging on: `adb install -r RideEz.apk`
2. Every release is signed with the same key, so a new APK installs as an **update** and keeps your settings. Tap **Update**, not uninstall.

## First-time setup

Open Ride Ez. The **Before the first ride** card on the Road tab lists what's missing. Tap each row:

| Permission | Why it's needed |
|---|---|
| **Ride Ez watcher** (Accessibility → Installed apps → Ride Ez watcher → On) | Lets Ride Ez read the ride list and tap for you. |
| **Notifications** | The Start/Stop control in the notification shade, and ride alerts. |
| **Run in the background** | Stops Android from killing Ride Ez while you drive. |

> **Android 13+ and the watcher toggle is greyed out?** Long-press that row in Ride Ez. It opens App info: tap ⋮, then **Allow restricted settings**, and try again.

Then:

1. Run a **Test drive** (below) to check everything works on your phone.
2. Tap **Start watching**, then **Open InDrive** and go to the request list.

## How a ride gets accepted

```
WATCH ──ride matches──▶ tap the card ──▶ AWAIT_SHEET ──"Accept…" found──▶ offer sent
                                              │                              │
                                              └─ no Accept in 7 s ─▶ WATCH   ├─ Stop after one ride (default)
                                                 (optional Back)             └─ or 20 s cooldown, then WATCH
```

- **Reading the card:** inDrive shows the fare, then the pickup (A), then the drop-off (B). Ride Ez reads them in that order and ignores the avatar column, "Fair price", tags and comments.
- **Matching** is whole-word and ignores case. `F10`, `F-10` and `F 10` are treated as the same. `Wah` finds "Wah Cantt" and "Wah Model Town", but not "Wahdat Road". Urdu text works too.
- **Double-check (on by default):** before pressing Accept, it checks that the area is on the ride screen too. If the list moved and it tapped the wrong ride, it won't accept.
- **The same ride is never tapped twice** within 90 seconds.

## Using your phone while it watches

Android only draws an app while it is on screen. When inDrive is in the background, its ride list doesn't exist for any app to read. So Ride Ez works with **split screen** (or a **floating window** on Xiaomi):

1. Road tab → **Split screen with InDrive**, or **Split screen** in the notification. It opens inDrive and docks it.
2. Pick Instagram, YouTube or any other app for the other half.
3. Ride Ez keeps reading, scrolling (only inDrive's half) and accepting in inDrive's pane. The panel folds into a pill in inDrive's corner; tap it to unfold.

If the phone doesn't split automatically: open Recents, tap inDrive's icon at the top of its card, then **Split screen**. On Xiaomi you can pick **Floating window** instead.

If inDrive leaves the screen entirely, the notification changes to "Waiting: InDrive not on screen".

## The three tabs

### Road

The sign shows your destination. The road moves while Ride Ez is watching and stops when it isn't. When a ride matches, the sign flips over to show the fare.

- Today's counts: rides seen, matched, and offers sent
- Your recent rides
- Setup checklist
- **Open InDrive** and **Test drive** buttons

### Rules

Changes save as you make them.

| Setting | What it does |
|---|---|
| Where to | Your areas, shown as chips. Tap a chip to remove it. |
| Skip rides that mention | Places to skip, even when the area matches. |
| Rides to read | **On screen** (about 3), **Top 10** (default) or **Top 20**. While watching, Ride Ez scrolls the list down to read that many, taps a match as soon as it sees one, then scrolls back to the top and watches there for about 2.5 s before the next sweep. |
| Search in | **Pickup** (A), **Drop-off** (B) or **Both**. Passenger comments and tags like "Ride A/C" are never searched. You can also switch it from the overlay panel by tapping the mode chip. |
| Lowest fare | Skips matching rides under this fare in PKR. 0 takes any fare. |
| Open the ride / Press Accept | Turn off Press Accept to only open the ride and beep. |
| Check the area again first | The double-check described above. |
| Stop after one ride | Turns watching off after one offer is sent. |
| Go back if the ride disappears | Presses Back if no Accept button shows up. |
| Accept button text | Ride Ez presses the button whose text starts with one of these (`Accept`, `قبول`). |
| Live panel over InDrive | Shows what it's looking for, the rides it reads (MATCH / NO / SKIP / LOW / DONE) and what it's doing. Tap the top bar to fold it, START/STOP to toggle, drag to move, long-press to open Ride Ez. It reads the list even while paused, so you can check it before starting. |
| Keep the screen awake | Stops the screen from turning off while watching with inDrive open. |
| Sound and notification for each ride | A heads-up notification with sound when a ride is opened (pickup, drop-off, fare, time/distance), updated with another beep when the offer is sent. |
| Extra loud beep | Also beeps at alarm volume. |
| Check the screen | How often it checks: Fastest (120 ms), Normal (250 ms) or Saver (500 ms). |

### Log

Every ride it opened or accepted, the live log of what it's doing (shareable), and the screen recorder for tuning.

### Other controls

- A Start/Stop button in the notification.
- A **Ride Ez** quick-settings tile (edit your quick-settings tiles to add it).

## Test drive

Road tab → **Test drive** opens a fake request list inside Ride Ez:

- new requests arrive every few seconds, some going to Wah Cantt
- tapping a request opens a sheet with "Accept for PKR …"
- while this screen is open, Ride Ez treats it like inDrive

Turn watching on and you'll see the whole flow: card tapped, sheet opened, Accept pressed, offer sent. Use it to check your settings and that the accessibility service works on your phone.

## Troubleshooting

**It misses real inDrive rides.** inDrive's screen layout isn't public, so matching relies on visible text. To capture the current layout:

1. Log tab → **Record the InDrive screen in 5 s**. It switches to inDrive. Stay on the request list with rides showing.
2. Do it again on a ride's detail screen (the one with the Accept button).
3. **Share the last recording** and attach it to a [GitHub issue](../../../issues) so the matcher can be updated.

**The watcher keeps turning itself off.** Your phone's battery manager is killing it. Allow Ride Ez to run in the background, and on Xiaomi/Oppo/Vivo also enable "Autostart" and set battery saver to "No restrictions" for Ride Ez.

**It opens rides but never accepts.** Check **Accept button text** on the Rules tab matches the button label in your inDrive language, and that **Press Accept** is on.
