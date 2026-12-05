package com.druk.lmplayground.conversation

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Compact animated neural mark for the existing conversation app bar.
 * It only visualizes generation callbacks; it never starts or controls inference.
 */
@Composable
fun IsisNeuralIndicator(
    state: IsisNeuralState,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "isis-neural-indicator")
    val duration = when (state) {
        IsisNeuralState.IDLE -> 2200
        IsisNeuralState.THINKING -> 650
        IsisNeuralState.RESPONDING -> 1000
    }
    val pulse by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = duration, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "isis-neural-pulse"
    )
    val neuralColor = MaterialTheme.colorScheme.primary
    val description = when (state) {
        IsisNeuralState.IDLE -> "Ísis inativa"
        IsisNeuralState.THINKING -> "Ísis processando"
        IsisNeuralState.RESPONDING -> "Ísis respondendo"
    }

    Canvas(
        modifier = modifier
            .size(36.dp)
            .semantics { contentDescription = description }
    ) {
        val stroke = 1.35.dp.toPx()
        val centerX = size.width / 2f
        val centerY = size.height / 2f
        val scale = minOf(size.width, size.height)
        val nodes = listOf(
            0.50f to 0.18f, 0.34f to 0.27f, 0.66f to 0.27f,
            0.23f to 0.43f, 0.43f to 0.42f, 0.57f to 0.42f, 0.77f to 0.43f,
            0.34f to 0.60f, 0.50f to 0.57f, 0.66f to 0.60f,
            0.42f to 0.77f, 0.58f to 0.77f
        ).map { (x, y) -> Offset(x * size.width, y * size.height) }
        val links = listOf(
            0 to 1, 0 to 2, 1 to 3, 1 to 4, 2 to 5, 2 to 6,
            3 to 7, 4 to 7, 4 to 8, 5 to 8, 5 to 9, 6 to 9,
            7 to 10, 8 to 10, 8 to 11, 9 to 11
        )

        val outline = Path().apply {
            moveTo(centerX, centerY - scale * 0.34f)
            cubicTo(centerX - scale * 0.10f, centerY - scale * 0.48f,
                centerX - scale * 0.36f, centerY - scale * 0.39f,
                centerX - scale * 0.36f, centerY - scale * 0.12f)
            cubicTo(centerX - scale * 0.48f, centerY + scale * 0.03f,
                centerX - scale * 0.34f, centerY + scale * 0.34f,
                centerX - scale * 0.10f, centerY + scale * 0.34f)
            cubicTo(centerX - scale * 0.03f, centerY + scale * 0.36f,
                centerX, centerY + scale * 0.29f,
                centerX, centerY + scale * 0.23f)
            cubicTo(centerX, centerY + scale * 0.29f,
                centerX + scale * 0.03f, centerY + scale * 0.36f,
                centerX + scale * 0.10f, centerY + scale * 0.34f)
            cubicTo(centerX + scale * 0.34f, centerY + scale * 0.34f,
                centerX + scale * 0.48f, centerY + scale * 0.03f,
                centerX + scale * 0.36f, centerY - scale * 0.12f)
            cubicTo(centerX + scale * 0.36f, centerY - scale * 0.39f,
                centerX + scale * 0.10f, centerY - scale * 0.48f,
                centerX, centerY - scale * 0.34f)
            close()
        }
        drawPath(
            path = outline,
            color = neuralColor.copy(alpha = 0.78f * pulse),
            style = Stroke(width = stroke)
        )
        links.forEach { (from, to) ->
            drawLine(
                color = neuralColor.copy(alpha = 0.34f * pulse),
                start = nodes[from],
                end = nodes[to],
                strokeWidth = stroke * 0.72f
            )
        }
        nodes.forEachIndexed { index, point ->
            val emphasis = if (index % 3 == 0) 1.45f else 1f
            drawCircle(
                color = neuralColor.copy(alpha = 0.52f + 0.42f * pulse),
                radius = (1.35f + pulse * emphasis) * density,
                center = point
            )
        }
    }
}


