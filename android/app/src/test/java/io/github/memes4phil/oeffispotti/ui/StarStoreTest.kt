package io.github.memes4phil.oeffispotti.ui

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class StarStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val a = star(stop(1, 100), "U1", "Leopoldau")
    private val b = star(stop(2, 200), "5", "Praterstern")

    @Test
    fun theStarsAreThereAfterARestart() = runTest {
        val file = File(folder.root, "stars.json")
        val io = StandardTestDispatcher(testScheduler)
        val store = StarStore(file, this, io)
        assertTrue(store.stars.value.isEmpty())
        store.tap(a, emptyList())
        store.tap(b, emptyList())
        // At once on the screen, in the file a moment later.
        assertEquals(listOf(a, b), store.stars.value)
        advanceUntilIdle()
        assertEquals(listOf(a, b), StarStore(file, this, io).stars.value)
        store.tap(a, listOf(a))
        advanceUntilIdle()
        assertEquals(listOf(b), StarStore(file, this, io).stars.value)
        assertEquals(listOf("stars.json"), folder.root.list()!!.toList())
    }

    @Test
    fun aBrokenFileStartsEmptyAndIsReplaced() = runTest {
        val file = File(folder.root, "stars.json").apply { writeText("[{") }
        val store = StarStore(file, this, StandardTestDispatcher(testScheduler))
        assertTrue(store.stars.value.isEmpty())
        store.tap(a, emptyList())
        advanceUntilIdle()
        assertEquals(listOf(a), StarStore(file, this).stars.value)
    }

    @Test
    fun aFileThatCannotBeWrittenKeepsTheStarsForNow() = runTest {
        val store = StarStore(File(folder.root, "missing/stars.json"), this, StandardTestDispatcher(testScheduler))
        store.tap(a, emptyList())
        advanceUntilIdle()
        assertEquals(listOf(a), store.stars.value)
    }
}
