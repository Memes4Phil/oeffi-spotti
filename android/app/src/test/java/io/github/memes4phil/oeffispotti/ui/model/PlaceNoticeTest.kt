package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.departures.place.Refusal
import io.github.memes4phil.oeffispotti.departures.place.Where
import io.github.memes4phil.oeffispotti.ui.HERE
import io.github.memes4phil.oeffispotti.ui.inBoth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Every state of the position has a sentence, and a button where something helps. */
class PlaceNoticeTest {
    private val known = Where.Known(HERE, 0)

    private fun notice(where: Where?, refusal: Refusal = Refusal.NONE, explain: Boolean = false, nearby: Int? = 0) = PlaceNotice.of(where, refusal, explain, nearby)

    private fun check(n: PlaceNotice?, title: Pair<String, String>, button: Pair<String, String>?, action: PlaceAction?) {
        assertNotNull(n)
        assertEquals(title, n!!.title.inBoth())
        assertEquals(button, n.button?.inBoth())
        assertEquals(action, n.action)
    }

    @Test
    fun notAskedYet() {
        val n = notice(Where.NoAccess)
        check(n, "Sieh, was in deiner Nähe abfährt" to "See what leaves near you", "Standort erlauben" to "Allow location", PlaceAction.ASK)
        assertEquals(
            "Dafür braucht die App deinen Standort. Die genaue Position bleibt auf diesem Telefon; Wiener Linien und ÖBB sehen nur, bei welcher Station du bist." to
                "The app needs your location for this. The exact position stays on this phone; Wiener Linien and ÖBB only see which station you are near.",
            n!!.text!!.inBoth(),
        )
    }

    @Test
    fun deniedOnceCanBeAskedAgain() {
        val title = "Standort nicht erlaubt" to "Location is not allowed"
        val button = "Nochmals fragen" to "Ask again"
        check(notice(Where.NoAccess, Refusal.ONCE), title, button, PlaceAction.ASK)
        // Refused in an earlier run of the app: Android wants it explained.
        check(notice(Where.NoAccess, explain = true), title, button, PlaceAction.ASK)
    }

    @Test
    fun deniedForGoodLeadsToTheSettings() = check(
        notice(Where.NoAccess, Refusal.FOR_GOOD), "Standort für diese App gesperrt" to "Location is blocked for this app",
        "App-Einstellungen öffnen" to "Open app settings", PlaceAction.APP_SETTINGS,
    )

    @Test
    fun onlyApproximate() {
        val title = "Nur der ungefähre Standort ist erlaubt" to "Only the approximate location is allowed"
        val n = notice(Where.Approximate)
        check(n, title, "Genauen Standort erlauben" to "Allow precise location", PlaceAction.ASK)
        assertEquals(
            "Er umfasst ein rund 1,7 km breites Gebiet, zu ungenau, um die Stationen um dich zu reihen. Deine Linien und die Suche gehen trotzdem." to
                "It covers an area about 1.7 km wide, too rough to sort the stations around you. Your lines and the search still work.",
            n!!.text!!.inBoth(),
        )
        check(notice(Where.Approximate, Refusal.ONCE), title, "Genauen Standort erlauben" to "Allow precise location", PlaceAction.ASK)
        check(notice(Where.Approximate, Refusal.FOR_GOOD), title, "App-Einstellungen öffnen" to "Open app settings", PlaceAction.APP_SETTINGS)
    }

    @Test
    fun switchedOff() = check(
        notice(Where.SwitchedOff), "Standort ist auf diesem Telefon ausgeschaltet" to "Location is switched off on this phone",
        "Standorteinstellungen öffnen" to "Open location settings", PlaceAction.LOCATION_SETTINGS,
    )

    @Test
    fun searching() {
        val title = "Suche deine Position …" to "Looking for your position…"
        for (n in listOf(notice(null), notice(Where.Searching(long = false)))) {
            check(n, title, null, null)
            assertNull(n!!.text)
        }
        val long = notice(Where.Searching(long = true))
        check(long, title, null, null)
        assertEquals("In Gebäuden kann das etwas länger dauern." to "Indoors this can take a little longer.", long!!.text!!.inBoth())
    }

    @Test
    fun noStationNear() {
        check(notice(known, nearby = 0), "Keine Station im Umkreis von 1 km" to "No station within 1 km", "Station suchen" to "Search for a station", PlaceAction.SEARCH)
        check(notice(known, nearby = null), "Lade die Stationen …" to "Loading the stations…", null, null)
        assertNull(notice(known, nearby = 3))
    }

    /** A refusal of before does not matter once the position is known. */
    @Test
    fun everyStateButTheGoodOneSaysSomething() {
        val all = listOf(null, Where.NoAccess, Where.Approximate, Where.SwitchedOff, Where.Searching(false), Where.Searching(true))
        for (w in all) for (r in Refusal.entries) for (e in listOf(true, false)) assertNotNull("$w $r $e", notice(w, r, e, nearby = 5))
        for (r in Refusal.entries) assertNull(notice(known, r, true, nearby = 5))
    }
}