/**
 * Compact neural-brain artwork for the empty chat state.
 * It is deliberately removed when the first message arrives, preserving
 * the full viewport for long assistant responses.
 */
@Composable
fun IsisBrainHeader(
    state: IsisNeuralState,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "isis-brain-header")
    val speed = if (state == IsisNeuralState.THINKING) 700 else 1800
    val pulse by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = speed, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "isis-brain-pulse"
    )
    val cyan = androidx.compose.ui.graphics.Color(0xFF54DFFF)
    val blue = androidx.compose.ui.graphics.Color(0xFF438DFF)

    Canvas(modifier = modifier.size(width = 224.dp, height = 154.dp)) {
        val w = size.width
        val h = size.height
        val glow = cyan.copy(alpha = 0.08f + pulse * 0.06f)
        drawCircle(glow, radius = w * 0.36f, center = Offset(w * 0.5f, h * 0.52f))

        val left = Path().apply {
            moveTo(w * 0.49f, h * 0.18f)
            cubicTo(w * 0.39f, h * 0.04f, w * 0.22f, h * 0.10f, w * 0.20f, h * 0.27f)
            cubicTo(w * 0.08f, h * 0.31f, w * 0.10f, h * 0.51f, w * 0.19f, h * 0.57f)
            cubicTo(w * 0.13f, h * 0.73f, w * 0.28f, h * 0.86f, w * 0.43f, h * 0.78f)
            cubicTo(w * 0.49f, h * 0.75f, w * 0.50f, h * 0.64f, w * 0.50f, h * 0.56f)
            lineTo(w * 0.50f, h * 0.22f)
            close()
        }
        val right = Path().apply {
            moveTo(w * 0.51f, h * 0.18f)
            cubicTo(w * 0.61f, h * 0.04f, w * 0.78f, h * 0.10f, w * 0.80f, h * 0.27f)
            cubicTo(w * 0.92f, h * 0.31f, w * 0.90f, h * 0.51f, w * 0.81f, h * 0.57f)
            cubicTo(w * 0.87f, h * 0.73f, w * 0.72f, h * 0.86f, w * 0.57f, h * 0.78f)
            cubicTo(w * 0.51f, h * 0.75f, w * 0.50f, h * 0.64f, w * 0.50f, h * 0.56f)
            lineTo(w * 0.50f, h * 0.22f)
            close()
        }
        val outline = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.8.dp.toPx())
        drawPath(left, blue.copy(alpha = 0.82f * pulse), style = outline)
        drawPath(right, cyan.copy(alpha = 0.82f * pulse), style = outline)
        drawLine(cyan.copy(alpha = 0.65f), Offset(w * 0.5f, h * 0.18f), Offset(w * 0.5f, h * 0.78f), 1.2.dp.toPx())

        val nodes = listOf(
            0.29f to 0.29f, 0.40f to 0.22f, 0.34f to 0.43f, 0.24f to 0.52f,
            0.39f to 0.62f, 0.31f to 0.72f, 0.44f to 0.75f,
            0.71f to 0.29f, 0.60f to 0.22f, 0.66f to 0.43f, 0.76f to 0.52f,
            0.61f to 0.62f, 0.69f to 0.72f, 0.56f to 0.75f
        ).map { (x, y) -> Offset(w * x, h * y) }
        val links = listOf(0 to 1, 0 to 2, 2 to 3, 2 to 4, 4 to 5, 4 to 6,
            7 to 8, 7 to 9, 9 to 10, 9 to 11, 11 to 12, 11 to 13, 2 to 9, 4 to 11)
        links.forEach { (a, b) ->
            drawLine(blue.copy(alpha = 0.30f + pulse * 0.22f), nodes[a], nodes[b], 1.dp.toPx())
        }
        nodes.forEachIndexed { index, point ->
            val color = if (index % 2 == 0) cyan else blue
            drawCircle(color.copy(alpha = 0.62f + pulse * 0.35f), radius = (2.0f + pulse) * density, center = point)
        }
    }
}
