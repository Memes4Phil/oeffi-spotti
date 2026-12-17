package io.github.memes4phil.oeffispotti.ui.model

import io.github.memes4phil.oeffispotti.core.Recorded
import io.github.memes4phil.oeffispotti.core.Run
import io.github.memes4phil.oeffispotti.core.display.Board
import io.github.memes4phil.oeffispotti.core.display.BoardRow
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StopLabelsTest {
    private val small = StopLabels.parse("Am Platz;1,2\nÄußere Gasse;3\nBurgtor;4\n\n;9\nkaputt\nZoo;5,x\n")
    private val shipped = StopLabels.parse(File("src/main/assets/stop-names/names.txt").readText())

    @Test
    fun platformsOfOneStopGiveItsNameOnceInTheOrderOfTheFile() {
        assertEquals(listOf("Am Platz", "Zoo"), small.all(listOf(5, 2, 1, 1)))
        assertEquals("Am Platz · Zoo", small.short(listOf(5, 2, 1)))
    }

    @Test
    fun aLongListIsCutInTheRowOnly() {
        assertEquals("Am Platz · Äußere Gasse · Burgtor", small.short(listOf(1, 3, 4)))
        assertEquals("Am Platz · Äußere Gasse · Burgtor · +1", small.short(listOf(1, 3, 4, 5)))
        assertEquals(listOf("Am Platz", "Äußere Gasse", "Burgtor", "Zoo"), small.all(listOf(1, 3, 4, 5)))
    }

    @Test
    fun numbersWithoutANameAreCountedAndNeverHidden() {
        assertEquals(listOf("Zoo", "+2"), small.all(listOf(5, 77, 78)))
        assertEquals("Am Platz · Äußere Gasse · Burgtor · +2", small.short(listOf(1, 3, 4, 5, 77)))
        assertNull(small.short(listOf(77)))
        assertNull(small.short(emptyList()))
        assertNull(StopLabels.NONE.short(listOf(1)))
        assertEquals(emptyList<String>(), small.all(listOf(77)))
    }

    @Test
    fun everyStopOfTheRecordedAnswerHasAName() {
        val open = Run().also { it.wl(Recorded.pcAt, Recorded.pcAll4()) }.open()
        val ids = open.flatMap { it.stops }.distinct()
        assertTrue(ids.size > 90)
        assertEquals(emptyList<Int>(), ids.filter { shipped.all(listOf(it)).isEmpty() })
    }

    @Test
    fun theRowsOfTheRecordedBoardNameTheirStops() {
        val open = Run().also { it.wl(Recorded.pcAt, Recorded.pcAll4()) }.open()
        val rows: List<BoardRow> = Board.build(open, emptyList(), 0, Recorded.pcAt).sections.flatMap { it.rows }
        for (row in rows) assertEquals(row.title, row.stopCount, row.stops.size)
        // One stop with two platforms, and a comma in its name.
        assertEquals("Rathausplatz, Burgtheater", shipped.short(rows.first { it.title == "Kein Halt" }.stops))
        assertEquals("Neue Donau", shipped.short(rows.single { it.title.startsWith("Sperre Bahnsteig") }.stops))
        // Three lines in one row: the stops of all of them.
        val fold = rows.single { it.incidentIds.size == 3 }
        assertTrue(shipped.short(fold.stops)!!.matches(Regex(".+ · .+ · .+ · \\+[0-9]+")))
        assertTrue("Stephansplatz U" in shipped.all(fold.stops))
    }
}
