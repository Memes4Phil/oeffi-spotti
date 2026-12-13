# Inputs of this scenario

All items are invented (no recorded answer is used): one lift and two control-centre messages whose root names
several lines and whose follow-ups name one line each, on tram lines 2, 5, 12 and 43, 44.

- p01: the lift only (baseline).
- p02 (19:37): root I20261213-1601 "2, 5, 12: Falschparker" (lines 2, 5, 12, created 19:36) and root
  I20261213-1602 "43, 44: Rettungseinsatz" (lines 43, 44). Two NEW.
- p03 (19:50): the follow-ups, all created 19:49: I20261213-1601-F01 (line 2), -F02 (line 5), -F03 (line 12);
  I20261213-1602-F01 (line 43), -F02 (line 44). The roots stay active. The lines of a message are the union over
  its live members, so both incidents keep all their lines: UPDATED for the new head (TEXT, FOLLOW_UP), not LINES.
- p04 (19:56): display texts "Fahrtbehinderung\nFalschparker" for lines 2 (two copies), 5 and 12, start 19:55.
  All three join the message I20261213-1601 by L1: no NEW. The root I20261213-1602 is listed "resolved" and
  its line-43 follow-up is missing for the first time: it is held over with its line, the lines stay 43, 44.
- p05: the line-43 follow-up is back. Nothing is written.
- p06: the line-43 follow-up is missing again (first absence again): held over, nothing is written.
- p07: missing a second time: no live member names line 43 any more, UPDATED LINES (43, 44 to 44).
