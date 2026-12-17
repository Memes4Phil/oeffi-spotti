# Fixtures

Recorded real responses, hand-written inputs and the expected output of the incident rules. The Kotlin tests and the reference reducer in `tools/golden/` read the same files, so the two implementations stay in step.

## Layout

```
raw/<timestamp>/wl/                   recorded Wiener Linien answers, stored unchanged (tracked)
raw/20261212T1657/wl/                 PC recording, one file per call, each with a .meta.json and a summary.txt
raw/20261212T2123-phone/wl/           the 11 trafficInfoList answers the phone recorded on 2026-12-12, 21:23 to 22:14
raw/20261216T2255/wl/                 departures (monitor) of 8 stations in one answer, and the three station lists
raw/20261216T2255/city/               109 train stations, an excerpt of the City of Vienna's stop layer
raw/<timestamp>/oebb/                 recorded ÖBB answers (git-ignored, see below)
synthetic/him/*.json                  hand-written HimSearch-shaped answers (tracked)
expected/<scenario>/scenario.json     the sequence of polls of one scenario
expected/<scenario>/input/            bodies made for this scenario, each described in input/README.md
expected/<scenario>/incidents.json    all incidents at the end
expected/<scenario>/events.json       feed events in order
expected/<scenario>/log.json          raw change rows: poll, source, rawId, change
expected/<scenario>/health.json       outcome and reason token per poll; source state at the end
expected/<scenario>/board.json        board sections, rows, station groups and line chips at the end
expected/oebb/<scenario>/             the same for scenarios that read a real ÖBB answer (git-ignored)
phase0/                               small hand-made samples of phase 0
```

The timestamp of a recording is the local time (Europe/Vienna), for example `20261212T1657`.

### Scenarios

`scenario.json` describes what the transport delivered, not what the parser should make of it, so the classification of each answer is tested too. Each poll is exactly one of:

- `status` + `body`: an answer, healthy or not. `body` is a path relative to the scenario folder, or `"@same"` for the previous body of that source (with its patches). A status other than 200 is refused as `http_<status>`.
- `error`: no answer (the token, for example `SocketTimeoutException`).
- `skip`: nothing was sent (`gate`, or `cancelled` for a cancelled call).

`patch` builds variations without new files: `removeItems` (names), `addItemsFrom` (body, names; replaces an item of the same name in place, else appends), `setField` (name, dotted path, value). Items are found by `name` in Wiener Linien answers and by `hid` in HimSearch answers. A patched or hand-made step carries `"synthetic"` with the reason. A poll may set its own `maxNum` for HimSearch.

Scenarios on the recordings: `pc-1657` (one poll), `phone-11` (the 11 phone answers as 11 polls), `phone-11-failed-polls` (a failed, a refused and a skipped poll before each), `evening-20261212` (every Wiener Linien poll of the evening from the phone's evidence log; bodies that were not recorded are rebuilt by patches whose result matches the logged byte count), `gap-1657-2123` (the 16:57 answer, then the phone after a gap of four and a half hours). Small sequences on recorded items in an invented order: `s1-reopen-message`, `s2-lift-flap`, `s3-follow-up`, `s4-missed`, `s5-category-guard`, `s7-gap-split`, `s7-gap-split-same-start`, `s8-line31-order`, `su2-headline`, `su2-headline-alone`. On invented Wiener Linien items (no recorded answer): `s9-reopen-link` (a part that reopens and a new part of the same event in one poll), `s10-end-and-start` (end times, stated start when parts leave, a held-over message), `s11-lines-and-links` (L1G in one poll, a display cause word, a learned line name), `s12-summer-time` (clock times in texts in summer time), `s13-followup-flap` (a live follow-up missing from one or two answers while its resolved root stays listed), `s14-edited-text` (the source edits a display text; after a blind gap a new text of the same cause is a new incident), `s15-long-stoppage` (a long stoppage with copies re-stamped every hour, a long demonstration, a long notice), `s16-multiline-message` (a control-centre message whose root names several lines and whose follow-ups name one line each: the message keeps the union of the lines and the display texts of every line join it; a follow-up missing from one answer keeps its line, from two it leaves). On synthetic ÖBB input: `him-catalog`, `him-vanish-return`, `him-capped-empty`, `him-period-started`, `him-adhoc-comp`.

## The ÖBB rule

ÖBB content is not licensed for republishing. No tracked file contains text from a real ÖBB answer or anything computed from one: no ids, no dates, no hashes.

- Real ÖBB answers stay in `raw/<timestamp>/oebb/` on the recording machine. Any folder named `oebb` is git-ignored at any depth.
- Scenarios that read a real ÖBB answer live in `expected/oebb/<scenario>/`, together with their expected files. They run only where those answers exist and are reported as skipped elsewhere.
- Tracked ÖBB coverage is `synthetic/him/`: answers written by hand in the HimSearch shape with invented wording, message ids from `HIM_FREETEXT_9000001` and station ids from `9900001`. This folder is deliberately not called `oebb`.
- A tracked file under `fixtures/` (outside the ignored folders) must never contain `HIM_FREETEXT_` followed by a number below 9000000, or the host name of the ÖBB timetable server.

## Regenerating and checking the expected files

The expected files are written by the reference reducer, a set of plain Node modules without dependencies (Node 24):

```
node tools/golden/check.mjs                 re-run every scenario and compare byte for byte (exit code 1 on any difference)
node tools/golden/generate.mjs              dry run: print the counts per scenario
node tools/golden/generate.mjs --write      rewrite the expected files of every scenario
node tools/golden/generate.mjs --write s8   only scenarios whose name contains "s8"
```

Run them from the project root. Write only on purpose, after a rule change, and review the result as a diff. Both `check` and `generate` also replay each scenario from its log and verify that the result is the same, and that steps without an answer (error, skip, refused) wrote no log row and changed no incident.

The same reducer files are used beyond the golden tools: the snapshot job (`tools/snapshot/`) reads Wiener Linien answers with `readWl`, and the website bundles `engine.mjs`, `board.mjs` and `model-json.mjs` (the projection into this JSON model, moved out of `scenario.mjs`). The site's tests (`cd web; npm test`) reproduce every expected file through those very files and fold each scenario through the delivery log of the job, so the website can never ship a reducer that disagrees with these files. The Kotlin core of the app is the independent second implementation.

`.gitattributes` keeps every file under `fixtures/` byte for byte as written (`-text`), also on a Windows checkout.

What the snapshot job records goes to the `data` branch (`wl/window.json`), never into `fixtures/`.

Format of the expected files: UTF-8, LF line ends, two-space indent, a final line end, keys in model order, nulls written, instants as ISO-8601 with milliseconds and the Vienna offset, strings escaped as `JSON.stringify` does.

## Source and licence

Datenquelle: Stadt Wien – data.wien.gv.at

The Wiener Linien files are open government data of the City of Vienna, licensed under [Creative Commons Attribution 4.0 International (CC BY 4.0)](https://creativecommons.org/licenses/by/4.0/). They are stored here unchanged as test input; the expected files contain their texts.

## Recording new fixtures

`node tools/record-fixtures.mjs` records a new run. It keeps at least 16 seconds between Wiener Linien calls and asks ÖBB for each method once. Run it only when nothing else on the same internet connection is calling these services.
