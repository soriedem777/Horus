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
import androidx.compose.ui.graphics.drawscope.DrawScope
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
            .size(42.dp)
            .semantics { contentDescription = description }
    ) {
        val stroke = 1.35.dp.toPx()
        val centerX = size.width / 2f
        val centerY = size.height / 2f
        val scale = size.minDimension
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
