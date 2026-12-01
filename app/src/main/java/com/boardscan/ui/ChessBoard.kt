package com.boardscan.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val StartCells = "RNBQKBNRPPPPPPPP................................pppppppprnbqkbnr".toList()
private val LightSquare = Color(0xFFECEEF2)
private val DarkSquare = Color(0xFF464B55)

internal fun squareName(index: Int) = "${'a' + index % 8}${1 + index / 8}"

@Composable
internal fun ChessBoard(
    cells: List<Char>,
    modifier: Modifier = Modifier,
    flipped: Boolean = false,
    lastMove: String? = null,
    selected: Int? = null,
    onSquare: ((Int) -> Unit)? = null,
    compact: Boolean = false,
    detectedColors: Map<Int, Boolean> = emptyMap(),
) {
    val animation = remember { Animatable(1f) }
    val destination = lastMove?.takeIf { it.length >= 4 }?.let {
        (it[3] - '1') * 8 + (it[2] - 'a')
    }
    val source = lastMove?.takeIf { it.length >= 4 }?.let {
        (it[1] - '1') * 8 + (it[0] - 'a')
    }
    LaunchedEffect(lastMove) {
        if (source != null && destination != null) {
            animation.snapTo(0f)
            animation.animateTo(1f, tween(210))
        } else animation.snapTo(1f)
    }
    val shape = RoundedCornerShape(if (compact) 11.dp else 13.dp)
    val rankWidth = if (compact) 16.dp else 18.dp
    BoxWithConstraints(modifier) {
      val boardSide = maxWidth - rankWidth
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().height(boardSide), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(rankWidth).fillMaxHeight(), verticalArrangement = Arrangement.SpaceAround) {
                for (row in 0..7) Text(if (flipped) "${row + 1}" else "${8 - row}",
                    color = Secondary,
                    fontFamily = FontFamily.Monospace, fontSize = 10.sp)
            }
            BoxWithConstraints(
                Modifier.weight(1f).aspectRatio(1f).shadow(12.dp, shape)
                    .clip(shape).background(DarkSquare).border(1.dp, Color(0xFF727986), shape),
            ) {
                val cellDp = maxWidth / 8
                fun index(row: Int, col: Int) = if (flipped) row * 8 + 7 - col else (7 - row) * 8 + col
                fun row(i: Int) = if (flipped) i / 8 else 7 - i / 8
                fun col(i: Int) = if (flipped) 7 - i % 8 else i % 8
                Canvas(Modifier.fillMaxSize()) {
                    val cell = size.width / 8
                    for (rowIndex in 0..7) for (columnIndex in 0..7) {
                        val id = index(rowIndex, columnIndex)
                        val top = Offset(columnIndex * cell, rowIndex * cell)
                        val square = if ((rowIndex + columnIndex) % 2 == 0) LightSquare else DarkSquare
                        drawRect(square, top, Size(cell, cell))
                        if (id == destination || id == source || id == selected) {
                            drawRect(if (id == selected) Color(0x776A9AFF) else Color(0x664879D6), top,
                                Size(cell, cell))
                            if (id == selected) drawRect(Blue, top + Offset(1f, 1f), Size(cell - 2, cell - 2),
                                style = Stroke(2f))
                        }
                        val piece = cells.getOrNull(id) ?: '.'
                        if (piece != '.' && id != destination) renderPiece(piece, top, cell)
                        if (piece == '.') detectedColors[id]?.let { white ->
                            val center = top + Offset(cell * .5f, cell * .5f)
                            drawCircle(if (white) LightSquare else Color(0xFF22242B), cell * .15f, center)
                            drawCircle(Blue, cell * .15f, center, style = Stroke(cell * .045f))
                        }
                    }
                    if (destination != null && source != null) {
                        val piece = cells.getOrNull(destination) ?: '.'
                        if (piece != '.') {
                            val t = animation.value
                            val x = (col(source) + (col(destination) - col(source)) * t) * cell
                            val y = (row(source) + (row(destination) - row(source)) * t) * cell
                            renderPiece(piece, Offset(x, y), cell)
                        }
                    }
                }
                Column {
                    for (r in 0..7) Row {
                        for (c in 0..7) {
                            val i = index(r, c)
                            val piece = cells.getOrNull(i) ?: '.'
                            val detected = detectedColors[i]
                            val label = if (piece == '.' && detected != null) {
                                if (detected) "белая фигура, тип не указан" else "чёрная фигура, тип не указан"
                            } else pieceLabel(piece)
                            val description = "${squareName(i)}, $label"
                            Box(Modifier.size(cellDp).then(
                                if (onSquare != null) Modifier.clickable { onSquare(i) }
                                    .semantics { contentDescription = description }
                                else Modifier,
                            ))
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = rankWidth, top = 4.dp)) {
            for (col in 0..7) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text((if (flipped) 'h' - col else 'a' + col).toString(), color = Secondary,
                    fontFamily = FontFamily.Monospace, fontSize = 10.sp)
            }
        }
      }
    }
}

