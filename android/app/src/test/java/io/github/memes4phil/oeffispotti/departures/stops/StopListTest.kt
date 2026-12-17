package io.github.memes4phil.oeffispotti.departures.stops

import io.github.memes4phil.oeffispotti.departures.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parsing, limits and ranking on small lists; [StopAssetsTest] does the same with the shipped files. */
class StopListTest {
    private val here = GeoPoint(48.2, 16.37)

    /** A station this many metres north of [here]. */
    private fun north(diva: Int, metres: Int, name: String = "Station $diva") = "$diva;${here.lat + metres / 111_195.0};${here.lon};$name"

    private fun stations(vararg lines: String) = StopList.parse(lines.joinToString("\n"), "")

    private fun named(vararg names: String) = stations(*names.mapIndexed { i, name -> "${i + 1};48.2;16.37;$name" }.toTypedArray())

    private fun StopList.found(text: String) = search(text).map { it.name }

    @Test
    fun nearIsSortedAndKeepsToDistanceAndLimit() {
        val list = stations(north(1, 900), north(2, 100), north(3, 1001), north(4, 1000), north(5, 500))
        assertEquals(listOf(2 to 100, 5 to 500, 1 to 900, 4 to 1000), list.near(here).map { it.place.diva to it.metres })
        assertEquals(listOf(2, 5), list.near(here, withinM = 899).map { it.place.diva })
        assertEquals(listOf(2, 5), list.near(here, limit = 2).map { it.place.diva })
        assertTrue(list.near(here, limit = 0).isEmpty())
        assertTrue(list.near(here, limit = -1).isEmpty())
        assertTrue(list.near(here, withinM = 99).isEmpty())
    }

    @Test
    fun theDistanceIsThatToTheNearestPlatform() {
        val list = stations(
            // 1100 m away, its second platform 400 steps (445 m) nearer.
            north(1, 1100) + ";11 100 0,12 -400 0,13",
            north(2, 700) + ";21 10 0",
            // Platforms, but none with a known place: the station's own point counts.
            north(3, 690) + ";31,32",
            north(4, 680) + ";",
            // The station itself is here, all its platforms are not.
            north(5, 0) + ";51 900 0",
            north(6, 1600) + ";61 -400 0",
        )
        assertEquals(listOf(1 to 655, 4 to 680, 3 to 690, 2 to 711), list.near(here).map { it.place.diva to it.metres })
        assertEquals(listOf(1), list.near(here, withinM = 655).map { it.place.diva })
        assertTrue(list.near(here, withinM = 654).isEmpty())
        assertEquals(6, list.near(here, withinM = Int.MAX_VALUE).size)
        assertEquals(listOf(2, 1, 0, 0), listOf(1, 2, 3, 4).map { list.byDiva(it)!!.platforms.size })
    }

    @Test
    fun aPlatformNumberLeadsToItsStation() {
        val list = stations(north(1, 0) + ";11 1 0,12 1 0,13", north(2, 0) + ";21")
        assertEquals(listOf(1, 1, 1, 2, null, null), listOf(11, 12, 13, 21, 1, 0).map { list.byStopId(it)?.diva })
        // Two platforms at one place are one place to board at.
        assertEquals(1, list.byDiva(1)!!.platforms.size)
    }

    @Test
    fun damagedPlatformsAreLeftOut() {
        val list = stations("1;48.2;16.37;Good;x,, ,11 1,12 a b,13 1 2 3,14 99999999999 1,-,15 1 2,16;", "2;48.2;16.37;Also good;;;")
        assertEquals(listOf("Good", "Also good"), list.stops.map { it.name })
        assertEquals(listOf(null, null, null, null, 1, 1), (11..16).map { list.byStopId(it)?.diva })
        assertEquals(listOf(1, 0), list.stops.map { it.platforms.size })
    }

    @Test
    fun nearestTrainKeepsToTheDistance() {
        val trains = "${here.lat + 1500 / 111_195.0};${here.lon};Far\n${here.lat - 700 / 111_195.0};${here.lon};Close"
        val list = StopList.parse("", trains)
        assertEquals("Close" to 700, list.nearestTrain(here)?.let { it.place.name to it.metres })
        assertEquals("Close", list.nearestTrain(here, withinM = 700)?.place?.name)
        assertNull(list.nearestTrain(here, withinM = 699))
    }

    @Test
    fun anUnknownPositionGivesNothing() {
        val list = StopList.parse(north(1, 0), "${here.lat};${here.lon};Station")
        for (at in listOf(GeoPoint(Double.NaN, 16.37), GeoPoint(48.2, Double.NaN), GeoPoint(Double.POSITIVE_INFINITY, 16.37))) {
            assertTrue(list.near(at).isEmpty())
            assertNull(list.nearestTrain(at))
        }
    }

