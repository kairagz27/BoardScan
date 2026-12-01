package com.boardscan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.boardscan.BoardInput
import com.boardscan.BoardScanModel
import com.boardscan.CaptureStage
import com.boardscan.ModelState
import com.boardscan.chess.GameMove

@Composable
internal fun CaptureScreen(ui: ModelState, model: BoardScanModel) {
    val state = ui.capture
    val live = state.stage == CaptureStage.Live
    var editing by remember { mutableStateOf<Int?>(null) }
    var end by remember { mutableStateOf(false) }
    var leave by remember { mutableStateOf(false) }
    var flipped by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    LaunchedEffect(live) { scroll.scrollTo(0) }
    LaunchedEffect(ui.stableFrameClock) {
        ui.stableFrameClock?.let { clock ->
            withFrameNanos { }
            model.positionDisplayed(clock)
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 23.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val title = when {
            live -> "Живая партия"
            state.stage == CaptureStage.Realign -> "Восстановление"
            state.video != null -> "Импорт видео"
            else -> "Настройка камеры"
        }
        Header(title, { if (ui.game != null) leave = true else model.home() })
        if (live) {
            ChessBoard(ui.position.cells, Modifier.fillMaxWidth(), flipped, ui.moves.lastOrNull()?.uci)
        }
        GlassPanel(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val normal = state.status == "Доска в кадре" || state.status == "Следим за доской"
                Box(Modifier.size(7.dp).background(if (normal) Good else Blue, CircleShape))
                Text(state.status, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    color = Foreground, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                if (live && state.video == null && state.record) Mono("● REC", Color(0xFFFF9FA7))
            }
            if (live) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Mono(if (ui.position.whiteToMove) "ХОД БЕЛЫХ" else "ХОД ЧЁРНЫХ")
                    ui.latencyMs?.let { Mono("$it мс", Good) }
                }
            }
        }
        CameraSurface(
            state, model,
            Modifier.fillMaxWidth().then(if (live) Modifier.height(104.dp) else Modifier.aspectRatio(1.22f)),
        )
        state.error?.let { Text(it, color = Color(0xFFFFABB2), fontSize = 14.sp) }
        if (live) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.video == null) Action("Разметка", model::realign, Modifier.weight(1f), icon = "scan", primary = false)
                Action("Повернуть", { flipped = !flipped }, Modifier.weight(1f), icon = "rotate", primary = false)
            }
            if (ui.moves.isNotEmpty()) GlassPanel(Modifier.fillMaxWidth()) {
                Text("Ходы", color = Foreground, fontWeight = FontWeight.SemiBold)
                val lastByPair = ui.moves.withIndex().toList().takeLast(6)
                lastByPair.forEach { (index, move) -> MoveLine(index, move) }
            }
            Action("Завершить партию", { end = true }, Modifier.fillMaxWidth(), icon = "check")
        } else {
            if (state.calibration == null) {
                Action(if (state.mode == BoardInput.Corners) "Автопоиск границ" else "Указать углы вручную",
                    { model.input(if (state.mode == BoardInput.Corners) BoardInput.Auto else BoardInput.Corners) },
                    Modifier.fillMaxWidth(), icon = "scan", primary = false)
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("Указать a1", { model.input(BoardInput.A1) }, Modifier.weight(1f), icon = "scan", primary = false)
                    Action("Повернуть", model::rotate, Modifier.weight(1f), icon = "rotate", primary = false)
                }
                TextButton(onClick = { model.input(BoardInput.Corners) }) { Text("Разметить углы заново") }
            }

            if (state.stage == CaptureStage.Setup) {
                Text("Начальная позиция", color = Foreground, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(state.standard, { model.standard(true) }, label = { Text("Стандартная") })
                    FilterChip(!state.standard, { model.standard(false) }, label = { Text("Произвольная") })
                }
                if (!state.standard) {
                    ChessBoard(state.cells, Modifier.fillMaxWidth(), selected = editing, onSquare = { editing = it },
                        compact = true, detectedColors = state.detectedColors)
                    val unconfirmed = state.detectedColors.keys.count { state.cells[it] == '.' }
                    Text(
                        if (unconfirmed > 0) "Кружки обозначают фигуры, тип которых нужно указать."
                        else "Коснитесь клетки, чтобы изменить фигуру.",
                        color = Secondary, fontSize = 13.sp,
                    )
                    GlassPanel(Modifier.fillMaxWidth()) {
                        Text("Чей ход", color = Foreground, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(state.white, { model.side(true) }, label = { Text("Белые") })
                            FilterChip(!state.white, { model.side(false) }, label = { Text("Чёрные") })
                        }
                        Text("Права рокировки", color = Foreground, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (right in "KQkq") {
                                val explanation = when (right) {
                                    'K' -> "Белые, короткая рокировка"
                                    'Q' -> "Белые, длинная рокировка"
                                    'k' -> "Чёрные, короткая рокировка"
                                    else -> "Чёрные, длинная рокировка"
                                }
                                FilterChip(right in state.castle, { model.castle(right) },
                                    label = { Text(right.toString()) },
                                    modifier = Modifier.semantics { contentDescription = explanation })
                            }
                        }
                        OutlinedTextField(
                            state.enPassant, model::enPassant, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            label = { Text("Клетка взятия на проходе") },
                            supportingText = { Text("Оставьте пустой, если взятие недоступно") },
                        )
                    }
                }
                if (state.video == null) GlassPanel(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Сохранять видео", color = Foreground, fontWeight = FontWeight.SemiBold)
                            Text("Таймкоды откроют кадры партии", color = Secondary, fontSize = 12.sp)
                        }
                        Switch(state.record, model::record)
                    }
                }
            }
            Action(if (state.stage == CaptureStage.Realign) "Продолжить партию" else "Начать партию",
                model::start, Modifier.fillMaxWidth(), icon = "check",
                enabled = state.calibration != null && state.orientationReady && state.visionReady)
        }
    }
    if (end || leave) EndDialog(
        onDismiss = { end = false; leave = false },
        onChoose = { result -> end = false; leave = false; model.finish(result) },
    )
    editing?.let { square ->
        PieceDialog(square, { editing = null }) { piece ->
            model.piece(square, piece)
            editing = null
        }
    }
}