internal fun pieceLabel(piece: Char): String {
  val name = when (piece.uppercaseChar()) {
    'P' -> "пешка"
    'N' -> "конь"
    'B' -> "слон"
    'R' -> "ладья"
    'Q' -> "ферзь"
    'K' -> "король"
    else -> return "пустая клетка"
  }
  return if (piece.isUpperCase()) "белые, $name" else "чёрные, $name"
}

@Composable
internal fun Piece(piece: Char, modifier: Modifier = Modifier) {
    Canvas(modifier) { renderPiece(piece, Offset.Zero, size.minDimension) }
}

private fun DrawScope.renderPiece(piece: Char, top: Offset, cell: Float) {
    val white = piece.isUpperCase()
    val strokeColor = if (white) Color(0xFF252833) else Color(0xFF13151B)
    val highlight = if (white) Color(0xFFFDFEFF) else Color(0xFF676D77)
    val base = if (white) Color(0xFFC5CAD5) else Color(0xFF30343D)
    val art = silhouette(piece.uppercaseChar())
    val h = cell / 48f
    withTransform({
        translate(top.x, top.y)
        scale(h, h, Offset.Zero)
    }) {
        withTransform({ translate(.6f, 1.8f) }) {
            drawPath(art, Color.Black.copy(alpha = .28f), style = Stroke(2.3f, join = StrokeJoin.Round))
        }
        drawPath(art, Brush.linearGradient(listOf(highlight, base), Offset(12f, 7f), Offset(37f, 44f)))
        drawPath(art, strokeColor, style = Stroke(1.65f, join = StrokeJoin.Round))
        drawLine(if (white) Color(0xFF88909E) else Color(0xFF858C97), Offset(12f, 37.5f), Offset(36f, 37.5f), .95f)
        if (piece.uppercaseChar() == 'N') drawCircle(strokeColor, 1.35f, Offset(19.7f, 18.3f))
        if (piece.uppercaseChar() == 'B') drawLine(strokeColor, Offset(25f, 20.5f), Offset(29f, 13f), 1.55f)
    }
}

