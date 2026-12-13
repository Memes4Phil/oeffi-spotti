# Inputs of this scenario

All items are invented (no recorded answer is used): one lift and three control-centre messages, each a root
already "resolved" (end 09:21) with one active follow-up, on lines 67, 68 and 69.

- p01: the lift only (baseline).
- p02: all three roots (resolved) with their active follow-ups. Three NEW.
- Line 67 (I20261213-1301): the follow-up is missing from p03 while the resolved root stays listed, and is back
  in p04. A member that was live is merely absent: the message is held over, nothing is written. In p05 the
  follow-up is listed "resolved": now every member that was live is listed and resolved, ENDED by SOURCE_STATUS.
- Line 68 (I20261213-1302): the follow-up is missing from p03 and p04 while the resolved root stays listed.
  The second absence ends the message by absence (ABSENT_2), not by source status at the first.
- Line 69 (I20261213-1303): in p03 root and follow-up are both listed "resolved": ENDED by SOURCE_STATUS at once.
- p06: the lift only; the resolved items leave the list.
