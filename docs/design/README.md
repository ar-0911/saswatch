# Design

saswatch is dark, with a glowing orange accent and a HUD feel: monospaced numerals, small caps labels, thin panels with corner brackets, and a faint grid. The same tokens are used on the iPhone and the watch.

| Token | Value | Use |
|---|---|---|
| Background | `#000000` | Everything (OLED black) |
| Panel | `#0A0A0C`, 1 px border `#1E1E22` | Cards |
| Orange | `#FF7A1A` | Primary accent, active state, charts |
| Orange hi | `#FFB27A` | Highlighted numbers |
| Orange text | `#FFA866` | Warnings and hints |
| Text | `#F4F4F5` | Main text |
| Muted | `#8A8A93` | Labels, secondary text |
| Fonts | Inter (text), JetBrains Mono (labels, numbers) | iOS uses SF + SF Mono; the watch uses the system sans + monospace |

Each screen has a PNG preview (2×) and its HTML source. The HTML opens in any browser. Interactive parts, like the chart range buttons, only work in the design tool, so the PNGs are the reference.

## iPhone app (390 × 844 pt)

| | | |
|---|---|---|
| ![Today](iphone/01-today-dark.png)<br>**Today**: recovery, sleep, strain, live heart rate | ![Heart rate](iphone/02-heart-rate.png)<br>**Heart rate**: day / week / month ranges | ![Sleep and stress](iphone/03-sleep-stress.png)<br>**Sleep & stress**: stages, score, stress timeline |
| ![Today light](iphone/04-today-light.png)<br>**Today (light mode)** | ![Fitness](iphone/05-fitness.png)<br>**Fitness**: VO2 max, zones, training load | ![Workout](iphone/06-workout.png)<br>**Workout**: route, pace, heart rate |
| ![Body](iphone/07-body.png)<br>**Body**: overnight HRV, SpO2, skin temp, EDA, body composition | ![Components](iphone/00-components.png)<br>**Building blocks**: panels, pills, stat cells, buttons | |

## Watch app (round, 450 px Galaxy Watch8 Classic 46 mm)

| | | |
|---|---|---|
| ![Now playing](watch/01-now-playing.png)<br>**Now playing**: progress ring, bezel volume | ![Playlists](watch/02-playlists.png)<br>**Playlists** from Spotify, via the iPhone app | ![Inbox](watch/03-inbox.png)<br>**Inbox**: recent iPhone notifications |
| ![Health](watch/04-health.png)<br>**Health**: heart rate ring, HRV, steps, skin temp | ![Settings](watch/05-settings.png)<br>**Settings**: link status, toggles, apps, log | |

The built watch app adds two pages that follow the same style: **Workout** (Run/Walk/Ride/Hike grid, then live time, HR, distance and pace) and **Measure** (SpO2 and body composition, with progress and fix-it hints).

### The built watch app (screenshots from the real watch)

| | | | |
|---|---|---|---|
| ![Now playing](watch-app/1-now-playing.png)<br>Now playing | ![Inbox](watch-app/2-inbox.png)<br>Inbox | ![Health](watch-app/3-health.png)<br>Health | ![Playlists](watch-app/playlists.png)<br>Playlists |
| ![Workout](watch-app/4-workout.png)<br>Workout | ![Measure](watch-app/5-measure.png)<br>Measure | ![Settings](watch-app/6-settings.png)<br>Settings | |

## App icon

<img src="../../ios/Saswatch/Assets.xcassets/AppIcon.appiconset/icon-1024.png" width="160" alt="saswatch icon">

A glowing orange ring with a pulse line, used on both the iPhone and the watch. The watch version is a crop of the same image (`app/src/main/res/mipmap-*/ic_launcher.png`).
