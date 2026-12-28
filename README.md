# REHIT Rider

A free Android trainer app for exercise bikes with the FTDI USB control board, as found in some CAROL bikes. It
connects to the bike directly over USB: no account and no subscription. All data stays on the tablet, and internet is
only needed for the optional real-road rides (videos and maps).

![Riding a filmed Alpine road](docs/screenshots/road-ride.jpg)

| | |
|---|---|
| ![Home](docs/screenshots/home.png) | ![Real road route](docs/screenshots/road-route.jpg) |
| ![Workout](docs/screenshots/workout.png) | ![Ride summary](docs/screenshots/summary.png) |
| ![Riders leaderboard](docs/screenshots/leaderboard.png) | ![Progress](docs/screenshots/progress.png) |

<sub>The riders shown are made up. Road video: Fred Van Gestel, CC BY-NC-SA 4.0. Map: © OpenStreetMap contributors. See [Credits](#credits).</sub>

## Features

- **Real roads:** ride five filmed routes, where the video follows your speed and the bike follows the hills ([details](#real-roads))
- **29 workouts** based on published research, plus a builder for your own
- **Adaptive REHIT:**
  - Each rider's sprint load starts at the research standard: 7.5% of body mass, or 5% for riders aged 60+.
  - After every ride it adapts to your cadence at the end of each sprint.
- **ERG mode:** interval targets are set as a percentage of your FTP, and the bike adjusts resistance to hold the watts whatever your cadence.
- **Several riders:** "Who's riding?" at launch, with separate profiles, history and progress.
- **Guest riding:** anyone can ride without creating a profile; guest rides stay out of the leaderboard and syncing.
- **Virtual distance and speed** from your power, using the same road-physics model as indoor cycling apps.
- **Simple difficulty control:** 0–20, one step per tap, with the bike following behind.
- **Workouts named by what they do:** for example "Fat burn · 30 min" or "Heart & VO₂max · 40 min", with the protocol name (Norwegian 4×4, Tabata and so on) shown as a subtitle.
- **Riders leaderboard:** a 1,000-point score that is fair across ages and body sizes. It combines fitness for your age, consistency, sprint power per kg, and improvement.
- **Live ride screen:**
  - power, cadence, heart rate (from the bike's hand grips or any Bluetooth strap) and resistance
  - voice coaching and auto-pause
- **Personalised calories** from measured work, heart rate and your profile (age, weight, height, sex).
- **Progress:** FTP, estimated VO₂max, fitness and fatigue trend, weekly active minutes, best efforts and personal records.
- **Phone sync:** each rider's rides go to their own phone's Google Fit / Samsung Health.
- **Starts with the tablet**, as its home app.
- **Your data:** backup and restore, CSV export, and TCX export for Strava or Garmin.

## Real roads

Ride a real road filmed from the handlebars. How hard you pedal sets your speed, your speed drives the video, and the
bike gets heavier or lighter with the slope.

| Route | Where | Distance | Climbing | Parts you can ride on their own |
|---|---|---|---|---|
| Bürgerholz gravel | Hannover, Germany | 21 km | 40 m | Short ride (7 km), first half (10 km) |
| Châtillon to Menée | Drôme, French Alps | 17 km | 270 m | Whole route only |
| Benther Berg gravel | Hannover, Germany | 26 km | 195 m | The hills (12 km) |
| Deister and Nienstedter Pass | Hannover, Germany | 60 km | 645 m | First climb (5 km), both climbs (27 km) |
| Col de Pennes | Drôme, French Alps | 46 km | 1,210 m | First climb (11 km), second climb (14 km) |

- **Downloaded when you want them.** Videos aren't part of the app. Pick a part of a route and only that part is fetched (about 1–11 GB) from the filmer's own site. Downloads carry on where they stopped, and you can delete them any time.
- **On the tablet or an SD card.** With a card in the tablet, new videos go there unless you choose otherwise. Any card format Android accepts works. Taking the card out mid-ride only stops the picture; the ride carries on.
- **Virtual gears**, automatic or with the − / + buttons, so steep climbs stay rideable.
- **Hill feel:** choose how much of each slope you feel in the pedals (30–100%).
- **Someone to race:** the rider who filmed the route, your own best time, or another rider on the same bike.
- **Real map and elevation profile** with your place and your rival's. The small map follows you as you ride; tap it to see the whole route. On the route page you can open it full screen, drag and zoom.
- **Stop any time** and continue from the same spot another day.

Speed comes from power, your weight, slope, rolling resistance and air drag, with momentum, so you can coast downhill.
On descents the app holds you to a sensible speed for the road.

## Workouts

| Workout | Time | What it is | Research |
|---|---|---|---|
| **REHIT 2×20** | 10 min | Two 20-s all-out sprints. Twice a week is enough. | Metcalfe 2012; Vollaard 2017; Hutchinson 2026 meta-analysis (93 trials, +8% VO₂max); Thomas 2020; Cuddy 2019 (CAROL trial: +12% VO₂max, lower blood pressure) |
| REHIT starter 2×10, build 2×15 | 9–10 min | Two-week on-ramp before 2×20 | Nalçakan 2018 (2×20 beats 2×10); Metcalfe protocols |
| REHIT 3×20 | 10 min | Three sprints | Gillen 2016 |
| Micro-sprints 6×6 | 13 min | Gentle 6-s bursts, good for older riders | Adamson 2019 |
| Sprint intervals 4×30 | 22 min | Classic Wingate sprints (advanced) | Vollaard & Metcalfe 2017 |
| Tabata 20/10 | 15 min | 8 × (20 s very hard / 10 s easy) | Tabata 1996 |
| Norwegian 4×4 | 40 min | 4 × 4 min at 85–95% max HR | Helgerud 2007; Stensvold 2020 |
| Seiler 4×8 | 53 min | 4 × 8 min just above threshold | Seiler 2013; Wen 2019 |
| VO₂max 5×3 | 42 min | 5 × 3 min at 115% FTP | Wen 2019 |
| 10×1 minute | 29 min | 10 × 1 min at ~90% max HR | Little 2010 |
| 60/30 intervals | 43 min | 2 × 8 × (60 s hard / 30 s easy) | Millet 2003; Rønnestad 2015; Almquist 2020 |
| Rønnestad 30/15 | 50 min | 3 × 13 × (30 s / 15 s) | Rønnestad 2015 |
| 40/20 microbursts | 40 min | 2 × 10 × (40 s / 20 s) | Coaching practice |
| Over-unders 3×9 | 52 min | Alternating 95% and 108% FTP | Coaching practice |
| Pyramid | 41 min | 1-2-3-4-3-2-1 min efforts | Mixed-interval HIIT |
| Sweet spot 3×10 | 49 min | 3 × 10 min at 90% FTP | Coggan and Allen |
| Threshold 2×20 | 60 min | 2 × 20 min at 97% FTP | Coggan |
| Rolling hills | 30 min | Climbs and descents at steady cadence | — |
| Low-cadence tempo 4×6 | 48 min | Big-gear strength-endurance | Kristoffersen 2014 |
| Zone 2 · 30, 45 or 60 min | 30–60 min | Easy aerobic base | Seiler 2010; Storoschuk 2025 |
| Steady 30 | 30 min | Moderate and steady | ACSM |
| Recovery spin | 20 min | Very easy | — |
| **Ramp FTP test** | ~20 min | +20 W/min until you can't go on (+10 W/min for riders under 60 kg or aged 60+) | FTP ≈ 75% of best 1-min power; ACSM VO₂ equation |
| 20-minute FTP test | 45 min | Classic test: FTP = 95% of 20-min power (92% for recreational riders) | Borszcz 2019 |
| Free ride, power hold (ERG) | open | Ride your own way | — |

## Install

1. Download `rehit-rider-*.apk` from [Releases](../../releases) and install it on the bike's tablet.
2. Plug in the bike's USB cable, open **REHIT Rider**, and allow USB access (tick "Use by default").
3. Optionally set it as the home app (Android asks when you press Home), so it starts with the tablet.

Tablets locked by a kiosk app (for example MobiLock) may block installs. A factory reset removes the kiosk.

## Phone sync (optional)

1. Install `rehit-rider-sync-*.apk` on your Android phone. It needs Health Connect.
2. On the tablet: **Settings → Sync to my phone → Link a phone**, then enter the code in the phone app. Both devices must be on the same Wi-Fi.

Each phone only receives the rides of the rider it was linked to.

## Build

Open `ride/` in Android Studio, or run `gradle assembleRelease`. It needs JDK 17, SDK 36 and Gradle 8.12.1.

Run the tests with `gradle :app:testDebugUnitTest`. Set `ROAD_LIVE=1` to also check that the route files are still online.

## Credits

The real-road videos and GPS tracks are the work of the people who filmed them, who share them for free. This project
doesn't host or bundle them: the app downloads them from the original sites, and shows the filmer's name on every route.

- **Fred Van Gestel**, [cycling.vangestel.online](https://cycling.vangestel.online): *Col de Pennes* and *Col de Menée, part 1*. Licensed [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/). The road video in the screenshots above is his, with the app's display on top; those screenshots are shared under the same licence.
- **meisterlampe0082**, [meisterlampe0082.ebeling-hoppe.de](https://meisterlampe0082.ebeling-hoppe.de): *Bürgerholz*, *Benther Berg* and *Deister* routes. All rights stay with the author.

Maps are © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), from data under the Open Database License. The app loads only the map squares on screen and keeps them on the tablet, following the [tile usage policy](https://operations.osmfoundation.org/policies/tiles/).

If you filmed one of these routes and want it changed or removed, please open an issue.

Built with [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) (MIT) and AndroidX, Jetpack Compose and Media3 (Apache 2.0).

## Disclaimer

Provided as is, without warranty of any kind. Use at your own risk. This is not medical advice: check with a doctor
before hard exercise and stop if you feel unwell.

Not affiliated with or endorsed by CAROL Bike or Integrated Health Partners Limited. CAROL is a trademark of its owner.
