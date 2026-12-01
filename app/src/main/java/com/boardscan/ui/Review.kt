package com.boardscan.ui

import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.boardscan.BoardScanModel
import com.boardscan.ModelState
import com.boardscan.chess.ChessPosition
import com.boardscan.data.Dispute
import com.boardscan.engine.AnalysisPoint
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun Review(ui: ModelState, model: BoardScanModel, onShare: () -> Unit) {
    val entry = ui.game ?: return
    var ply by remember(entry.id, ui.moves.size) { mutableIntStateOf(ui.moves.size) }
    var selectedIssue by remember { mutableStateOf<Dispute?>(null) }
    var videoTime by remember { mutableStateOf<Long?>(null) }
    var showExport by remember { mutableStateOf(false) }
    var editResult by remember { mutableStateOf(false) }
    var flipped by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    fun select(value: Int) { ply = value.coerceIn(0, ui.moves.size) }

    val position = remember(entry.initialFen, ui.moves, ply) {
        if (ply == 0) ChessPosition.parse(entry.initialFen)
        else ChessPosition.parse(ui.moves[ply - 1].fenAfter)
    }
    val point = ui.analysis?.points?.getOrNull(ply)

    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Header(if (ui.analysis == null) "Итог партии" else "Разбор партии", model::home)
        ui.notice?.let { message ->
            GlassPanel(Modifier.fillMaxWidth()) {
                Text(message, color = Foreground)
                TextButton(onClick = model::dismissNotice) { Text("Понятно") }
            }
        }
        GlassPanel(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Mono("РЕЗУЛЬТАТ")
                    Text(resultLabel(entry.result), color = Foreground, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                }
                Action("Изменить", { editResult = true }, primary = false)
            }
        }
        ChessBoard(position.cells, Modifier.fillMaxWidth(), flipped, ui.moves.getOrNull(ply - 1)?.uci)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Action("Назад", { select(ply - 1) }, Modifier.weight(1f), icon = "back", primary = false, enabled = ply > 0)
            Action("Вперёд", { select(ply + 1) }, Modifier.weight(1f), icon = "next", primary = false, enabled = ply < ui.moves.size)
            Action("Поворот", { flipped = !flipped }, Modifier.weight(1f), primary = false)
        }
        if (entry.video != null) {
            val time = ui.moves.getOrNull(ply - 1)?.timestampMs ?: 0L
            Action("Видео · ${timeLabel(time)}", { videoTime = time }, Modifier.fillMaxWidth(), icon = "video", primary = false)
        }
        if (ui.analysis == null) {
            Action("Разобрать партию", model::analyze, Modifier.fillMaxWidth(), icon = "graph",
                enabled = ui.analysisProgress == null)
            ui.analysisProgress?.let { (done, total) ->
                LinearProgressIndicator(progress = { done.toFloat() / total.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth())
                Mono("STOCKFISH · $done / $total")
            }
            ui.analysisError?.let { Text(it, color = Color(0xFFFFABB2)) }
        } else {
            GlassPanel(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Оценка позиции", color = Foreground, fontWeight = FontWeight.SemiBold)
                    if (point != null) Mono(formatScore(point), Blue)
                }
                ScoreGraph(ui.analysis.points, ply, ::select)
                if (point?.bestMove != null) Text(
                    "Лучший ход · ${san(position, point.bestMove)}", color = Foreground, fontSize = 14.sp,
                )
                if (!point?.principalVariation.isNullOrEmpty()) {
                    Text("Вариант · ${variation(position, point!!.principalVariation)}",
                        color = Secondary, fontSize = 13.sp)
                }
            }
            if (ui.analysis.keyMoments.isNotEmpty()) {
                Text("Ключевые моменты", color = Foreground, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                for (moment in ui.analysis.keyMoments) {
                    val before = ui.moves.getOrNull(moment.ply - 2)?.fenAfter ?: entry.initialFen
                    val base = remember(before) { ChessPosition.parse(before) }
                    GlassPanel(Modifier.fillMaxWidth().clip(RoundedCornerShape(21.dp)).clickable { select(moment.ply - 1) }) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Полуход ${moment.ply} · ${san(base, moment.playedMove)}",
                                color = Foreground, fontWeight = FontWeight.SemiBold)
                            Mark("next", Blue, Modifier.size(20.dp))
                        }
                        moment.recommendedMove?.let { Text("Рекомендация · ${san(base, it)}", color = Secondary, fontSize = 13.sp) }
                        if (moment.continuation.isNotEmpty()) Text(
                            variation(base, moment.continuation), color = Secondary, fontSize = 13.sp,
                        )
                    }
                }
            }
        }
        if (ui.disputes.isNotEmpty()) {
            GlassPanel(Modifier.fillMaxWidth()) {
                Text("Спорные моменты", color = Foreground, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                for (issue in ui.disputes) Action("Ход ${issue.index + 1} · ${timeLabel(issue.timestampMs)}",
                    { select(issue.index); selectedIssue = issue }, Modifier.fillMaxWidth(), primary = false)
            }
        }
        Action("Поделиться PGN", { if (ui.disputes.isEmpty()) onShare() else showExport = true },
            Modifier.fillMaxWidth(), icon = "share", primary = false)
        if (ui.moves.isNotEmpty()) GlassPanel(Modifier.fillMaxWidth()) {
            Text("Все ходы", color = Foreground, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            for ((index, move) in ui.moves.withIndex()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        MoveLine(index, move) {
                            select(index + 1)
                            if (entry.video != null) videoTime = move.timestampMs
                        }
                    }
                    TextButton(onClick = { selectedIssue = Dispute(index, move.timestampMs) }) { Text("Исправить") }
                }
            }
        }
        Action("Добавить пропущенный ход", {
            selectedIssue = Dispute(ui.moves.size, ui.moves.lastOrNull()?.timestampMs ?: 0L)
        }, Modifier.fillMaxWidth(), primary = false)
    }
    selectedIssue?.let { issue ->
        val start = ChessPosition.parse(ui.moves.getOrNull(issue.index - 1)?.fenAfter ?: entry.initialFen)
        RepairDialog(issue, start, { selectedIssue = null }) { selection ->
            model.correct(issue, selection).also { if (it == null) selectedIssue = null }
        }
    }
    if (showExport) AlertDialog(
        onDismissRequest = { showExport = false }, title = { Text("Остались спорные ходы") },
        text = { Text("В PGN попадут подтверждённые ходы. Спорные моменты можно исправить в разборе.") },
        confirmButton = { TextButton(onClick = { showExport = false; onShare() }) { Text("Поделиться PGN") } },
        dismissButton = { TextButton(onClick = { showExport = false }) { Text("Вернуться") } },
    )
    if (editResult) EndDialog({ editResult = false }) { result -> model.finish(result); editResult = false }
    val video = entry.video
    videoTime?.let { time -> if (video != null) Playback(video, time) { videoTime = null } }
}

