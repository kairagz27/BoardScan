package com.boardscan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.boardscan.data.GameEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun Home(
    history: List<GameEntity>,
    onCamera: () -> Unit,
    onVideo: () -> Unit,
    onHistory: () -> Unit,
    onOpen: (GameEntity) -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 23.dp),
        verticalArrangement = Arrangement.spacedBy(17.dp),
    ) {
        Spacer(Modifier.height(1.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Wordmark() }
            Action("История", onHistory, icon = "history", primary = false)
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Ваша доска", color = Foreground, fontSize = 36.sp, lineHeight = 41.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = (-1.1).sp)
            Text("Запишите партию с физической доски", color = Secondary, fontSize = 14.sp)
        }
        GlassPanel(Modifier.fillMaxWidth()) {
            ChessBoard(StartCells, Modifier.fillMaxWidth(), compact = true)
        }
        Action("Сканировать доску", onCamera, Modifier.fillMaxWidth(), icon = "scan")
        Action("Импортировать видео", onVideo, Modifier.fillMaxWidth(), icon = "video", primary = false)
        history.firstOrNull()?.let { last ->
            Text("Последняя партия", color = Foreground, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            GameCard(last) { onOpen(last) }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
internal fun History(history: List<GameEntity>, onBack: () -> Unit, onOpen: (GameEntity) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Header("История партий", onBack)
        if (history.isEmpty()) GlassPanel(Modifier.fillMaxWidth()) {
            Text("Сохранённых партий пока нет", color = Foreground, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text("Здесь появятся партии, записанные с камеры или импортированные из видео.", color = Secondary)
        }
        for (game in history) GameCard(game) { onOpen(game) }
    }
}

@Composable
private fun GameCard(game: GameEntity, onClick: () -> Unit) {
    val label = Instant.ofEpochMilli(game.startedAt).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("d MMMM, HH:mm", Locale.forLanguageTag("ru")))
    val shape = RoundedCornerShape(21.dp)
    GlassPanel(Modifier.fillMaxWidth().clip(shape).clickable(role = Role.Button, onClick = onClick)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(43.dp).clip(RoundedCornerShape(12.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF37476B), Color(0xFF1C2437)))),
                contentAlignment = Alignment.Center,
            ) { Mark("board", Blue, Modifier.size(22.dp)) }
            Column(Modifier.weight(1f)) {
                Text(label, color = Foreground, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("Полуходы · ${game.moveCount}", color = Secondary, fontSize = 12.sp)
            }
            Mono(resultLabel(game.result), Blue)
            Mark("next", Secondary, Modifier.size(16.dp))
        }
    }
}

internal fun resultLabel(result: String) = when (result) {
    "1-0" -> "1–0"
    "0-1" -> "0–1"
    "1/2-1/2" -> "½–½"
    else -> "Без результата"
}
