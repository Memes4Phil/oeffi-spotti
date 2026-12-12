# Fixtures

Recorded real responses that the Kotlin and TypeScript tests both read, so the two normalizers stay in step.

- `raw/<timestamp>/wl/`: Wiener Linien realtime API responses, one file per call, each with a `.meta.json` (request, status, response headers) and a `summary.txt` for the run.
- `raw/<timestamp>/oebb/`: ÖBB responses. These stay on the recording machine and are not part of the repository; tests that need them are skipped when the folder is missing.
- `phase0/`: small hand-made samples.

The timestamp is the local time of the recording (Europe/Vienna), for example `20261212T1657`.

## Source and licence

Datenquelle: Stadt Wien – data.wien.gv.at

The Wiener Linien files are open government data of the City of Vienna, licensed under [Creative Commons Attribution 4.0 International (CC BY 4.0)](https://creativecommons.org/licenses/by/4.0/). They are stored here unchanged as test input.

## Recording new fixtures

`node tools/record-fixtures.mjs` records a new run. It keeps at least 16 seconds between Wiener Linien calls and asks ÖBB for each method once. Run it only when nothing else on the same internet connection is calling these services.
