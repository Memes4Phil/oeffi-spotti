# Öffi-Spotti

A personal disruption radar for public transport in Vienna: an Android app that watches the official sources itself, and a small website that shows the same picture.

This is work in progress. The repository holds the app, with its list of current disruptions and a feed of what changed, and the website, which shows the same list and feed in the browser.

## What it does

- Polls the disruption messages of Wiener Linien and ÖBB and folds the many copies of one event into one entry.
- Shows the current disruptions, planned works and lift outages, and a feed of new, changed and ended entries, kept on the phone as a local history.
- Sends no notifications for now: disruption alerts are switched off by default.
- Says so when a source gives no data, instead of looking "all clear".
- Has no server of its own. The phone polls by itself. For the website, a small GitHub Actions job records the Wiener Linien answers about every 5 minutes on the `data` branch, and the browser asks ÖBB itself; ÖBB content stays in that browser.

## How it behaves towards the operators

This is a single-user client, built to be a polite one.

- Wiener Linien realtime API: at least 15 seconds between any two requests, counted across endpoints.
- ÖBB: at most one request per minute per method.
- Longer pauses after errors and refusals, and no automatic retries.
- The snapshot job for the website sends at most one request to Wiener Linien per run, none when the previous run started or the last recorded request was less than 4 minutes earlier, and backs off after failures (10, 20, 40, then 60 minutes).
- The website never calls Wiener Linien itself. It asks ÖBB at most once a minute, only while it is open and visible, counted across all its tabs.
- Every request from the app and the tools carries the User-Agent `OeffiSpotti/<version> (+https://github.com/Memes4Phil/oeffi-spotti)`. The website runs in a browser and therefore sends the browser's own User-Agent.

If you operate one of these services and see a problem with this client, please open an issue in this repository.

## Data sources

- Datenquelle: Stadt Wien – data.wien.gv.at (Wiener Linien realtime data, CC BY 4.0).
- ÖBB messages come from ÖBB (fahrplan.oebb.at) and are shown with ÖBB named as the source. ÖBB content is not stored in this repository.

## Layout

- `android/`: the app (Kotlin, Jetpack Compose).
- `web/`: the website (Vite, TypeScript), deployed to GitHub Pages.
- `tools/`: scripts: the fixture recorder, the reference reducer (`tools/golden/`) and the snapshot job (`tools/snapshot/`). The golden files, the snapshot job and the website use the very same reducer files; the app's Kotlin core is the independent second implementation, checked against the same golden files.
- `fixtures/`: recorded Wiener Linien responses, hand-written inputs and the expected results used by the tests.
- `art/`: the text art of the app; `node tools/build-art.mjs` packs it into the app's assets.

## Building

- App: in `android/`, run `./gradlew assembleDebug testDebugUnitTest`. Needs JDK 17 and the Android SDK with platform 37.
- Site: in `web/`, run `npm ci`, `npm test` and `npm run build`. `npm run dev-data` writes a local snapshot from recorded answers, without any request.
- Golden files: `node tools/golden/check.mjs` from the repository root.

## The `data` branch

The snapshot workflow (`.github/workflows/snapshot.yml`) writes `wl/window.json` on the orphan branch `data`: the Wiener Linien answers of the last 24 to 48 hours as a delivery log, items unchanged. The website reads it from there and computes board and feed in the browser. Its commit history is the archive and grows by an estimated 5 to 15 MB a month; to keep it out of a clone of `main`:

```
git config remote.origin.fetch "+refs/heads/main:refs/remotes/origin/main"
```

Not affiliated with Wiener Linien, ÖBB or the City of Vienna.
