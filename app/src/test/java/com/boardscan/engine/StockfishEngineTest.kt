package com.boardscan.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class StockfishEngineTest {
    @Test fun readsUciScoresFromTheWhitePerspective() {
        val info = parseSearchInfo(
            "info depth 15 seldepth 20 multipv 1 score cp 81 nodes 900 pv e7e8q a1b1",
            whiteToMove = false,
        )!!
        assertEquals(-81, info.score.centipawns)
        assertEquals(-0.81f, info.score.graphValue, 0.001f)
        assertEquals(listOf("e7e8q", "a1b1"), info.pv)
        assertFalse(info.isBound)

        val finalWhiteWin = parseSearchInfo("info depth 0 score mate 0", whiteToMove = false)!!
        assertEquals(0, finalWhiteWin.score.mateIn)
        assertEquals(true, finalWhiteWin.score.mateForWhite)
        assertEquals(10f, finalWhiteWin.score.graphValue, 0.001f)
        assertTrue(parseSearchInfo("info depth 6 score cp 40 lowerbound", true)!!.isBound)
        assertNull(parseSearchInfo("info string 1 available thread", true))
    }

    @Test fun sendsFullHistoryAndMakesAnAnalysisFromUciResponses() = runBlocking {
        val fen = "7k/8/5KQ1/8/8/8/8/8 w - - 0 1"
        val fake = FakeUciProcess(
            listOf(
                listOf(
                    "info depth 5 score mate 1 pv g6g7",
                    "info depth 6 score mate 2 lowerbound pv g6g7",
                    "bestmove g6g7",
                ),
                listOf("info depth 0 score mate 0", "bestmove (none)"),
            ),
        )
        val progress = mutableListOf<Pair<Int, Int>>()
        val analysis = analyzeProcess(fen, listOf("g6g7"), 50, { done, total -> progress += done to total }) { fake }
        assertEquals(listOf("position fen $fen", "position fen $fen moves g6g7"), fake.commands.filter { it.startsWith("position ") })
        assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), progress)
        assertEquals(1, analysis.points.first().whiteScore.mateIn)
        assertEquals(0, analysis.points.last().whiteScore.mateIn)
        assertNull(analysis.points.last().bestMove)
        assertEquals("g6g7", analysis.keyMoments.single().recommendedMove)
        assertEquals(0, analysis.keyMoments.single().centipawnLoss)
    }

    @Test fun ranksMistakesOfBothColorsAndPreservesReviewOrder() {
        val moves = listOf("e7e5", "d2d4", "d7d6", "g1f3", "g8f6", "b1c3", "b8c6")
        val recommendations = listOf("d7d5", "g1f3", "b8c6", "g1f3", "g8f6", "f1b5", "f8e7", null)
        val points = listOf(0, 300, -200, 100, 110, 125, 70, 275).mapIndexed { ply, cp ->
            val best = recommendations[ply]
            AnalysisPoint(ply, EngineScore(centipawns = cp), best, listOfNotNull(best), 10)
        }
        val keys = findKeyMoments(points, moves, startsWhite = false)
        assertEquals(listOf(1, 2, 3, 6, 7), keys.map(KeyMoment::ply))
        assertEquals(listOf(300, 500, 300, 55, 205), keys.map(KeyMoment::centipawnLoss))
    }

    private class FakeUciProcess(responses: List<List<String>>) : Process() {
        val commands = CopyOnWriteArrayList<String>()
        private val input = PipedInputStream()
        private val output = PipedOutputStream(input)
        private val replies = PipedInputStream()
        private val writeReply = PipedOutputStream(replies)
        private val worker = thread(isDaemon = true) {
            var iteration = 0
            runCatching {
                input.bufferedReader().useLines { incoming ->
                    val writer = writeReply.bufferedWriter()
                    incoming.forEach { line ->
                        commands += line
                        val result = when {
                            line == "uci" -> listOf("id name Stockfish 19", "uciok")
                            line == "isready" -> listOf("readyok")
                            line.startsWith("go ") -> responses[iteration++]
                            else -> emptyList()
                        }
                        result.forEach { writer.appendLine(it) }
                        writer.flush()
                    }
                }
            }
        }

        override fun getInputStream() = replies
        override fun getOutputStream() = output
        override fun getErrorStream() = ByteArrayInputStream(byteArrayOf())
        override fun waitFor(): Int {
            worker.join()
            return 0
        }
        override fun exitValue() = 0
        override fun destroy() {
            output.close()
            writeReply.close()
        }
    }
}
