package dev.slava.watchai.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.slava.watchai.data.AssistantPhase
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun AiStateOrb(
    phase: AssistantPhase,
    rmsLevel: Float,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "orb")
    val spinAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "spin"
    )
    val breath by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath"
    )
    val smoothRms by animateFloatAsState(
        targetValue = rmsLevel.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 90),
        label = "rms"
    )

    val primaryColor = when (phase) {
        AssistantPhase.DISCONNECTED -> OledColors.TextMuted
        AssistantPhase.CONNECTING -> OledColors.AccentAmber
        AssistantPhase.READY -> OledColors.AccentCyan
        AssistantPhase.LISTENING -> OledColors.AccentEmerald
        AssistantPhase.THINKING -> OledColors.AccentViolet
        AssistantPhase.SPEAKING -> OledColors.AccentCyan
    }

    val secondaryColor = when (phase) {
        AssistantPhase.THINKING -> OledColors.AccentCyan
        AssistantPhase.LISTENING -> OledColors.AccentCyan
        AssistantPhase.SPEAKING -> OledColors.AccentEmerald
        else -> primaryColor.copy(alpha = 0.45f)
    }

    Box(modifier = modifier.size(168.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(168.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.28f
            val dynamicBoost = if (phase == AssistantPhase.LISTENING) smoothRms * 22f else 0f
            val r = baseRadius * breath + dynamicBoost

            // Ambient radial halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = if (phase == AssistantPhase.DISCONNECTED) 0.12f else 0.34f),
                        secondaryColor.copy(alpha = 0.08f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = size.minDimension * 0.5f
                ),
                radius = size.minDimension * 0.5f,
                center = center
            )

            // Outer orbital ring
            drawCircle(
                color = primaryColor.copy(alpha = 0.20f),
                radius = baseRadius * 1.42f,
                center = center,
                style = Stroke(width = 1.5.dp.toPx())
            )

            // Animated sweep arcs when active
            if (phase == AssistantPhase.CONNECTING || phase == AssistantPhase.THINKING) {
                val arcRadius = baseRadius * 1.42f
                val topLeft = Offset(center.x - arcRadius, center.y - arcRadius)
                val arcSize = Size(arcRadius * 2f, arcRadius * 2f)
                drawArc(
                    brush = Brush.sweepGradient(listOf(Color.Transparent, primaryColor, secondaryColor)),
                    startAngle = spinAngle,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    color = secondaryColor.copy(alpha = 0.5f),
                    startAngle = spinAngle + 180f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Equalizer dots around core when listening or speaking
            if (phase == AssistantPhase.LISTENING || phase == AssistantPhase.SPEAKING) {
                val dots = 16
                for (i in 0 until dots) {
                    val angleRad = (i * (360f / dots) + spinAngle * 0.4f) * (PI / 180.0)
                    val wave = if (phase == AssistantPhase.LISTENING) {
                        0.4f + 0.6f * smoothRms * (0.5f + 0.5f * sin(i * 1.3 + spinAngle * 0.05).toFloat())
                    } else {
                        0.4f + 0.5f * (0.5f + 0.5f * sin(i * 1.5 + spinAngle * 0.08).toFloat())
                    }
                    val dist = baseRadius * 1.32f + wave * 12.dp.toPx()
                    val px = center.x + (cos(angleRad) * dist).toFloat()
                    val py = center.y + (sin(angleRad) * dist).toFloat()
                    drawCircle(
                        color = primaryColor.copy(alpha = 0.75f),
                        radius = (2.2f + wave * 2.0f).dp.toPx(),
                        center = Offset(px, py)
                    )
                }
            }

            // Inner glowing sphere
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.85f),
                        primaryColor.copy(alpha = 0.9f),
                        secondaryColor.copy(alpha = 0.25f)
                    ),
                    center = Offset(center.x - r * 0.22f, center.y - r * 0.22f),
                    radius = r * 1.3f
                ),
                radius = r * 0.85f,
                center = center
            )
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Canvas(modifier = Modifier.size(6.dp)) {
                drawCircle(color = color)
            }
            Text(
                text = text,
                color = color,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
