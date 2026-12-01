package com.boardscan.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MoveRecognizerTest {
    @Test
    fun ordinaryMoveNeedsAStableClearObservation() {
        val start = ChessPosition.parse(START_FEN)
        val moved = start.after("e2e4")
        val detector = MoveRecognizer()
        assertEquals(RecognitionStatus.STILL, detector.observe(start, observation(start, 0)).status)
        assertEquals(RecognitionStatus.CHECKING, detector.observe(start, observation(moved, 80)).status)
        assertEquals(RecognitionStatus.CHECKING, detector.observe(start, observation(moved, 300, obstructed = true)).status)
        assertEquals(RecognitionStatus.CHECKING, detector.observe(start, observation(moved, 400)).status)
        assertEquals(RecognitionStatus.CHECKING, detector.observe(start, observation(moved, 510)).status)
        val accepted = detector.observe(start, observation(moved, 630))
        assertEquals(RecognitionStatus.CONFIRMED, accepted.status)
        assertEquals(listOf("e2e4"), accepted.moves)
        assertEquals(400L, accepted.firstStableTimestampMs)
        assertEquals(630L, accepted.timestampMs)
        assertEquals(RecognitionStatus.CHECKING, detector.observe(start, observation(moved, 740)).status)
        assertEquals(RecognitionStatus.STILL, detector.observe(moved, observation(moved, 850)).status)
    }

    @Test
    fun anIncompleteCaptureDoesNotCountAsAMove() {
        val start = ChessPosition.parse("4k3/8/8/3p4/4P3/8/8/4K3 w - - 0 1")
        val lifted = start.cells.toMutableList().apply { set(35, '.') }
        val detector = MoveRecognizer()
        repeat(5) {
            val result = detector.observe(start, BoardObservation(lifted.map(::cell), it * 120L))
            assertEquals(RecognitionStatus.CHECKING, result.status)
            assertTrue(result.moves.isEmpty())
        }
        val accepted = stable(detector, start, start.after("e4d5"), startTime = 600)
        assertEquals(listOf("e4d5"), accepted.moves)
    }

    @Test
    fun rejectsASparseFrameEvenWhenTwoVisibleSquaresLookLikeALegalMove() {
        val start = ChessPosition.parse(START_FEN)
        val unknown = CellEvidence(.34f, .33f, .33f)
        val sparse = List(64) { index ->
            when (index) {
                12 -> cell('.')
                28 -> cell('P')
                else -> unknown
            }
        }
        val detector = MoveRecognizer()
        repeat(5) {
            val result = detector.observe(start, BoardObservation(sparse, it * 120L))
            assertEquals(RecognitionStatus.CHECKING, result.status)
            assertTrue(result.moves.isEmpty())
        }
    }

    @Test
    fun aRookMovedFirstIsHeldUntilCastlingCompletes() {
        val start = ChessPosition.parse("r3k2r/8/8/8/8/8/8/R3K2R w KQkq - 0 1")
        val rookOnly = start.after("h1f1")
        val detector = MoveRecognizer()
        assertEquals(RecognitionStatus.CHECKING, stable(detector, start, rookOnly).status)
        assertEquals(listOf("e1g1"), stable(detector, start, start.after("e1g1"), 450).moves)
    }

    @Test
    fun matchesEnPassantWhenTheCapturedPawnDisappearsFromADifferentSquare() {
        val start = ChessPosition.parse("4k3/8/8/3pP3/8/8/8/4K3 w - d6 0 2")
        assertEquals(listOf("e5d6"), stable(MoveRecognizer(), start, start.after("e5d6")).moves)
    }

    @Test
    fun promotionWithoutPieceTypeStaysOpenThenAcceptsARecognizedUnderpromotion() {
        val start = ChessPosition.parse("4k3/P7/8/8/8/8/8/4K3 w - - 0 1")
        val end = start.after("a7a8n")
        val detector = MoveRecognizer()
        val unresolved = stable(detector, start, end)
        assertEquals(RecognitionStatus.CHECKING, unresolved.status)
        assertEquals(setOf("a7a8n", "a7a8b", "a7a8r", "a7a8q"), unresolved.alternatives.flatten().toSet())
        assertEquals(listOf("a7a8n"), stable(detector, start, end, 500, knowTypes = true).moves)
    }

    @Test
    fun uniquelyRecoverableTwoPlyGapIsConfirmed() {
        val start = ChessPosition.parse(START_FEN)
        val end = start.after("e2e4").after("c7c5")
        val accepted = stable(MoveRecognizer(), start, end)
        assertEquals(RecognitionStatus.CONFIRMED, accepted.status)
        assertEquals(listOf("e2e4", "c7c5"), accepted.moves)
    }

    @Test
    fun refusesToGuessWhetherAnUnseenCaptureWasEnPassant() {
        val start = ChessPosition.parse("4k3/8/8/8/1p6/8/P7/4K3 w - - 0 1")
        val end = start.after("a2a4").after("b4a3")
        val accepted = stable(MoveRecognizer(), start, end)
        assertEquals(RecognitionStatus.CHECKING, accepted.status)
        assertEquals(
            setOf(listOf("a2a3", "b4a3"), listOf("a2a4", "b4a3")),
            accepted.alternatives.toSet(),
        )
    }

    private fun stable(
        detector: MoveRecognizer,
        start: ChessPosition,
        observed: ChessPosition,
        startTime: Long = 0L,
        knowTypes: Boolean = false,
    ): Recognition {
        detector.observe(start, observation(observed, startTime, knowTypes))
        detector.observe(start, observation(observed, startTime + 110, knowTypes))
        return detector.observe(start, observation(observed, startTime + 220, knowTypes))
    }

    private fun observation(
        position: ChessPosition,
        timestampMs: Long,
        knowTypes: Boolean = false,
        obstructed: Boolean = false,
    ) = BoardObservation(
        position.cells.map { piece -> cell(piece).copy(piece = piece.takeIf { knowTypes && it != '.' }) },
        timestampMs,
        obstructed,
    )

    private fun cell(piece: Char): CellEvidence = when {
        piece == '.' -> CellEvidence(.94f, .03f, .03f)
        piece.isUpperCase() -> CellEvidence(.03f, .94f, .03f)
        else -> CellEvidence(.03f, .03f, .94f)
    }
}
