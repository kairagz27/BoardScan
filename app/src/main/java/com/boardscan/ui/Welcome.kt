package com.boardscan.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.boardscan.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun Welcome(onContinue: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Backdrop(welcome = true)
        BoxWithConstraints(
            Modifier.align(Alignment.TopCenter).widthIn(max = 540.dp).fillMaxSize().safeDrawingPadding(),
        ) {
            val screenHeight = maxHeight
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .heightIn(min = screenHeight).padding(horizontal = 26.dp),
            ) {
                Spacer(Modifier.height(32.dp))
                Box(Modifier.fillMaxWidth().heightIn(min = 260.dp, max = 500.dp).weight(1f, fill = false)) {
                    PawnMotion(Modifier.align(Alignment.Center).fillMaxWidth().aspectRatio(1f))
                }
                Spacer(Modifier.height(15.dp))
                Wordmark()
                Spacer(Modifier.height(18.dp))
                Text(
                    buildAnnotatedString {
                        append("С доски\n")
                        withStyle(SpanStyle(color = Color(0xFF81AEFF))) { append("на экран.") }
                    },
                    color = Foreground, fontSize = 49.sp, lineHeight = 51.sp,
                    fontWeight = FontWeight.SemiBold, letterSpacing = (-2.4).sp,
                )
                Spacer(Modifier.height(15.dp))
                Text("Наведите камеру на шахматную доску. BoardScan запишет ходы и поможет разобрать партию.",
                    color = Secondary, fontSize = 16.sp, lineHeight = 24.sp)
                Spacer(Modifier.height(30.dp))
                Action("Начать", onContinue, Modifier.fillMaxWidth(), icon = "next")
                Spacer(Modifier.height(26.dp))
            }
        }
    }
}

@Composable
private fun PawnMotion(modifier: Modifier) {
    val transition = rememberInfiniteTransition(label = "Поворот стеклянной пешки")
    val phase by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(5100, easing = LinearEasing)),
        label = "Фаза поворота",
    )
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val p = phase * 2f * PI.toFloat()
            val center = Offset(size.width * (.51f + .06f * sin(p)), size.height * .5f)
            drawRect(Brush.radialGradient(listOf(Color(0x88699BFF), Color(0x33336AFF), Color.Transparent),
                center = center, radius = size.width * .46f))
            val pad = size.width * .14f
            val far = size.width - pad
            val length = size.width * .095f
            val c = Color(0x75C1D8FF)
            val stroke = 1.dp.toPx()
            val top = size.height * .15f
            val bottom = size.height * .85f
            drawLine(c, Offset(pad, top), Offset(pad + length, top), stroke)
            drawLine(c, Offset(pad, top), Offset(pad, top + length), stroke)
            drawLine(c, Offset(far, top), Offset(far - length, top), stroke)
            drawLine(c, Offset(far, top), Offset(far, top + length), stroke)
            drawLine(c, Offset(pad, bottom), Offset(pad + length, bottom), stroke)
            drawLine(c, Offset(pad, bottom), Offset(pad, bottom - length), stroke)
            drawLine(c, Offset(far, bottom), Offset(far - length, bottom), stroke)
            drawLine(c, Offset(far, bottom), Offset(far, bottom - length), stroke)
        }
        Image(
            painterResource(R.drawable.glass_pawn), contentDescription = "Стеклянная шахматная пешка",
            modifier = Modifier.align(Alignment.Center).fillMaxWidth(.75f).aspectRatio(1f)
                .graphicsLayer {
                    val t = phase * 2f * PI.toFloat()
                    rotationY = -24f * cos(t)
                    rotationX = 7f + sin(t) * 9f
                    rotationZ = -7f + sin(t) * 8f
                    translationY = 8.dp.toPx() * sin(t)
                    cameraDistance = 14f * density
                },
        )
    }
}

@Composable
internal fun Wordmark() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        val shape = RoundedCornerShape(11.dp)
        Box(
            Modifier.size(38.dp).clip(shape).background(
                Brush.linearGradient(listOf(Color(0xAA26396B), Color(0xAA12192B))),
            ).border(1.dp, Color(0x88799DDC), shape),
            contentAlignment = Alignment.Center,
        ) {
            Image(painterResource(R.drawable.glass_pawn_icon), null, Modifier.size(33.dp))
        }
        Text("BoardScan", color = Foreground, fontSize = 21.sp, fontWeight = FontWeight.SemiBold,
            letterSpacing = (-.6).sp)
    }
}
