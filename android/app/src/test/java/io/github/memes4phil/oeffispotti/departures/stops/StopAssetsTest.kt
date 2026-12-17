package io.github.memes4phil.oeffispotti.departures.stops

import io.github.memes4phil.oeffispotti.departures.GeoPoint
import io.github.memes4phil.oeffispotti.departures.StopIndex
import io.github.memes4phil.oeffispotti.departures.Walk
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shipped files, questions with known answers, and the files against the recording they are packed from. */
class StopAssetsTest {
    private val dir = listOf(File("src/main/assets/stops"), File("app/src/main/assets/stops")).first { it.isDirectory }
    private val stationsText = File(dir, StopList.STATIONS).readText(Charsets.UTF_8)
    private val trainsText = File(dir, StopList.TRAINS).readText(Charsets.UTF_8)
    private val list = StopList.parse(stationsText, trainsText)

    private val praterstern = GeoPoint(48.2184, 16.3922)

    private fun found(text: String) = list.search(text).map { it.name }

    // ---------- near ----------

    @Test
    fun atPraterstern() {
        val near = list.near(praterstern)
        assertEquals(PRATERSTERN, near.first().place.diva)
        assertEquals("Praterstern", near.first().place.name)
        assertTrue("${near.first().metres} m", near.first().metres < 50)
        assertEquals(StopIndex.NEAR_LIMIT, near.size)
        assertEquals(near.sortedBy { it.metres }, near)
        assertTrue(near.all { it.metres <= StopIndex.NEAR_M && it.metres == it.place.metresFrom(praterstern) })

        val train = list.nearestTrain(praterstern)!!
        assertEquals("Praterstern", train.place.name)
        assertTrue("${train.metres} m", train.metres < 100)
    }

    @Test
    fun nearMissesNothing() {
        for (at in listOf(praterstern, GeoPoint(48.1852, 16.3764), GeoPoint(48.2567, 16.4003), GeoPoint(48.2083, 16.3731))) {
            val all = list.stops.map { stop -> stop.diva to stop.platforms.ifEmpty { listOf(stop.at) }.minOf { Walk.metres(at, it) } }
                .filter { it.second <= 600 }.sortedBy { it.second }
            assertEquals(all.map { it.second }, list.near(at, withinM = 600, limit = 1000).map { it.metres })
            assertEquals(all.take(3).map { it.second }, list.near(at, withinM = 600, limit = 3).map { it.metres })
        }
    }

    @Test
    fun onThePlatformsOfTheBigStations() {
        // The U1 platform at Hauptbahnhof is 350 m from the station's own point, and three other stations are nearer to it.
        val u1 = list.near(GeoPoint(48.1876127, 16.3734108)).first()
        assertEquals("Hauptbahnhof", u1.place.name)
        assertTrue("${u1.metres} m", u1.metres <= 5)

        val platforms = recordedPlatforms.associateBy { it.id }
        val stations = mapOf(
            4105 to "Hauptbahnhof", 4103 to "Keplerplatz", 4188 to "Aderklaaer Straße", 4918 to "Neubaugasse",
            764 to "Reumannplatz", 4185 to "Leopoldau", 1303 to "Schottentor", 5573 to "Karlsplatz", 2499 to "Spittelau",
        )
        for ((id, name) in stations) {
            val first = list.near(platforms.getValue(id).at!!).first()
            assertEquals("stop $id", name, first.place.name)
            assertTrue("stop $id: ${first.metres} m", first.metres <= 1)
        }
    }

    @Test
    fun onEveryPlatformItsStationIsTheNearest() {
        for (stop in list.stops) for (at in stop.platforms) {
            val near = list.near(at, withinM = 1, limit = 10)
            assertEquals(stop.name, 0, near.first().metres)
            assertTrue(stop.name, near.any { it.place == stop && it.metres == 0 })
        }
    }

    @Test
    fun theNearestTrainStationIsOneWhereTrainsStop() {
        // A few steps from the airport's bus terminal, and at the car loading of the night trains.
        assertEquals("Flughafen Wien Bahnhof", list.nearestTrain(GeoPoint(48.11996, 16.56403))?.place?.name)
        assertEquals("Geiselbergstraße", list.nearestTrain(GeoPoint(48.17747, 16.39184))?.place?.name)
        for (name in listOf("Busterminal", "Autoreisezug", "Marxergasse", "Abzweigung", "Eichenstraße")) {
            assertTrue(name, list.trainStations.none { name in it.name })
        }
        // In the middle of the Lobau there is none within two kilometres.
        assertNull(list.nearestTrain(GeoPoint(48.1800, 16.5200)))
    }

    @Test
    fun farAwayThereIsNothing() {
        for (at in listOf(GeoPoint(47.0707, 15.4395), GeoPoint(0.0, 0.0), GeoPoint(-48.2184, -16.3922))) {
            assertTrue(list.near(at).isEmpty())
            assertNull(list.nearestTrain(at))
        }
    }

    // ---------- search ----------