    @Test
    fun damagedLinesAreLeftOut() {
        val list = StopList.parse(
            listOf(
                "", "   ", ";;;", "60200001", "60200002;48.2;16.37", "60200003;48.2;16.37;", "60200004;48.2;16.37;  ",
                "x;48.2;16.37;No number", "99999999999;48.2;16.37;Number too long", "60200005;;16.37;No latitude",
                "60200006;NaN;16.37;Not a position", "60200007;48.2;Infinity;Not a position", "60200008;91;16.37;Not on earth",
                "60200009;48.2;16.37;Good", "60200009;48.3;16.37;Same number again", "60200010;48.2;16.37;Also good;;",
                "�\u0000;", "60200011;48.2;16.37;...",
            ).joinToString("\r\n"),
            "\n;;\n48.2;16.37\n48.2;16.37;\n48.2;NaN;Not a position\n48.2;16.37;Good train\r\n",
        )
        assertEquals(listOf("Good", "Also good", "..."), list.stops.map { it.name })
        assertEquals(listOf("Good train"), list.trainStations.map { it.name })
        assertEquals(listOf("Good", "Also good"), list.found("good"))
        assertEquals("Good", list.byDiva(60200009)?.name)
        assertNull(list.byDiva(60200001))
    }

    @Test
    fun anEmptyListAnswersWithNothing() {
        val list = StopList.parse("", "")
        assertTrue(list.near(here).isEmpty())
        assertNull(list.nearestTrain(here))
        assertTrue(list.search("a").isEmpty())
        assertNull(list.byDiva(60201040))
        assertNull(list.byStopId(4105))
    }

    @Test
    fun searchRanksStartThenWordThenRestAndShorterFirst() {
        val list = named("Neuer Markt", "Am Markt", "Marktplatz", "Markt", "Altmarkt", "Alter Platz", "Hoher Markt 1")
        assertEquals(listOf("Markt", "Marktplatz", "Am Markt", "Neuer Markt", "Hoher Markt 1", "Altmarkt"), list.found("markt"))
        assertEquals(listOf("Markt", "Marktplatz"), list.search("markt", limit = 2).map { it.name })
        assertTrue(list.search("markt", limit = 0).isEmpty())
    }

    @Test
    fun searchIgnoresCaseUmlautsSharpSAndPunctuation() {
        val name = "St.-Änne-Gasse/Größe, Süd"
        val list = named(name, "Other")
        for (text in listOf("ST ANNE", "st. aenne", "st-änne-gasse", "grösse", "GROESSE", "grosse süd", "sued", "  sud ", "Süd", "stanne")) {
            assertEquals(text, listOf(name), list.found(text))
        }
        for (text in listOf("", "  ", ".-/", "\n", "̈", "Вена")) assertTrue(text, list.found(text).isEmpty())
    }

    @Test
    fun searchKnowsTheAbbreviationsOfTheSource() {
        val list = named("Triester Str./Sterngasse", "Enkplatz, Gottschalkg.", "Raffaelg., Wallensteinpl.", "Bhf. Meidling", "Hauptbahnhof")
        assertEquals(listOf("Triester Str./Sterngasse"), list.found("triester straße"))
        assertEquals(listOf("Triester Str./Sterngasse"), list.found("triester str"))
        assertEquals(listOf("Enkplatz, Gottschalkg."), list.found("gottschalkgasse"))
        assertEquals(listOf("Raffaelg., Wallensteinpl."), list.found("wallensteinplatz"))
        assertEquals(listOf("Bhf. Meidling"), list.found("bahnhof meidling"))
        assertEquals(listOf("Bhf. Meidling"), list.found("meidling bhf"))
        assertEquals(listOf("Hauptbahnhof"), list.found("Hbf"))
    }

    @Test
    fun wienAndBahnhofInFrontDoNotMatter() {
        val list = named("Meidlinger Platz", "Bhf. Meidling", "Praterstern", "Wienerfeld", "Bahnhofstraße", "Neu Wien Weg")
        assertEquals(listOf("Bhf. Meidling", "Meidlinger Platz"), list.found("meidling"))
        assertEquals(listOf("Bhf. Meidling", "Meidlinger Platz"), list.found("Wien Meidling"))
        assertEquals(listOf("Praterstern"), list.found("Wien Praterstern"))
        assertEquals(listOf("Praterstern"), list.found("Wien Bhf. Praterstern"))
        assertEquals(listOf("Praterstern"), list.found("bahnhof prat"))
        // On their own, and where a name really has them, they are words like others.
        assertEquals(listOf("Wienerfeld", "Neu Wien Weg"), list.found("wien"))
        assertEquals(listOf("Wienerfeld"), list.found("wienerf"))
        assertEquals("Neu Wien Weg", list.found("wien weg").first())
        assertEquals(listOf("Bahnhofstraße", "Bhf. Meidling"), list.found("bahnhof"))
    }

    @Test
    fun everyBeginningOfANameFindsIt() {
        val names = listOf("Schönbrunn", "Neue Donau", "Große Neugasse", "Michaelerplatz")
        val list = named(*names.toTypedArray())
        for (name in names) for (spelling in listOf(name, name.replace("ö", "oe").replace("ß", "ss"))) {
            for (n in 1..spelling.length) {
                val typed = spelling.take(n)
                assertTrue("$typed does not find $name", name in list.found(typed))
            }
        }
    }

    @Test
    fun aStationIsFoundByItsOtherNameToo() {
        val list = stations("1;48.2;16.37;Mitte-Landstraße;;Wien Mitte;Third Name", "2;48.2;16.37;Mitterberg")
        assertEquals(listOf("Mitte-Landstraße", "Mitterberg"), list.found("wien mitte"))
        assertEquals(listOf("Mitte-Landstraße"), list.found("third"))
        assertEquals(listOf("Mitterberg", "Mitte-Landstraße"), list.found("mitte"))
    }
}