@Composable
private fun ScoreGraph(points: List<AnalysisPoint>, ply: Int, onPly: (Int) -> Unit) {
    val currentChange by rememberUpdatedState(onPly)
    Canvas(
        Modifier.fillMaxWidth().height(106.dp)
            .background(Color(0xFF0C111E), RoundedCornerShape(12.dp))
            .semantics { contentDescription = "График преимущества Stockfish. Выбран полуход $ply" }
            .pointerInput(points.size) {
                detectTapGestures { tap ->
                    currentChange(((tap.x / size.width) * (points.size - 1)).roundToInt())
                }
            },
    ) {
        if (points.isEmpty()) return@Canvas
        val inset = 8.dp.toPx()
        fun x(index: Int) = inset + (size.width - inset * 2) * index / (points.size - 1).coerceAtLeast(1)
        fun y(value: Float) = size.height / 2 - value.coerceIn(-9f, 9f) * (size.height - inset * 2) / 18f
        for (value in listOf(-6f, 0f, 6f)) drawLine(
            Line, Offset(inset, y(value)), Offset(size.width - inset, y(value)), if (value == 0f) 2f else 1f,
        )
        val path = Path()
        for ((index, point) in points.withIndex()) {
            val pointY = y(point.whiteScore.graphValue)
            if (index == 0) path.moveTo(x(index), pointY) else path.lineTo(x(index), pointY)
        }
        drawPath(path, Blue, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        points.getOrNull(ply)?.let {
            val x = x(ply)
            drawLine(Blue.copy(alpha = .35f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
            drawCircle(Foreground, 4.dp.toPx(), Offset(x, y(it.whiteScore.graphValue)))
        }
    }
}

@Composable
private fun RepairDialog(issue: Dispute, position: ChessPosition, close: () -> Unit, save: (List<String>) -> String?) {
    var text by remember(issue) { mutableStateOf("") }
    var error by remember(issue) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = close, title = { Text("Ход ${issue.index + 1}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (line in issue.alternatives) Action(
                    variation(position, line), { error = save(line) }, Modifier.fillMaxWidth(), primary = false,
                )
                OutlinedTextField(text, { text = it; error = null }, label = { Text("Укажите ход") },
                    placeholder = { Text("e2e4") }, singleLine = true, isError = error != null,
                    supportingText = { Text(error ?: "Начальная и конечная клетки. Для превращения добавьте q, r, b или n.") })
            }
        },
        confirmButton = {
            TextButton(onClick = { error = save(listOf(text)) }, enabled = text.isNotBlank()) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Отмена") } },
    )
}

@Composable
private fun Playback(video: String, time: Long, close: () -> Unit) {
    var error by remember(video) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close, title = { Text("Видео · ${timeLabel(time)}") },
        text = {
            if (error) Text("Не удалось открыть видеозапись.")
            else AndroidView(factory = { context ->
                VideoView(context).apply {
                    val media = MediaController(context)
                    media.setAnchorView(this)
                    setMediaController(media)
                    setOnErrorListener { _, _, _ -> error = true; true }
                    setOnPreparedListener { player ->
                        player.seekTo(time.coerceAtMost(player.duration.toLong()).coerceAtLeast(0).toInt())
                        start()
                    }
                    setVideoURI(if (video.startsWith("/")) Uri.fromFile(File(video)) else Uri.parse(video))
                }
            }, modifier = Modifier.fillMaxWidth().height(218.dp), onRelease = { it.stopPlayback() })
        },
        confirmButton = { TextButton(onClick = close) { Text("Готово") } },
    )
}

private fun san(position: ChessPosition, move: String) = runCatching { position.san(move) }.getOrDefault(move)

private fun variation(start: ChessPosition, moves: List<String>): String {
    var position = start
    val notation = mutableListOf<String>()
    for (move in moves.take(8)) {
        notation += san(position, move)
        position = runCatching { position.after(move) }.getOrElse { break }
    }
    return notation.joinToString(" ")
}

private fun formatScore(point: AnalysisPoint): String = point.whiteScore.mateIn?.let { "Мат $it" }
    ?: String.format(java.util.Locale.US, "%+.2f", (point.whiteScore.centipawns ?: 0) / 100f)
