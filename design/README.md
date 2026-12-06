# saswatch design

The look of the iPhone app and the watch app: black, a soft glowing orange accent (`#FF7A1A`), a faint grid, and
mono "HUD" labels (JetBrains Mono) over Inter for numbers and body text.

| Folder | What's in it |
|---|---|
| [`screens/`](screens) | The approved design boards, rendered to PNG (2×). |
| [`source/`](source) | The same boards as HTML. Open any `*.dc.html` in a browser: `support.js` renders the interactive ones (tap the chart bars and range tabs). `canvas.json` lists the boards and their sizes. |
| [`watch-app/`](watch-app) | Screenshots of the real watch app on a Galaxy Watch8 Classic (438×438). |
| `icon-1024.png` | The app icon, shared by the iPhone and the watch. |

## iPhone app (design boards)

| Today (dark) | Heart rate | Sleep and stress | Today (light) |
|---|---|---|---|
| ![Today](screens/Main.png) | ![Heart rate](screens/HeartRate.png) | ![Sleep and stress](screens/SleepStress.png) | ![Today light](screens/TodayLight.png) |

| Fitness and VO2 max | Workout | Body sensors | Building blocks |
|---|---|---|---|
| ![Fitness](screens/Fitness.png) | ![Workout](screens/Workout.png) | ![Body](screens/Body.png) | ![Components](screens/Components.png) |

## Watch app (design boards)

| Now playing | Playlists | Inbox | Health | Settings |
|---|---|---|---|---|
| ![](screens/WatchNowPlaying.png) | ![](screens/WatchPlaylists.png) | ![](screens/WatchInbox.png) | ![](screens/WatchHealth.png) | ![](screens/WatchSettings.png) |

## Watch app (as built)

Swipe left and right between pages. The bezel changes the iPhone's volume on the Now playing page.

| 1 · Now playing | 2 · Inbox | 3 · Health | 4 · Workout | 5 · Measure | 6 · Settings |
|---|---|---|---|---|---|
| ![](watch-app/1-now-playing.png) | ![](watch-app/2-inbox.png) | ![](watch-app/3-health.png) | ![](watch-app/4-workout.png) | ![](watch-app/5-measure.png) | ![](watch-app/6-settings.png) |

| Playlists (from Now playing) | App list |
|---|---|
| ![](watch-app/playlists.png) | ![](watch-app/app-list-icon.png) |

## Tokens

| Token | Value | Use |
|---|---|---|
| Background | `#000000` | Every screen (OLED black) |
| Surface | `#0A0A0C`, border `#26262A` | Cards, buttons |
| Accent | `#FF7A1A` (glow `rgba(255,122,26,0.35–0.5)`) | Live values, selected state, primary button |
| Accent light | `#FF8A3D` / `#FFB27A` | Selected text, highlighted bar |
| Text | `#F4F4F5`, muted `#8A8A93` / `#A1A1AA` | Values, labels |
| Labels | JetBrains Mono, 10–15 px, letter-spacing 0.14–0.16em, uppercase | Section labels, units, captions |
| Numbers / body | Inter 400–600 | Big readings, copy |
| HUD corners | 2 px orange L-brackets on two opposite corners | Marks the "live" cards |

The code versions of these live in [`ios/Saswatch/Design/Theme.swift`](../ios/Saswatch/Design/Theme.swift) and
[`Components.swift`](../ios/Saswatch/Design/Components.swift) (iPhone), and in the watch's Compose UI
under [`app/src/main/java/dev/saswatch/ui/`](../app/src/main/java/dev/saswatch/ui).
