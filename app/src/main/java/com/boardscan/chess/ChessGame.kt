package com.boardscan.chess

import java.util.Locale

data class GameMove(val uci: String, val san: String, val timestampMs: Long, val fenAfter: String)

class ChessGame(initialFen: String = START_FEN) {
    private val startingPosition = ChessPosition.parse(initialFen)
    val initialFen: String = startingPosition.fen
    var position: ChessPosition = startingPosition
        private set

    private val recordedMoves = mutableListOf<GameMove>()
    val moves: List<GameMove> get() = recordedMoves.toList()

    private var declaredResult = "*"
    var result: String
        get() = position.result.takeUnless { it == "*" } ?: declaredResult
        set(value) {
            require(value in listOf("*", "1-0", "0-1", "1/2-1/2")) { "Выберите корректный результат партии" }
            declaredResult = value
        }

    fun play(uci: String, timestampMs: Long): GameMove {
        require(result == "*") { "Партия уже завершена" }
        val (move, next) = record(position, uci, timestampMs)
        recordedMoves.add(move)
        position = next
        return move
    }

    fun correct(halfMoveIndex: Int, uci: String): List<GameMove> = replace(halfMoveIndex, listOf(uci))

    /** Replaces one half-move (or extends an ended game) and returns the suffix that can no longer replay. */
    fun replace(halfMoveIndex: Int, moves: List<String>, timestampMs: Long? = null): List<GameMove> {
        require(halfMoveIndex in 0..recordedMoves.size && moves.isNotEmpty()) { "Выберите ход для исправления" }
        val prefix = recordedMoves.take(halfMoveIndex).toMutableList()
        val previous = prefix.lastOrNull()
        val old = recordedMoves.getOrNull(halfMoveIndex)
        val timestamp = (timestampMs ?: old?.timestampMs ?: 0L).coerceAtLeast(previous?.timestampMs ?: 0L)
        var revised = previous?.let { ChessPosition.parse(it.fenAfter) } ?: startingPosition

        for (uci in moves) {
            val (replacement, next) = record(revised, uci, timestamp)
            prefix.add(replacement)
            revised = next
        }

        val suffix = recordedMoves.drop(halfMoveIndex + 1)
        for (prior in suffix) {
            if (revised.result != "*" || prior.uci !in revised.legalMoves) break
            val (replayed, next) = record(revised, prior.uci, prior.timestampMs.coerceAtLeast(timestamp))
            prefix.add(replayed)
            revised = next
        }
        val replayedCount = prefix.size - halfMoveIndex - moves.size
        recordedMoves.clear()
        recordedMoves.addAll(prefix)
        position = revised
        return suffix.drop(replayedCount)
    }

    fun pgn(): String = buildString {
        appendLine("[Event \"BoardScan\"]")
        appendLine("[Site \"?\"]")
        appendLine("[Date \"????.??.??\"]")
        appendLine("[Round \"?\"]")
        appendLine("[White \"?\"]")
        appendLine("[Black \"?\"]")
        appendLine("[Result \"$result\"]")
        if (initialFen != START_FEN) {
            appendLine("[SetUp \"1\"]")
            appendLine("[FEN \"$initialFen\"]")
        }
        appendLine()

        var number = initialFen.substringAfterLast(' ').toInt()
        var white = startingPosition.whiteToMove
        val turns = buildList {
            for ((index, move) in recordedMoves.withIndex()) {
                if (white) {
                    add("$number. " + move.san)
                } else {
                    if (index == 0) add("$number... " + move.san)
                    else add(removeAt(lastIndex) + " " + move.san)
                    number++
                }
                white = !white
            }
            add(result)
        }
        var width = 0
        for (turn in turns) {
            if (width > 0 && width + 1 + turn.length > 76) {
                appendLine()
                width = 0
            }
            if (width > 0) {
                append(' ')
                width++
            }
            append(turn)
            width += turn.length
        }
        appendLine()
    }

    private fun record(start: ChessPosition, input: String, timestampMs: Long): Pair<GameMove, ChessPosition> {
        require(timestampMs >= 0) { "Таймкод хода не может быть отрицательным" }
        val uci = input.trim().lowercase(Locale.ROOT)
        val next = start.after(uci)
        return GameMove(uci, start.san(uci), timestampMs, next.fen) to next
    }
}
