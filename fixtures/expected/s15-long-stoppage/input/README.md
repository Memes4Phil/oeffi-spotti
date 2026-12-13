# Inputs of this scenario

All items are invented (no recorded answer is used): one lift and display texts on lines 75, 76 and 77, polled
every 20 minutes from 10:00 to 23:00 (p01 at 09:40 is the baseline with the lift only).

- Line 75: two copies of "Störung / Kein Betrieb zwischen Musterplatz und Beispielgasse", re-stamped every hour
  (start hh:00:05, end hh:59:05, the default lifetime); the later polls repeat the body and set the new times
  by patch. Each sighting spans 59 minutes, so the text stays DISRUPTION for 13 hours: no UPDATED to WORKS.
- Line 76: "Demonstration / Umleitung über Testgasse", one copy from 10:00 to 23:30. A demonstration stays
  DISRUPTION although one sighting spans 13.5 hours.
- Line 77: "Kein Halt / Haltestelle Testgasse", one copy from 10:00 to 23:59. No planned word, but one sighting
  spans 14 hours: WORKS by duration.
