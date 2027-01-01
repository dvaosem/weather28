<img src="docs/store/icon.png" width="96" alt="Weather28 icon">

# Weather28

Weather app for Slovakia: four forecast sources, rain radar, SHMÚ warnings, widget. No ads, no account. English, Slovak.

Made by [dvaosem](https://dvaosem.com).

**Download:** https://github.com/dvaosem/weather28/releases/latest/download/weather28.apk (Android 8 or newer)

**Page with pictures and steps:** https://dvaosem.com/weather28-app/ (English and Slovak)

**Web version:** https://dvaosem.com/weather28.html

<p>
<img src="docs/store/1_now.png" width="19%" alt="Current weather and the next hours">
<img src="docs/store/2_forecast.png" width="19%" alt="10-day forecast">
<img src="docs/store/3_details.png" width="19%" alt="Details of the day, dark theme">
<img src="docs/store/4_charts.png" width="19%" alt="Hourly and daily charts">
<img src="docs/store/5_settings.png" width="19%" alt="Settings with themes and data sources">
</p>

## Good to know

- **Made mainly for Slovakia.** The forecast works for any place in the world, but official warnings (SHMÚ)
  and ski resorts are only for Slovakia.
- So far it is tested on one phone (Samsung Galaxy S26), reports from others are welcome in Issues.
- The app shows web content, so keep *Android System WebView* or Chrome up to date, mainly on Android 8 and 9.

## Features

- **Today & tomorrow at a glance** – temperature, feels-like, humidity, rain, UV, wind, sunrise/sunset
- **Four data sources** – Open-Meteo, MET Norway, ECMWF, or **Best of** (median of all three, majority-vote weather icon)
- **Source accuracy tracking** – compares yesterday's forecast of each source with what really happened
- **24-hour and 10-day forecast** with charts, minute-by-minute rain banner when rain is coming
- **Rain radar** (RainViewer) with a Windy fallback
- **Short text forecast** generated locally from the data (no AI service, no backend)
- **Favourite places**, share card as an image, dark/light theme, card order and show/hide

### Android extras

- **Home-screen widget** from 1×1 up: today + tomorrow, uses the same data source as the app,
  dark / light / transparent styles with adjustable opacity and "liquid glass" intensity,
  rain note on tall widgets ("Dážď o 15:00")
- **Morning summary** notification at an exact time you choose
- **Weather alerts** – official SHMÚ warnings for your district (via MeteoAlarm),
  plus forecast-based alerts for thunderstorms, strong gusts, heavy rain and heavy snow
- **In-app updates** – the app checks this repository's releases and installs new builds

<p align="center">
  <img src="docs/screenshots/widget.png" width="620" alt="Widget in different sizes and styles">
</p>

## Install and updates

1. Download [weather28.apk](https://github.com/dvaosem/weather28/releases/latest/download/weather28.apk).
2. Open it on your phone and allow installing apps from your browser when asked.
3. Later updates: **Settings → App → Updates** inside the app.

Releases are built by GitHub Actions and signed with a private key – see [Security](#security).

### Obtainium

[Obtainium](https://github.com/ImranR98/Obtainium) installs and updates apps straight from GitHub.
[Add Weather28 to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/dvaosem/weather28),
or choose *Add App* in it and enter `https://github.com/dvaosem/weather28`.

## Build it yourself

No Android Studio needed – every push to `main` is built by
[GitHub Actions](.github/workflows/build-apk.yml), which uploads the APK as an artifact and publishes
it as release `build-<run number>`.

Locally (JDK 17):

```bash
./gradlew assembleRelease
# → app/build/outputs/apk/release/app-release.apk (signed with the public local key)
```

## How it's built

| Part | Where |
|---|---|
| App UI (HTML/CSS/JS, one file) | [`app/src/main/assets/weather28.html`](app/src/main/assets/weather28.html) – loaded in a WebView |
| Bridge between web UI and Android | [`ui/MainActivity.kt`](app/src/main/java/com/dvaosem/weather28/ui/MainActivity.kt) (`AndroidBridge`) |
| In-app updates | [`ui/UpdateManager.kt`](app/src/main/java/com/dvaosem/weather28/ui/UpdateManager.kt) |
| Widget data (same sources as the app) | [`widget/WeatherFetcher.kt`](app/src/main/java/com/dvaosem/weather28/widget/WeatherFetcher.kt) |
| Widget drawing (bitmaps with the app fonts) | [`widget/WidgetRenderer.kt`](app/src/main/java/com/dvaosem/weather28/widget/WidgetRenderer.kt), [`widget/WeatherWidget.kt`](app/src/main/java/com/dvaosem/weather28/widget/WeatherWidget.kt) |
| Notifications | [`widget/WeatherAlertWorker.kt`](app/src/main/java/com/dvaosem/weather28/widget/WeatherAlertWorker.kt), [`widget/AlertScheduler.kt`](app/src/main/java/com/dvaosem/weather28/widget/AlertScheduler.kt) |

Most weather data comes directly from the public APIs below. MET Norway asks apps not to call it directly, so
that one goes through a small cache on dvaosem.com, with the coordinates rounded to about 1 km. The same server
provides the ski resort data, the author's weather station (optional, off by default) and the skins. Settings stay on the device
(localStorage / SharedPreferences).

## Data & credits

- Weather data: [Open-Meteo](https://open-meteo.com) (CC BY 4.0), including ECMWF IFS forecasts
- Weather data: [MET Norway / api.met.no](https://api.met.no) (CC BY 4.0)
- Official warnings: [SHMÚ](https://www.shmu.sk) via [MeteoAlarm](https://meteoalarm.org)
- Radar: [RainViewer](https://www.rainviewer.com), fallback map by [Windy](https://www.windy.com)
- Maps: [Leaflet](https://leafletjs.com), basemaps © [CARTO](https://carto.com/attributions),
  map data © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors
- Place names: [Nominatim](https://nominatim.org) / OpenStreetMap (ODbL)
- Fonts: [Bebas Neue](https://fonts.google.com/specimen/Bebas+Neue) and [Inter](https://rsms.me/inter/),
  SIL Open Font License 1.1 – see [`licenses/`](licenses/)

## Security

- Releases from 1.0.118 on are signed with a private key that is not in this repo. Certificate SHA-256:
  `076db3d12838cf973f6677e74497d1883f792d9dde516bfb0b4f243091e791b6`
- Older releases used the public key `app/debug.keystore`. A signing lineage lets them update to the
  private key. Android 9 and newer then refuse updates signed with the old key. Android 8 does not
  support this and still accepts the old key, so there install Weather28 only from this repository.
- `app/debug.keystore` is now only for local builds.
- The CARTO key in the HTML is a public client-side basemap key.
- Found a problem? Open an issue or write to the address on [dvaosem.com](https://dvaosem.com).

## License

Code: [MIT](LICENSE) © [dvaosem](https://dvaosem.com).
Fonts and data keep their own licenses listed above.