@Composable
internal fun EndDialog(onDismiss: () -> Unit, onChoose: (String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Завершить партию") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Action("Победа белых", { onChoose("1-0") }, Modifier.fillMaxWidth(), primary = false)
            Action("Победа чёрных", { onChoose("0-1") }, Modifier.fillMaxWidth(), primary = false)
            Action("Ничья", { onChoose("1/2-1/2") }, Modifier.fillMaxWidth(), primary = false)
            Action("Сохранить без результата", { onChoose("*") }, Modifier.fillMaxWidth(), primary = false)
        } },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Продолжить игру") } },
    )
}

@Composable
private fun PieceDialog(index: Int, dismiss: () -> Unit, pick: (Char) -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss, title = { Text("Клетка ${squareName(index)}") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            for (set in listOf("PNBRQK", "pnbrqk")) Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                for (piece in set) Box(
                    Modifier.weight(1f).height(47.dp).clickable { pick(piece) }
                        .semantics { contentDescription = pieceLabel(piece) },
                    contentAlignment = Alignment.Center,
                ) { Piece(piece, Modifier.size(34.dp)) }
            }
            Action("Очистить клетку", { pick('.') }, Modifier.fillMaxWidth(), primary = false)
        } },
        confirmButton = { TextButton(onClick = dismiss) { Text("Готово") } },
    )
}

@Composable
internal fun MoveLine(index: Int, move: GameMove, click: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (click == null) Modifier else Modifier.heightIn(min = 44.dp).clickable(onClick = click))
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Mono("${index + 1}", modifier = Modifier.width(30.dp))
        Text(move.san, Modifier.weight(1f), color = Foreground, fontWeight = FontWeight.Medium)
        Mono(timeLabel(move.timestampMs), if (click == null) Secondary else Blue)
    }
}

internal fun timeLabel(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0L) / 1_000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
