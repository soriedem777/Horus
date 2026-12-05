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
 * Large luminous neural-brain artwork inspired by the supplied Ísis reference.
 * It remains behind the first exchange, then yields the viewport to longer chats.
 */
@Composable
fun IsisBrainHeader(
    state: IsisNeuralState,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "isis-brain-header")
    val speed = if (state == IsisNeuralState.THINKING) 620 else 1900
    val pulse by transition.animateFloat(
        initialValue = 0.70f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = speed, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "isis-brain-pulse"
    )
    val cyan = androidx.compose.ui.graphics.Color(0xFF67DFFF)
    val blue = androidx.compose.ui.graphics.Color(0xFF287DDA)
    val ice = androidx.compose.ui.graphics.Color(0xFFB8F5FF)

    Canvas(modifier = modifier.size(width = 360.dp, height = 350.dp)) {
        val w = size.width
        val h = size.height
        val center = Offset(w * 0.5f, h * 0.48f)
        val glowRadius = w * 0.48f

        drawCircle(
            brush = androidx.compose.ui.graphics.Brush.radialGradient(
                colors = listOf(cyan.copy(alpha = 0.22f * pulse), blue.copy(alpha = 0.08f), androidx.compose.ui.graphics.Color.Transparent),
                center = center,
                radius = glowRadius
            ),
            radius = glowRadius,
            center = center
        )

        val left = Path().apply {
            moveTo(w * 0.49f, h * 0.12f)
            cubicTo(w * 0.40f, h * 0.01f, w * 0.25f, h * 0.05f, w * 0.20f, h * 0.18f)
            cubicTo(w * 0.08f, h * 0.18f, w * 0.08f, h * 0.34f, w * 0.15f, h * 0.42f)
            cubicTo(w * 0.05f, h * 0.55f, w * 0.14f, h * 0.69f, w * 0.27f, h * 0.69f)
            cubicTo(w * 0.31f, h * 0.83f, w * 0.44f, h * 0.85f, w * 0.49f, h * 0.73f)
            lineTo(w * 0.50f, h * 0.18f)
            close()
        }
        val right = Path().apply {
            moveTo(w * 0.51f, h * 0.12f)
            cubicTo(w * 0.60f, h * 0.01f, w * 0.75f, h * 0.05f, w * 0.80f, h * 0.18f)
            cubicTo(w * 0.92f, h * 0.18f, w * 0.92f, h * 0.34f, w * 0.85f, h * 0.42f)
            cubicTo(w * 0.95f, h * 0.55f, w * 0.86f, h * 0.69f, w * 0.73f, h * 0.69f)
            cubicTo(w * 0.69f, h * 0.83f, w * 0.56f, h * 0.85f, w * 0.51f, h * 0.73f)
            lineTo(w * 0.50f, h * 0.18f)
            close()
        }

        val fillBrush = androidx.compose.ui.graphics.Brush.radialGradient(
            colors = listOf(
                androidx.compose.ui.graphics.Color(0xFF164C78).copy(alpha = 0.32f),
                androidx.compose.ui.graphics.Color(0xFF071C35).copy(alpha = 0.22f),
                androidx.compose.ui.graphics.Color.Transparent
            ),
            center = center,
            radius = w * 0.52f
        )
        drawPath(left, fillBrush)
        drawPath(right, fillBrush)

        val outline = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.0.dp.toPx())
        drawPath(left, blue.copy(alpha = 0.78f * pulse), style = outline)
        drawPath(right, cyan.copy(alpha = 0.82f * pulse), style = outline)

        // Subtle gyri: curved folds give the silhouette more anatomical depth.
        val folds = listOf(
            Path().apply { moveTo(w*.22f,h*.23f); cubicTo(w*.30f,h*.15f,w*.39f,h*.20f,w*.42f,h*.30f) },
            Path().apply { moveTo(w*.15f,h*.40f); cubicTo(w*.24f,h*.31f,w*.35f,h*.36f,w*.40f,h*.46f) },
            Path().apply { moveTo(w*.19f,h*.57f); cubicTo(w*.28f,h*.48f,w*.36f,h*.54f,w*.43f,h*.62f) },
            Path().apply { moveTo(w*.27f,h*.68f); cubicTo(w*.32f,h*.60f,w*.40f,h*.66f,w*.45f,h*.72f) },
            Path().apply { moveTo(w*.78f,h*.23f); cubicTo(w*.70f,h*.15f,w*.61f,h*.20f,w*.58f,h*.30f) },
            Path().apply { moveTo(w*.85f,h*.40f); cubicTo(w*.76f,h*.31f,w*.65f,h*.36f,w*.60f,h*.46f) },
            Path().apply { moveTo(w*.81f,h*.57f); cubicTo(w*.72f,h*.48f,w*.64f,h*.54f,w*.57f,h*.62f) },
            Path().apply { moveTo(w*.73f,h*.68f); cubicTo(w*.68f,h*.60f,w*.60f,h*.66f,w*.55f,h*.72f) }
        )
        folds.forEachIndexed { index, path ->
            drawPath(
                path,
                if (index % 2 == 0) cyan.copy(alpha = 0.32f * pulse) else blue.copy(alpha = 0.42f * pulse),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.25.dp.toPx())
            )
        }

        // Fine neural connections across both hemispheres.
        val nodes = listOf(
            0.27f to 0.20f, 0.39f to 0.17f, 0.34f to 0.31f, 0.20f to 0.36f,
            0.42f to 0.43f, 0.28f to 0.50f, 0.39f to 0.60f, 0.25f to 0.65f,
            0.43f to 0.72f, 0.73f to 0.20f, 0.61f to 0.17f, 0.66f to 0.31f,
            0.80f to 0.36f, 0.58f to 0.43f, 0.72f to 0.50f, 0.61f to 0.60f,
            0.75f to 0.65f, 0.57f to 0.72f, 0.50f to 0.27f, 0.50f to 0.53f
        ).map { (x, y) -> Offset(w * x, h * y) }
        val links = listOf(
            0 to 1, 0 to 2, 2 to 3, 2 to 4, 3 to 5, 4 to 5, 4 to 6, 5 to 7, 6 to 7, 6 to 8,
            9 to 10, 9 to 11, 11 to 12, 11 to 13, 12 to 14, 13 to 14, 13 to 15, 14 to 16, 15 to 16, 15 to 17,
            1 to 18, 10 to 18, 4 to 19, 13 to 19, 18 to 19
        )
        links.forEachIndexed { index, (a, b) ->
            drawLine(
                color = (if (index % 3 == 0) ice else cyan).copy(alpha = 0.24f + pulse * 0.24f),
                start = nodes[a],
                end = nodes[b],
                strokeWidth = if (index % 4 == 0) 1.35.dp.toPx() else 0.85.dp.toPx()
            )
        }
        nodes.forEachIndexed { index, point ->
            val hot = index % 4 == 0
            val color = if (hot) ice else if (index % 2 == 0) cyan else blue
            val radius = (if (hot) 3.2f else 2.0f) * density
            drawCircle(color.copy(alpha = 0.13f * pulse), radius = radius * 3.2f, center = point)
            drawCircle(color.copy(alpha = 0.76f + 0.20f * pulse), radius = radius, center = point)
        }

        // Midline and lower brain stem.
        drawLine(cyan.copy(alpha = 0.62f * pulse), Offset(w*.50f,h*.13f), Offset(w*.50f,h*.74f), 1.1.dp.toPx())
        val stem = Path().apply {
            moveTo(w*.47f,h*.74f)
            cubicTo(w*.45f,h*.82f,w*.48f,h*.88f,w*.51f,h*.92f)
            cubicTo(w*.55f,h*.86f,w*.56f,h*.81f,w*.53f,h*.74f)
        }
        drawPath(stem, blue.copy(alpha = 0.62f * pulse), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()))
    }
}
