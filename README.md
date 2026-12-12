# Öffi-Spotti

A personal disruption radar for public transport in Vienna: an Android app that watches the official sources itself, and a small website that shows the same picture.

This is work in progress. The repository currently holds the first proof stage: a minimal app that polls and notifies, and a browser test page.

## What it does

- Polls the disruption messages of Wiener Linien and ÖBB and raises a local notification for new ones.
- Says so when a source gives no data, instead of looking "all clear".
- Currently runs without a backend: the phone does the polling and the website is static.

## How it behaves towards the operators

This is a single-user client, built to be a polite one.

- Wiener Linien realtime API: at least 15 seconds between any two requests, counted across endpoints.
- ÖBB: at most one request per minute per method.
- Longer pauses after errors and refusals, and no automatic retries.
- Every request from the app and the tools carries the User-Agent `OeffiSpotti/<version> (+https://github.com/Memes4Phil/oeffi-spotti)`. The test page runs in a browser and therefore sends the browser's own User-Agent.

If you operate one of these services and see a problem with this client, please open an issue in this repository.

## Data sources

- Datenquelle: Stadt Wien – data.wien.gv.at (Wiener Linien realtime data, CC BY 4.0).
- ÖBB messages come from ÖBB (fahrplan.oebb.at) and are shown with ÖBB named as the source. ÖBB content is not stored in this repository.

## Layout

- `android/`: the app (Kotlin, Jetpack Compose).
- `web/`: the website (Vite, TypeScript), deployed to GitHub Pages.
- `tools/`: scripts, for example the fixture recorder.
- `fixtures/`: recorded Wiener Linien responses used by the tests.

## Building

- App: in `android/`, run `./gradlew assembleDebug testDebugUnitTest`. Needs JDK 17 and the Android SDK with platform 37.
- Site: in `web/`, run `npm ci`, `npm test` and `npm run build`.

Not affiliated with Wiener Linien, ÖBB or the City of Vienna.
