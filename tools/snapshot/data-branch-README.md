# Öffi-Spotti: the `data` branch

This branch holds the Wiener Linien snapshot of [Öffi-Spotti](https://github.com/Memes4Phil/oeffi-spotti), a personal disruption radar for public transport in Vienna. It is written by the snapshot workflow (`.github/workflows/snapshot.yml` on `main`), about every 5 minutes. **Do not edit it by hand.**

## What is here

- `wl/window.json`: a rolling delivery log of the last 24 to 48 hours. Each recorded poll of the Wiener Linien `trafficInfoList` service is kept as the list of items that appeared, changed or are gone, and every item is stored exactly as delivered. The format is described in the repository (`tools/snapshot/log.mjs`).
- Auszug aus trafficInfoList, Einträge unverändert.
- The commit history of this branch is the archive: every commit is one recorded poll or one daily roll of the window.

The website of the project reads `wl/window.json` from this branch and computes its board and feed in the browser with the same reference reducer as the golden files.

## Source and licence

Datenquelle: Stadt Wien – data.wien.gv.at

The Wiener Linien data are open government data of the City of Vienna, licensed under [Creative Commons Attribution 4.0 International (CC BY 4.0)](https://creativecommons.org/licenses/by/4.0/). The items are stored unchanged; the window keeps only a selection of polls.

## Nothing from ÖBB

Nothing from ÖBB is ever here. ÖBB messages are fetched only by the browser that shows them and are stored only in that browser.

## Cloning `main` without this history

The data history grows by an estimated 5 to 15 MB a month. To keep it out of a clone of `main`:

```
git config remote.origin.fetch "+refs/heads/main:refs/remotes/origin/main"
```
