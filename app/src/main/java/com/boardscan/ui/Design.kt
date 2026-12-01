package com.boardscan.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val Ink = Color(0xFF080A0F)
internal val Panel = Color(0xFF15171F)
internal val Foreground = Color(0xFFF6F7FC)
internal val Secondary = Color(0xFFABB3C5)
internal val Blue = Color(0xFF6EA8FF)
internal val Line = Color(0xFF303644)
internal val Good = Color(0xFF80E2AD)

@Composable
internal fun BoardScanTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Blue, onPrimary = Ink, background = Ink, onBackground = Foreground,
            surface = Panel, onSurface = Foreground, surfaceVariant = Color(0xFF252933),
            onSurfaceVariant = Secondary, outline = Line,
        ),
        content = content,
    )
}

@Composable
internal fun Backdrop(welcome: Boolean = false) {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Ink)
        if (welcome) {
            drawRect(Brush.radialGradient(
                0f to Color(0xFF376AEE), .42f to Color(0xFF173DB1), .72f to Color(0xFF101C48),
                1f to Color.Transparent, center = Offset(size.width * .28f, size.height * .25f),
                radius = size.height * .66f,
            ))
            drawRect(Brush.radialGradient(
                0f to Color(0xFFAAC2FF), .23f to Color(0xFF7197FA), .55f to Color(0x554966D8),
                1f to Color.Transparent, center = Offset(size.width * .83f, size.height * .09f),
                radius = size.width * .9f,
            ))
            drawRect(Brush.verticalGradient(
                .19f to Color.Transparent, .57f to Color(0x6B080A0F), .83f to Ink, 1f to Ink,
            ))
        } else {
            drawRect(Brush.radialGradient(
                listOf(Color(0xFF172A52), Color(0xFF0C1325), Color.Transparent),
                center = Offset(size.width * .86f, 0f), radius = size.width * 1.05f,
            ))
        }
    }
}

@Composable
internal fun Action(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: String? = null,
    primary: Boolean = true,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(16.dp)
    val fill = if (primary && enabled) Brush.horizontalGradient(
        0f to Color(0xFF1556E7), .48f to Color(0xFF145EF0), .70f to Color(0xFF306EDB),
        1f to Color(0xFF225DE0),
    ) else Brush.linearGradient(listOf(Color(0xFF242933), Color(0xFF14171E)))
    Box(
        modifier.heightIn(min = 52.dp)
            .then(if (primary && enabled) Modifier.shadow(17.dp, shape, ambientColor = Color(0xFF2862FA),
                spotColor = Color(0xFF3476FF)) else Modifier)
            .clip(shape).background(fill).border(
                1.dp,
                if (primary && enabled) Brush.linearGradient(listOf(Color(0xFF689AFF), Color(0xFF245DF4))) else
                    Brush.linearGradient(listOf(Color(0xFF454C5A), Color(0xFF252933))),
                shape,
            ).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 11.dp),
    ) {
        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Mark(icon, if (enabled) Foreground else Secondary, Modifier.size(19.dp))
            Text(label, color = if (enabled) Foreground else Secondary, fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun GlassPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(21.dp)
    Column(
        modifier.clip(shape).background(Brush.linearGradient(listOf(
            Color(0xFF232733), Color(0xFF161922), Color(0xFF111319),
        ))).border(1.dp, Brush.linearGradient(listOf(Color(0xFF394252), Color(0xFF242833))), shape)
            .padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp), content = content,
    )
}

@Composable
internal fun Mono(text: String, color: Color = Secondary, modifier: Modifier = Modifier) {
    Text(text, modifier, color = color, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium, letterSpacing = 1.05.sp)
}

@Composable
internal fun Header(title: String, onBack: (() -> Unit)? = null, end: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        if (onBack != null) Action("Назад", onBack, icon = "back", primary = false)
        Text(title, Modifier.weight(1f), color = Foreground, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        end()
    }
}

@Composable
internal fun Mark(name: String, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = Stroke(width = 1.65f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, Offset(x1, y1), Offset(x2, y2), s.width, StrokeCap.Round)
        fun poly(vararg pts: Float) {
            drawPath(Path().apply {
                moveTo(pts[0], pts[1])
                var i = 2
                while (i < pts.size) {
                    lineTo(pts[i], pts[i + 1])
                    i += 2
                }
            }, color, style = s)
        }
        scale(size.width / 24f, size.height / 24f, Offset.Zero) {
            when (name) {
                "scan" -> {
                    poly(9f, 3f, 3f, 3f, 3f, 9f); poly(15f, 3f, 21f, 3f, 21f, 9f)
                    poly(3f, 15f, 3f, 21f, 9f, 21f); poly(21f, 15f, 21f, 21f, 15f, 21f)
                    line(6f, 12f, 18f, 12f)
                }
                "board" -> {
                    drawRoundRect(color, Offset(3f, 3f), Size(18f, 18f), CornerRadius(3f), style = s)
                    line(12f, 3f, 12f, 21f); line(3f, 12f, 21f, 12f)
                    drawRect(color.copy(alpha = .33f), Offset(4f, 4f), Size(7f, 7f))
                    drawRect(color.copy(alpha = .33f), Offset(13f, 13f), Size(7f, 7f))
                }
                "history" -> {
                    drawArc(color, -131f, 307f, false, Offset(3f, 3f), Size(18f, 18f), style = s)
                    poly(3f, 3f, 3f, 9f, 9f, 9f); poly(12f, 7f, 12f, 12f, 15.5f, 14f)
                }
                "video" -> {
                    drawRoundRect(color, Offset(3f, 4f), Size(18f, 16f), CornerRadius(3f), style = s)
                    poly(10f, 8f, 15.5f, 12f, 10f, 16f, 10f, 8f)
                }
                "back" -> poly(15f, 5f, 8f, 12f, 15f, 19f)
                "next" -> poly(9f, 5f, 16f, 12f, 9f, 19f)
                "graph" -> poly(3f, 17f, 8f, 11f, 12f, 14f, 20f, 5f)
                "share" -> {
                    poly(12f, 15f, 12f, 3f, 8f, 7f); line(12f, 3f, 16f, 7f)
                    poly(5f, 12f, 5f, 20f, 19f, 20f, 19f, 12f)
                }
                "check" -> poly(4f, 12f, 9f, 17f, 20f, 6f)
                "rotate" -> {
                    drawArc(color, -130f, 292f, false, Offset(3f, 3f), Size(18f, 18f), style = s)
                    poly(3f, 3f, 3f, 9f, 9f, 9f)
                }
            }
        }
    }
}
