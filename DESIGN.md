# Ride Ez: design notes

How the visual identity was chosen: concept, art direction, signature moment and motion,
applied to a native Android app that is used on a dashboard mount, mostly at night.

## Brief
- **Subject:** a personal tool for one InDrive driver in Pakistan who only wants rides going to one area (default: Wah Cantt).
- **Job:** while InDrive is open, take rides to that area without the driver watching the list.
- **Use context:** phone on a dashboard mount, often at night, glanced at for under a second, used one-handed.

## Concepts considered
| # | Territory | Idea | Anchor | Orig | Fit | Feas | Port. |
|---|---|---|---|---|---|---|---|
| 1 | Place: the road itself | **Highway sign + moving tarmac.** The destination sits on a green direction sign. The road below it moves while the app is watching and stops when it isn't. | Wah Cantt is a destination on the N-5 (GT Road), and drivers read green NHA signs all day | 4 | 5 | 5 | 2 |
| 2 | The profession's material | Taxi meter: a seven-segment counter of rides seen | Meters are the driver's tool | 3 | 3 | 4 | 4 |
| 3 | Metaphor | Radar sweep that finds the ride | — | 2 | 3 | 5 | 5 (generic) |

**Pick: 1.** It is literally what the driver looks for (a place name on a sign), and the moving road reads as on/off at a glance.

## Concept card
```
Idea:        Your destination on a road sign; the road moves while Ride Ez is hunting.
Metaphor:    GT Road signage: green sign, white condensed caps, yellow lane paint on tarmac.
Signature:   On a match the sign flips over (rotationX) to show the matched ride and fare,
             and the floating bubble over InDrive flashes lane-yellow.
Emotion:     Calm and certain. Engine idling, not alarms.
Motion verb: Roll like tarmac: steady linear travel that eases to a stop and eases back up.
Screenshot:  Dark tarmac, a big green "WAH CANTT" sign, yellow dashes streaming under it.
```

## System
- **Palette**
  - tarmac (ground) `#141516`
  - asphalt (surface) `#1E2022`
  - kerb (line) `#2D3033`
  - paint (ink) `#F2F2EE`
  - dust (muted) `#8C9196`
  - sign (brand) `#0E6B43`
  - lane (accent) `#F5B700`
  - brake (danger) `#E5484D`
- **Type:** Barlow Condensed SemiBold/Bold for display and the sign (Barlow is drawn from highway signage, so it's an honest fit). Barlow Regular/Medium for body text, 16 sp at 1.45 leading. IBM Plex Mono only for the log.
- **Shape:** the sign gets 14 dp corners and a 3 dp inset white border, like a real sign. Controls are 14 dp rounded. No glass, no gradients.
- **Grid:** a 20 dp side gutter and an 8 dp rhythm. Sections alternate between full bleed (the road) and inset blocks.
- **Motion:** decelerate eases. 180 ms for small things, 420 ms for the sign flip, 600 ms for road speed changes. Tab content slides 24 dp sideways. The road scrolls at 1 lane-dash per 600 ms while watching, eases to a stop when off, and is static under reduced motion (animator duration scale 0).
- **Idle state:** the road moves while watching. That is the concept staying alive at rest, not decoration.

## Genericness test
- A generic model would build a Material dashboard with cards and an on/off Switch. Changed: the main control is the sign plus the road, and the toggle is a full-width "ignition" bar.
- A generic model would put mono on every label. Changed: mono only appears in the raw log.
