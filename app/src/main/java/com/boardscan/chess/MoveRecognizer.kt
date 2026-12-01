package com.boardscan.chess

import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Side

data class CellEvidence(val empty: Float, val white: Float, val black: Float, val piece: Char? = null)

data class BoardObservation(
    /** Squares in rank order from a1 to h8. Piece type, when supplied, is already high confidence. */
    val cells: List<CellEvidence>,
    val timestampMs: Long,
    val obstructed: Boolean = false,
)

enum class RecognitionStatus { STILL, CHECKING, CONFIRMED }

data class Recognition(
    val status: RecognitionStatus,
    val moves: List<String> = emptyList(),
    val alternatives: List<List<String>> = emptyList(),
    val timestampMs: Long = 0L,
    val firstStableTimestampMs: Long = 0L,
)

class MoveRecognizer(
    private val stableFrames: Int = 3,
    private val stableForMs: Long = 200L,
) {
    init {
        require(stableFrames >= 2 && stableForMs >= 0)
    }

    private var pending: Pending? = null
    private var cached: Evaluation? = null
    private var deliveredFen: String? = null

    fun reset() {
        pending = null
        cached = null
        deliveredFen = null
    }

    fun observe(position: ChessPosition, observation: BoardObservation): Recognition {
        require(observation.cells.size == 64) { "Нужно распознать 64 клетки" }
        val time = observation.timestampMs
        if (observation.obstructed) {
            pending = null
            return Recognition(RecognitionStatus.CHECKING, timestampMs = time)
        }

        val evidence = Evidence(observation.cells)
        if (evidence.supportedCount < MIN_VISIBLE_CELLS) {
            pending = null
            return Recognition(RecognitionStatus.CHECKING, timestampMs = time)
        }
        val previous = cached
        val evaluation = if (previous?.fen == position.fen && previous.evidence == evidence) {
            previous
        } else {
            val board = position.scratchBoard()
            val original = Occupancy(board)
            val looksStill = evidence.strongMismatches(original) == 0 && evidence.supportedMismatches(original) < 2
            val matches = if (looksStill) emptyList() else findMatches(board, original, evidence)
            Evaluation(position.fen, evidence, looksStill, matches).also { cached = it }
        }
        if (evaluation.looksStill) {
            pending = null
            return Recognition(RecognitionStatus.STILL, timestampMs = time)
        }

        val matches = evaluation.matches
        val candidate = matches.singleOrNull()
        if (candidate == null || candidate.needsPieceType) {
            pending = null
            return Recognition(RecognitionStatus.CHECKING, alternatives = matches.map(Candidate::moves), timestampMs = time)
        }

        val previousPending = pending
        val live = when {
            previousPending == null || previousPending.fen != position.fen ||
                previousPending.moves != candidate.moves || time < previousPending.lastMs ||
                time - previousPending.lastMs > MAX_FRAME_GAP_MS ->
                Pending(position.fen, candidate.moves, time, time, 1)
            time == previousPending.lastMs -> previousPending
            else -> previousPending.copy(lastMs = time, frames = previousPending.frames + 1)
        }
        pending = live
        // A player can begin castling by lifting the rook. Hold the equivalent one-piece move briefly.
        val hold = if (isPotentialRookFirstCastle(position, live.moves)) CASTLING_ROOK_HOLD_MS else stableForMs
        if (live.frames < stableFrames || time - live.firstMs < hold || deliveredFen == position.fen) {
            return Recognition(
                RecognitionStatus.CHECKING,
                alternatives = listOf(candidate.moves),
                timestampMs = time,
                firstStableTimestampMs = live.firstMs,
            )
        }
        deliveredFen = position.fen
        return Recognition(
            RecognitionStatus.CONFIRMED,
            moves = candidate.moves,
            timestampMs = time,
            firstStableTimestampMs = live.firstMs,
        )
    }

    private fun findMatches(board: Board, original: Occupancy, evidence: Evidence): List<Candidate> {
        val legalMoves = board.legalMoves()
        val onePly = mutableListOf<Candidate>()
        val viableFirstMoves = legalMoves.filter { first ->
            check(board.doMove(first, false))
            val placed = Occupancy(board)
            val uci = first.toString()
            evidence.accept(original, placed, listOf(uci))?.let(onePly::add)
            board.undoMove()
            evidence.strongMismatches(placed) <= MAX_CELLS_A_MOVE_CHANGES
        }
        if (onePly.isNotEmpty()) return onePly.take(MAX_ALTERNATIVES)

        val twoPly = mutableListOf<Candidate>()
        var evaluated = 0
        for (first in viableFirstMoves) {
            check(board.doMove(first, false))
            for (second in board.legalMoves()) {
                // A truncated search cannot prove that a match is unique.
                if (++evaluated > MAX_TWO_PLY_EVALUATIONS) return emptyList()
                check(board.doMove(second, false))
                val placed = Occupancy(board)
                if (evidence.fits(original, placed)) {
                    val moves = listOf(first.toString(), second.toString())
                    evidence.acceptPromotions(moves)?.let(twoPly::add)
                    if (twoPly.size == MAX_ALTERNATIVES) return twoPly
                }
                board.undoMove()
            }
            board.undoMove()
        }
        return twoPly
    }

    private fun isPotentialRookFirstCastle(position: ChessPosition, moves: List<String>): Boolean {
        val uci = moves.singleOrNull() ?: return false
        val rights = position.fen.split(' ')[2]
        return when (uci) {
            "h1f1" -> 'K' in rights && "e1g1" in position.legalMoves
            "a1d1" -> 'Q' in rights && "e1c1" in position.legalMoves
            "h8f8" -> 'k' in rights && "e8g8" in position.legalMoves
            "a8d8" -> 'q' in rights && "e8c8" in position.legalMoves
            else -> false
        }
    }

    private data class Occupancy(val white: Long, val black: Long) {
        constructor(board: Board) : this(board.getBitboard(Side.WHITE), board.getBitboard(Side.BLACK))
        val empty get() = (white or black).inv()
    }

    private data class Evidence(
        val supported: Occupancy,
        val strong: Occupancy,
        val supportedEmpty: Long,
        val strongEmpty: Long,
        val pieces: Map<Int, Char>,
    ) {
        constructor(cells: List<CellEvidence>) : this(
            Occupancy(classMask(cells, WHITE, false), classMask(cells, BLACK, false)),
            Occupancy(classMask(cells, WHITE, true), classMask(cells, BLACK, true)),
            classMask(cells, EMPTY, false),
            classMask(cells, EMPTY, true),
            cells.mapIndexedNotNull { i, cell -> cell.piece?.lowercaseChar()?.let { i to it } }.toMap(),
        )

        val supportedCount get() = (supported.white or supported.black or supportedEmpty).countOneBits()
        fun supportedMismatches(placed: Occupancy) = mismatchBits(placed, supported, supportedEmpty).countOneBits()
        fun strongMismatches(placed: Occupancy) = mismatchBits(placed, strong, strongEmpty).countOneBits()

        fun fits(original: Occupancy, placed: Occupancy): Boolean {
            if (strongMismatches(placed) != 0) return false
            val changed = (original.white xor placed.white) or (original.black xor placed.black)
            if (changed == 0L) return false
            val agreeing = (placed.white and supported.white) or (placed.black and supported.black) or
                (placed.empty and supportedEmpty)
            return changed and agreeing == changed
        }

        fun accept(original: Occupancy, placed: Occupancy, moves: List<String>): Candidate? =
            if (fits(original, placed)) acceptPromotions(moves) else null

        fun acceptPromotions(moves: List<String>): Candidate? {
            var needsPieceType = false
            for ((ply, uci) in moves.withIndex()) {
                if (uci.length == 4) continue
                val index = (uci[3] - '1') * 8 + (uci[2] - 'a')
                val capturedNext = moves.getOrNull(ply + 1)?.substring(2, 4) == uci.substring(2, 4)
                val recognized = if (capturedNext) null else pieces[index]
                if (recognized == null) needsPieceType = true
                else if (recognized != uci[4]) return null
            }
            return Candidate(moves, needsPieceType)
        }

        private fun mismatchBits(placed: Occupancy, observed: Occupancy, observedEmpty: Long): Long =
            (observed.white and placed.white.inv()) or (observed.black and placed.black.inv()) or
                (observedEmpty and placed.empty.inv())
    }

    private data class Candidate(val moves: List<String>, val needsPieceType: Boolean)
    private data class Evaluation(
        val fen: String,
        val evidence: Evidence,
        val looksStill: Boolean,
        val matches: List<Candidate>,
    )
    private data class Pending(val fen: String, val moves: List<String>, val firstMs: Long, val lastMs: Long, val frames: Int)

    private companion object {
        const val WHITE = 1
        const val BLACK = 2
        const val EMPTY = 0
        const val MIN_VISIBLE_CELLS = 40
        const val MAX_CELLS_A_MOVE_CHANGES = 4
        const val MAX_TWO_PLY_EVALUATIONS = 4_096
        const val MAX_ALTERNATIVES = 6
        const val MAX_FRAME_GAP_MS = 800L
        const val CASTLING_ROOK_HOLD_MS = 650L

        fun classMask(cells: List<CellEvidence>, kind: Int, strong: Boolean): Long {
            var mask = 0L
            val minimum = if (strong) 0.67f else 0.49f
            val margin = if (strong) 0.24f else 0.13f
            cells.forEachIndexed { index, cell ->
                val (probability, competing) = when (kind) {
                    WHITE -> cell.white to maxOf(cell.empty, cell.black)
                    BLACK -> cell.black to maxOf(cell.empty, cell.white)
                    else -> cell.empty to maxOf(cell.white, cell.black)
                }
                if (probability >= minimum && probability - competing >= margin) mask = mask or (1L shl index)
            }
            return mask
        }
    }
}