    @Test
    fun whatAHurriedPersonTypes() {
        assertEquals("Karlsplatz", found("karlsp").first())
        assertTrue("Oper, Karlsplatz" in found("karlsp"))
        for (text in listOf("schoenbrunn", "schönbrunn", "SCHONBRUNN")) {
            assertEquals(text, "Schönbrunn", found(text).first())
            assertTrue(text, "Schloss Schönbrunn" in found(text))
        }
        assertEquals("Mitte-Landstraße", found("wien mitte").first())
        assertEquals("Hauptbahnhof", found("hbf").first())
        assertEquals("Floridsdorf", found("floridsdorf").first())
        assertEquals("Hauptbahnhof", found("südtiroler").first())
        assertEquals("Bhf. Meidling", found("meidling bahnhof").first())
        assertEquals("Praterstern", found("praters").first())
    }

    @Test
    fun wienInFrontIsIgnored() {
        assertEquals("Hauptbahnhof", found("Wien Hauptbahnhof").first())
        assertEquals("Hauptbahnhof", found("Wien Hbf").first())
        assertEquals("Bhf. Meidling", found("Wien Meidling").first())
        assertEquals("Praterstern", found("Wien Praterstern").first())
        assertEquals("Floridsdorf", found("Wien Floridsdorf").first())
        assertEquals("Mitte-Landstraße", found("Wien Mitte-Landstraße").first())
    }

    @Test
    fun theStationComesBeforeTheStreetsNamedAfterIt() {
        for (name in listOf("Heiligenstadt", "Hütteldorf", "Meidling", "Atzgersdorf", "Kaiserebersdorf", "Süßenbrunn")) {
            assertEquals("Bhf. $name", found(name).first())
            assertEquals("Bhf. $name", found("Bahnhof $name").first())
        }
    }

    @Test
    fun trainStationsAreFoundByTheirTrainName() {
        val beside = list.trainStations.filter { train -> list.stops.any { it.metresFrom(train.at) <= BESIDE_M } }
        assertEquals(52, beside.size)
        for (train in beside) for (text in listOf(train.name, "Wien ${train.name}")) {
            val first = list.search(text).firstOrNull()
            assertTrue("$text finds ${first?.name}", first != null && first.metresFrom(train.at) <= BESIDE_M)
        }
        // Where no station has the train's name, the one beside it is found.
        assertEquals("Diesterweggasse", found("Penzing").first())
        assertEquals("Gerasdorf, Bahnhof", found("Gerasdorf bei Wien Bahnhof").first())
    }

    @Test
    fun searchKeepsToTheLimit() {
        assertEquals(20, found("a").size)
        assertEquals(5, list.search("gasse", limit = 5).size)
        assertTrue(found("").isEmpty())
        assertTrue(found("qqqq").isEmpty())
    }

    @Test
    fun everyStationIsFoundByItsNameAndNumber() {
        for (stop in list.stops) {
            assertEquals(stop, list.byDiva(stop.diva))
            assertEquals(stop.name, stop, list.search(stop.name, limit = 1).single())
        }
        assertNull(list.byDiva(1))
    }

    // ---------- the files ----------

    @Test
    fun everyPackedLineIsRead() {
        assertEquals(stationsText.trimEnd('\n').split('\n').size, list.stops.size)
        assertEquals(trainsText.trimEnd('\n').split('\n').size, list.trainStations.size)
        assertEquals(list.stops.map { it.diva }.sorted(), list.stops.map { it.diva })
        assertEquals(list.trainStations.map { it.name }.sorted(), list.trainStations.map { it.name })
        assertTrue('\r' !in stationsText && '\r' !in trainsText)
        // A person can tell every two of them apart.
        assertEquals(list.stops.size, list.stops.map { it.name }.toSet().size)
        assertEquals(list.trainStations.size, list.trainStations.map { it.name }.toSet().size)
        val places = list.stops.flatMap { it.platforms + it.at } + list.trainStations.map { it.at }
        assertTrue(places.all { it.lat in 47.9..48.5 && it.lon in 16.0..16.8 })
    }

    @Test
    fun theStationsAreThoseOfTheRecording() {
        val withPlatform = recordedPlatforms.map { it.diva }.toSet()
        val recorded = rows("wl/02-haltestellen.csv").filter { it[0].toInt() in withPlatform }
        assertEquals(recorded.map { it[0].toInt() }.sorted(), list.stops.map { it.diva })
        val moved = ArrayList<String>()
        for (row in recorded) {
            val stop = list.byDiva(row[0].toInt())!!
            val name = row[1].trim()
            if (stop.name != name) assertTrue("${stop.name} from $name", Regex("${Regex.escape(name)} \\([^()]+\\)").matches(stop.name))
            if (Walk.metres(stop.at, GeoPoint(row[5].toDouble(), row[4].toDouble())) > 1) moved += name
        }
        // Their recorded positions are 80 to 120 km away; the packed ones come from their platforms.
        assertEquals(listOf("Leopoldine-Padaurek-Straße", "Halblehenweg", "Wassermanngasse"), moved)
        for (stop in list.stops.filter { it.name in moved }) {
            assertEquals(stop.name, 2, stop.platforms.size)
            assertTrue(stop.name, stop.platforms.all { Walk.metres(stop.at, it) < 50 })
        }
    }

