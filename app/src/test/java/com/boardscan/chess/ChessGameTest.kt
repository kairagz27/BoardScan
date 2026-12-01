package com.boardscan.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ChessGameTest {
    @Test
    fun gridUsesA1AndCanRoundTripTheStartingPosition() {
        val position = ChessPosition.parse(START_FEN)
        assertEquals('R', position.cells[0])
        assertEquals('K', position.cells[4])
        assertEquals('r', position.cells[63])
        assertEquals(20, position.legalMoves.size)
        assertEquals(START_FEN, ChessPosition.fromCells(position.cells, true, "KQkq").fen)
    }

    @Test
    fun castlingCaptureEnPassantAndUnderpromotionUseSan() {
        val castle = ChessGame("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        assertEquals("O-O", castle.play("e1g1", 50).san)
        assertEquals('K', castle.position.cells[6])
        assertEquals('R', castle.position.cells[5])
        assertEquals("O-O-O", castle.play("e8c8", 100).san)

        val enPassant = ChessGame("4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 2")
        assertEquals("exd6", enPassant.play("e5d6", 300).san)
        assertEquals('.', enPassant.position.cells[35])
        assertEquals('P', enPassant.position.cells[43])

        val promotion = ChessGame("4k3/P7/8/8/8/8/8/4K3 w - - 0 1")
        assertEquals("a8=N", promotion.play("a7a8n", 500).san)
        assertEquals('N', promotion.position.cells[56])
    }

    @Test
    fun invalidPositionsCannotStart() {
        val invalid = listOf(
            "8/8/8/8/8/8/8/4K3 w - - 0 1",
            "4k3/8/8/8/8/8/8/P3K3 w - - 0 1",
            "4k3/8/8/8/8/8/8/4K3 w K - 0 1",
            "4k3/8/8/8/8/8/8/4K3 w - d6 0 1",
            "8/8/8/8/8/8/4k3/4K3 w - - 0 1",
            "4k3/4R3/8/8/8/8/8/4K3 w - - 0 1",
            "4k3/8/8/8/8/8/8/4K3 w KK - 0 1",
        )
        invalid.forEach { fen -> assertThrows(fen, IllegalArgumentException::class.java) { ChessPosition.parse(fen) } }
    }

    @Test
    fun automaticallyEndsAtMateOrStalemate() {
        val foolsMate = ChessGame()
        listOf("f2f3", "e7e5", "g2g4", "d8h4").forEachIndexed { i, uci ->
            foolsMate.play(uci, i.toLong())
        }
        assertEquals("Qh4#", foolsMate.moves.last().san)
        assertEquals("0-1", foolsMate.result)
        assertThrows(IllegalArgumentException::class.java) { foolsMate.play("e2e4", 500) }
        assertEquals("1/2-1/2", ChessGame("7k/5Q2/6K1/8/8/8/8/8 b - - 0 1").result)
    }

    @Test
    fun correctionReplaysTheLegalSuffixAndReturnsThePartNeedingReview() {
        val game = ChessGame()
        listOf("e2e4", "e7e5", "g1f3", "b8c6", "f1b5", "a7a6").forEachIndexed { index, uci ->
            game.play(uci, index * 500L)
        }
        val invalidated = game.correct(0, "d2d4")
        assertEquals(listOf("f1b5", "a7a6"), invalidated.map(GameMove::uci))
        assertEquals(listOf("d2d4", "e7e5", "g1f3", "b8c6"), game.moves.map(GameMove::uci))
        assertEquals(listOf(0L, 500L, 1000L, 1500L), game.moves.map(GameMove::timestampMs))
        assertEquals(game.moves.last().fenAfter, game.position.fen)
        assertThrows(IllegalArgumentException::class.java) { game.correct(0, "d2d5") }
        assertEquals("d2d4", game.moves.first().uci)
    }

    @Test
    fun pgnKeepsBlackStartMoveNumberResultAndInitialFen() {
        val fen = "4k3/8/8/8/8/8/4P3/4K3 b - - 8 17"
        val game = ChessGame(fen)
        game.play("e8d7", 10)
        game.play("e2e4", 20)
        game.result = "1/2-1/2"
        val pgn = game.pgn()
        assertTrue(pgn.contains("[SetUp \"1\"]"))
        assertTrue(pgn.contains("[FEN \"$fen\"]"))
        assertTrue(pgn.contains("17... Kd7 18. e4 1/2-1/2"))
        assertFalse(ChessGame().pgn().contains("[FEN"))
    }
}