private fun silhouette(piece: Char) = Path().apply {
    moveTo(8.5f, 41.5f)
    cubicTo(8.5f, 38f, 10f, 36f, 13f, 34.8f)
    when (piece) {
        'P' -> {
            cubicTo(17f, 31.5f, 19f, 28f, 19.5f, 24f)
            lineTo(16f, 24f); lineTo(16f, 20.7f); lineTo(19.2f, 19f)
            cubicTo(11.6f, 12.2f, 18f, 6f, 24f, 6f)
            cubicTo(30f, 6f, 36.4f, 12.2f, 28.8f, 19f)
            lineTo(32f, 20.7f); lineTo(32f, 24f); lineTo(28.5f, 24f)
            cubicTo(29f, 28f, 31f, 31.5f, 35f, 34.8f)
        }
        'R' -> {
            lineTo(15.4f, 18f); lineTo(11f, 15f); lineTo(10f, 7f); lineTo(16.7f, 7f)
            lineTo(16.7f, 11f); lineTo(20.8f, 11f); lineTo(20.8f, 7f); lineTo(27.2f, 7f)
            lineTo(27.2f, 11f); lineTo(31.3f, 11f); lineTo(31.3f, 7f); lineTo(38f, 7f)
            lineTo(37f, 15f); lineTo(32.6f, 18f); lineTo(35f, 34.8f)
        }
        'N' -> {
            cubicTo(15f, 31f, 28f, 26f, 27f, 20f)
            cubicTo(23f, 22f, 20f, 24f, 15.4f, 23.3f)
            cubicTo(12.5f, 27.5f, 7f, 24.8f, 8.5f, 20.5f)
            lineTo(16.7f, 12.2f); lineTo(18.8f, 6f); lineTo(23.3f, 10f)
            cubicTo(34f, 10f, 39.4f, 20f, 34.8f, 34.8f)
        }
        'B' -> {
            cubicTo(18f, 32f, 21f, 28f, 20f, 26f)
            cubicTo(11f, 23f, 16.6f, 15.7f, 21.7f, 10.5f)
            cubicTo(17.7f, 4.7f, 30.3f, 4.7f, 26.3f, 10.5f)
            cubicTo(31.4f, 15.7f, 37f, 23f, 28f, 26f)
            cubicTo(27f, 28f, 30f, 32f, 35f, 34.8f)
        }
        'Q' -> {
            lineTo(10.2f, 20f)
            cubicTo(3.5f, 20f, 4.4f, 12.3f, 9.1f, 12.3f)
            cubicTo(13.2f, 12.3f, 14.7f, 16.4f, 12.4f, 19f)
            lineTo(19f, 25f); lineTo(18f, 14.6f)
            cubicTo(12f, 13.1f, 14.8f, 6.5f, 19.1f, 6.5f)
            cubicTo(23.3f, 6.5f, 24.6f, 11f, 21.4f, 14.3f)
            lineTo(24f, 22.2f); lineTo(26.6f, 14.3f)
            cubicTo(23.4f, 11f, 24.7f, 6.5f, 28.9f, 6.5f)
            cubicTo(33.2f, 6.5f, 36f, 13.1f, 30f, 14.6f)
            lineTo(29f, 25f); lineTo(35.6f, 19f)
            cubicTo(33.3f, 16.4f, 34.8f, 12.3f, 38.9f, 12.3f)
            cubicTo(43.6f, 12.3f, 44.5f, 20f, 37.8f, 20f)
            lineTo(35f, 34.8f)
        }
        'K' -> {
            cubicTo(15.7f, 31f, 6.6f, 27f, 8.3f, 20.5f)
            cubicTo(9.1f, 15f, 16f, 13.8f, 21.4f, 16.5f)
            lineTo(21.4f, 12f); lineTo(17.7f, 12f); lineTo(17.7f, 8f); lineTo(21.4f, 8f)
            lineTo(21.4f, 4f); lineTo(26.6f, 4f); lineTo(26.6f, 8f); lineTo(30.3f, 8f)
            lineTo(30.3f, 12f); lineTo(26.6f, 12f); lineTo(26.6f, 16.5f)
            cubicTo(32f, 13.8f, 38.9f, 15f, 39.7f, 20.5f)
            cubicTo(41.4f, 27f, 32.3f, 31f, 35f, 34.8f)
        }
    }
    cubicTo(38f, 36f, 39.5f, 38f, 39.5f, 41.5f)
    lineTo(39.5f, 43.2f)
    quadraticTo(24f, 44.7f, 8.5f, 43.2f)
    close()
}