    @Test
    fun everyPlatformNumberOfAStationLeadsToIt() {
        val kept = recordedPlatforms.filter { list.byDiva(it.diva) != null }
        assertEquals(4591, kept.size)
        for (platform in kept) assertEquals("stop ${platform.id}", platform.diva, list.byStopId(platform.id)?.diva)
        // Platforms that the recording gives to no station.
        for (platform in recordedPlatforms - kept.toSet()) assertNull("stop ${platform.id}", list.byStopId(platform.id))
        // No place known, and a place that is wrong: the number counts all the same.
        assertEquals("Hauptbahnhof", list.byStopId(2674)?.name)
        assertEquals("Praterstern", list.byStopId(3450)?.name)
    }

    @Test
    fun thePlatformsAreThoseOfTheRecording() {
        val recorded = recordedPlatforms.groupBy { it.diva }
        for (stop in list.stops) {
            val places = recorded.getValue(stop.diva).filter { it.at != null && Walk.metres(stop.at, it.at) <= REACH_M && !it.waiting }.map { it.at!! }
            for (at in places) assertTrue("${stop.name}: $at is missing", stop.platforms.any { Walk.metres(at, it) <= 2 })
            for (at in stop.platforms) assertTrue("${stop.name}: $at is not recorded", places.any { Walk.metres(at, it) <= 2 })
        }
    }

    @Test
    fun wrongPositionsOfTheRecordingAreNotShipped() {
        for (stop in list.stops) for (at in stop.platforms) assertTrue(stop.name, Walk.metres(stop.at, at) <= REACH_M)
        // One or two platforms of each are kilometres away in the recording; the others stay.
        for ((name, places) in mapOf("Krakauer Straße" to 0, "Königsklostergasse" to 0, "Ilse-Buck-Straße" to 2, "Kleistgasse" to 3, "Seestadt" to 6)) {
            assertEquals(name, places, list.stops.single { it.name == name }.platforms.size)
        }
        // Where the recording puts platforms of Seestadt, St. Marx and others, and the stations that were 80 to 120 km away.
        for (at in listOf(GeoPoint(48.1864197, 16.1864197), GeoPoint(48.7235788, 15.0677477), GeoPoint(48.6945799, 15.5786106), GeoPoint(48.4036711, 15.3863442))) {
            assertTrue("$at", list.near(at).isEmpty())
        }
        // Where it puts one of Praterstern, in the 10th district.
        assertTrue(list.near(GeoPoint(48.1750066, 16.3998580), limit = 100).none { it.place.name in setOf("Praterstern", "Nordbahnstraße", "Krakauer Straße") })
    }

    @Test
    fun theTrainStationsAreThoseOfTheRecording() {
        val recorded = rows("city/05-bahnhoefe.csv").associateBy { it[0] }
        for (station in list.trainStations.filter { it.name != BELVEDERE }) {
            val row = recorded.getValue(station.name)
            assertTrue(station.name, Walk.metres(station.at, GeoPoint(row[2].toDouble(), row[1].toDouble())) <= 1)
            assertTrue(station.name, row[3].split(',').any(TRAIN::matches))
        }
        val packed = list.trainStations.map { it.name }.toSet()
        val missing = recorded.values.filter { it[0] !in packed && it[3].split(',').any(TRAIN::matches) }
        assertEquals(emptyList<String>(), missing.map { it[0] })
    }

    /** The S-Bahn station the city's list does not have: between Karlsplatz and Hauptbahnhof it is the nearest one. */
    @Test
    fun quartierBelvedereIsATrainStationToo() {
        assertEquals(BELVEDERE, list.nearestTrain(GeoPoint(48.1885, 16.3800))!!.place.name)
        assertEquals(BELVEDERE, found(BELVEDERE).first())
    }

    /** One line of the recorded platforms. [at] is null where the recording has zeros, [waiting] where nobody boards. */
    private class Recorded(val id: Int, val diva: Int, val at: GeoPoint?, val waiting: Boolean)

    private val recordedPlatforms by lazy {
        rows("wl/03-haltepunkte.csv").map {
            val at = GeoPoint(it[6].toDouble(), it[5].toDouble())
            Recorded(it[0].toInt(), it[1].toIntOrNull() ?: 0, at.takeIf { it.lat > 0 }, Regex("Abstellplatz|Wartegleis|Ausstieg") in it[2])
        }
    }

    /** The cells of every line but the first. */
    private fun rows(file: String): List<List<String>> =
        File(System.getProperty("fixtures.dir")!!, "raw/20261216T2255/$file").readLines(Charsets.UTF_8).drop(1).map { it.split(';') }

    private companion object {
        const val BELVEDERE = "Quartier Belvedere"
        const val PRATERSTERN = 60201040
        const val REACH_M = 500
        const val BESIDE_M = 250
        val TRAIN = Regex("(S|R|REX|CJX|IC)[0-9]+")
    }
}
