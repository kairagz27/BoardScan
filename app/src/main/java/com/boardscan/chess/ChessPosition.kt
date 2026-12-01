package com.boardscan.chess

import com.github.bhlangonijr.chesslib.Board
import com.github.bhlangonijr.chesslib.Side
import com.github.bhlangonijr.chesslib.Square
import com.github.bhlangonijr.chesslib.move.Move
import com.github.bhlangonijr.chesslib.move.MoveList
import java.util.Locale

const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

class ChessPosition private constructor(private val board: Board) {
    val fen: String = board.fen
    val cells: List<Char> = board.boardToArray().take(64).map { it.fenSymbol.single() }
    val whiteToMove: Boolean = board.sideToMove == Side.WHITE

    private val movesByUci: Map<String, Move> by lazy { board.legalMoves().associateBy(Move::toString) }
    val legalMoves: List<String> by lazy { movesByUci.keys.toList() }
    val result: String by lazy {
        when {
            movesByUci.isNotEmpty() -> "*"
            !board.isKingAttacked -> "1/2-1/2"
            whiteToMove -> "0-1"
            else -> "1-0"
        }
    }

    fun after(uci: String): ChessPosition {
        val move = legalMove(uci)
        val next = scratchBoard()
        check(next.doMove(move))
        return ChessPosition(next)
    }

    fun san(uci: String): String = MoveList(fen).apply { add(legalMove(uci)) }.toSanArray().single()

    internal fun scratchBoard() = Board().apply { loadFromFen(this@ChessPosition.fen) }

    private fun legalMove(uci: String): Move = requireNotNull(movesByUci[uci.trim().lowercase(Locale.ROOT)]) {
        "Недопустимый ход: $uci"
    }

    companion object {
        fun parse(fen: String): ChessPosition {
            val fields = fen.trim().split(Regex("\\s+"))
            require(fields.size == 6) { "Позиция FEN должна содержать шесть полей" }
            val ranks = fields[0].split('/')
            require(ranks.size == 8 && ranks.all { rank ->
                rank.all { it in '1'..'8' || it in "PNBRQKpnbrqk" } &&
                    rank.sumOf { if (it in '1'..'8') it.digitToInt() else 1 } == 8
            }) { "В позиции должно быть восемь рядов по восемь клеток" }
            require(fields[1] == "w" || fields[1] == "b") { "Укажите, чей ход" }
            val castles = fields[2]
            require(castles == "-" || castles.isNotEmpty() && castles.matches(Regex("K?Q?k?q?"))) {
                "Проверьте права белых и чёрных на рокировку"
            }
            val enPassant = fields[3]
            require(enPassant == "-" || enPassant.matches(Regex("[a-h][36]"))) {
                "Проверьте клетку взятия на проходе"
            }
            val halfMoveCount = fields[4].toIntOrNull()
            val moveNumber = fields[5].toIntOrNull()
            require(halfMoveCount != null && halfMoveCount >= 0 && moveNumber != null && moveNumber >= 1) {
                "Проверьте номер хода и счётчик полуходов"
            }

            val board = Board().apply { loadFromFen(fields.joinToString(" ")) }
            val position = ChessPosition(board)
            position.validatePieces(castles, enPassant, halfMoveCount)
            return position
        }

        fun fromCells(
            cells: List<Char>,
            whiteToMove: Boolean,
            castling: String = "-",
            enPassant: String = "-",
            halfMoveCount: Int = 0,
            moveNumber: Int = 1,
        ): ChessPosition {
            require(cells.size == 64 && cells.all { it in ".PNBRQKpnbrqk" }) { "Проверьте фигуры на доске" }
            val placement = (7 downTo 0).joinToString("/") { rank ->
                cells.subList(8 * rank, 8 * rank + 8).joinToString("")
                    .replace(Regex("\\.+")) { it.value.length.toString() }
            }
            val side = if (whiteToMove) "w" else "b"
            return parse("$placement $side $castling $enPassant $halfMoveCount $moveNumber")
        }
    }

    private fun validatePieces(castles: String, enPassant: String, halfMoveCount: Int) {
        require(cells.count { it == 'K' } == 1 && cells.count { it == 'k' } == 1) {
            "На доске должно быть по одному королю каждого цвета"
        }
        require(cells.take(8).none { it.equals('p', ignoreCase = true) } &&
            cells.takeLast(8).none { it.equals('p', ignoreCase = true) }) {
            "Пешки не могут оставаться на первой и восьмой горизонталях"
        }
        require(cells.count(Char::isUpperCase) <= 16 && cells.count(Char::isLowerCase) <= 16 &&
            cells.count { it == 'P' } <= 8 && cells.count { it == 'p' } <= 8) {
            "На доске слишком много фигур одного цвета"
        }
        require(('K' !in castles || cells[4] == 'K' && cells[7] == 'R') &&
            ('Q' !in castles || cells[4] == 'K' && cells[0] == 'R') &&
            ('k' !in castles || cells[60] == 'k' && cells[63] == 'r') &&
            ('q' !in castles || cells[60] == 'k' && cells[56] == 'r')) {
            "Для указанных прав рокировки король и ладья должны стоять на исходных клетках"
        }
        if (enPassant != "-") {
            val target = squareIndex(enPassant)
            val direction = if (whiteToMove) 8 else -8
            val rank = if (whiteToMove) '6' else '3'
            val pawn = if (whiteToMove) 'p' else 'P'
            require(enPassant[1] == rank && cells[target] == '.' &&
                cells[target - direction] == pawn && cells[target + direction] == '.' && halfMoveCount == 0) {
                "Для взятия на проходе нужна пешка, только что прошедшая две клетки"
            }
        }
        val sideNotMoving = board.sideToMove.flip()
        require(board.squareAttackedBy(board.getKingSquare(sideNotMoving), board.sideToMove) == 0L) {
            "Король стороны, которая только что ходила, находится под шахом"
        }
    }
}

private fun squareIndex(name: String): Int = Square.valueOf(name.uppercase(Locale.ROOT)).ordinal
