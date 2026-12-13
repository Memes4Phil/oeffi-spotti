# Inputs of this scenario

All items are invented (no recorded answer is used): one lift and display texts on lines 70, 72 and 73, all
without a control-centre message. In p03 the source edits every text: the copies keep their names and start,
the text changes, so each edited text has a new part key.

- Line 70: two copies of "Fahrtbehinderung / Rettungseinsatz" become "Fahrtbehinderung / Rettungseinsatz /
  Betrieb ab Musterplatz". Same line and cause, and the old text became absent in this very poll: the new
  text joins the incident by L2. One UPDATED (effect SIGNIFICANT_DELAYS to REDUCED_SERVICE), no NEW, no ENDED;
  the old part ends silently in p04.
- Line 72: "Fahrtbehinderung / Falschparker" gets a third line "Unregelmäßige Intervalle". Same cause, no
  material change: the edit is silent.
- Line 73: "Fahrtbehinderung / Falschparker" becomes "Fahrtbehinderung / Verkehrsunfall". Another cause: the new
  text founds its own incident (NEW in p03) and the old one ends after its second absence (ENDED in p04).
- p05: unchanged.
- p06 at 11:00, after a blind gap of 58 minutes (a catch-up poll): the line 72 text is gone and another text of
  the same cause, "Falschparker / Betrieb ab Teststraße" (one copy from 10:50), is listed. The old text was
  last seen longer ago than the gap split (30 minutes), so it left at some time during the gap, not in this
  poll: the new text founds its own incident (NEW, catch-up) and the old one ends after its second absence
  (ENDED in p07, catch-up, ended between 10:02 and 11:00). Lines 70 and 73 are unchanged.
