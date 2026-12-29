package com.visteon.connect.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.visteon.connect.core.theme.VcColors
import com.visteon.connect.core.ui.Wordmark
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** Branded intro: a gold gauge arc sweeps in, then the wordmark fades up. ~1.5 s total. */
@Composable
fun SplashScreen(onFinished: () -> Unit) {
    val sweep = remember { Animatable(0f) }
    val textAlpha = remember { Animatable(0f) }
    val finished = rememberUpdatedState(onFinished)

    LaunchedEffect(Unit) {
        coroutineScope {
            val arc = async { sweep.animateTo(1f, tween(1000, easing = FastOutSlowInEasing)) }
            val text = async { textAlpha.animateTo(1f, tween(700, delayMillis = 450)) }
            arc.await(); text.await()
        }
        kotlinx.coroutines.delay(350)
        finished.value()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.radialGradient(listOf(VcColors.CharcoalRaised, VcColors.Black), radius = 1200f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(180.dp)) {
                    val stroke = 4.dp.toPx()
                    val inset = stroke / 2
                    val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
                    drawArc(
                        color = VcColors.OutlineSoft,
                        startAngle = 135f, sweepAngle = 270f, useCenter = false,
                        topLeft = Offset(inset, inset), size = arcSize,
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                    drawArc(
                        brush = Brush.sweepGradient(listOf(VcColors.GoldDim, VcColors.Gold, VcColors.Amber, VcColors.GoldDim)),
                        startAngle = 135f, sweepAngle = 270f * sweep.value, useCenter = false,
                        topLeft = Offset(inset, inset), size = arcSize,
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                    drawCircle(
                        brush = Brush.radialGradient(listOf(VcColors.Gold.copy(alpha = 0.16f * sweep.value), Color.Transparent)),
                        radius = size.minDimension / 2.4f,
                    )
                }
                Text(
                    "V",
                    fontSize = 64.sp,
                    color = VcColors.Gold,
                    style = MaterialTheme.typography.displaySmall,
                    modifier = Modifier.alpha(sweep.value),
                )
            }
            Spacer(Modifier.height(36.dp))
            Wordmark(Modifier.alpha(textAlpha.value), size = 20.sp)
            Spacer(Modifier.height(10.dp))
            Text(
                "DIGITAL COCKPIT COMPANION",
                style = MaterialTheme.typography.labelSmall,
                color = VcColors.TextMuted,
                modifier = Modifier.alpha(textAlpha.value),
            )
        }
    }
}
