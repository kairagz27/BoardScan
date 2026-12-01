package com.boardscan.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StockfishAndroidTest {
    @Test fun bundledEngineFindsMateAndReadsTheTerminalPosition() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val progress = mutableListOf<Pair<Int, Int>>()
        val analysis = StockfishEngine(context).analyze(
            initialFen = "7k/8/5KQ1/8/8/8/8/8 w - - 0 1",
            moves = listOf("g6g7"),
        ) { done, total -> progress += done to total }

        assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), progress)
        assertEquals("g6g7", analysis.points.first().bestMove)
        assertEquals(1, analysis.points.first().whiteScore.mateIn)
        assertEquals(true, analysis.points.last().whiteScore.mateForWhite)
        assertEquals(0, analysis.points.last().whiteScore.mateIn)
        assertNull(analysis.points.last().bestMove)
    }
}
