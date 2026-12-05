package com.druk.lmplayground.conversation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.util.Random
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

@Composable
fun NeuralBrainBackdrop(
    state: IsisNeuralState,
    modifier: Modifier = Modifier
) {
    val net = remember { buildBrainNet() }
    val currentState by rememberUpdatedState(state)

    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = ((now - last) / 1_000_000_000f).coerceAtMost(0.1f)
                    val speed = when (currentState) {
                        IsisNeuralState.IDLE -> 0.35f
                        IsisNeuralState.RESPONDING -> 0.9f
                        IsisNeuralState.THINKING -> 1.7f
                    }
                    time += dt * speed
                }
                last = now
            }
        }
    }

    val energy by animateFloatAsState(
        targetValue = when (state) {
            IsisNeuralState.IDLE -> 0.35f
            IsisNeuralState.RESPONDING -> 0.7f
            IsisNeuralState.THINKING -> 1f
        },
        animationSpec = tween(durationMillis = 600),
        label = "brain-energy"
    )

    val line = Color(0xFF4DA3FF)
    val cyan = Color(0xFF7FE3FF)
    val warm = Color(0xFFFFA24A)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val t = time
        val e = energy

        for ((cx, cy, rx, ry) in BRAIN_ELLIPSES) {
            val radius = max(rx * w, ry * h)
            drawOval(
                brush = Brush.radialGradient(
                    colors = listOf(line.copy(alpha = 0.10f + 0.10f * e), Color.Transparent),
                    center = Offset(cx * w, cy * h),
                    radius = radius
                ),
                topLeft = Offset((cx - rx) * w, (cy - ry) * h),
                size = Size(rx * 2f * w, ry * 2f * h)
            )
        }

        val lineWidth = 0.9.dp.toPx()
        net.links.forEach { (a, b) ->
            drawLine(
                color = line.copy(alpha = 0.16f + 0.22f * e),
                start = Offset(net.nodes[a].x * w, net.nodes[a].y * h),
                end = Offset(net.nodes[b].x * w, net.nodes[b].y * h),
                strokeWidth = lineWidth
            )
        }

        val pulseEvery = if (e > 0.85f) 2 else if (e > 0.5f) 3 else 7
        val pulseRadius = (1.2f + 1.4f * e).dp.toPx()
        net.links.forEachIndexed { i, (a, b) ->
            if (i % pulseEvery != 0) return@forEachIndexed
            val p = (t * 0.55f + net.phases[a]) % 1f
            val x = (net.nodes[a].x + (net.nodes[b].x - net.nodes[a].x) * p) * w
            val y = (net.nodes[a].y + (net.nodes[b].y - net.nodes[a].y) * p) * h
            drawCircle(
                color = cyan.copy(alpha = 0.55f + 0.4f * e),
                radius = pulseRadius,
                center = Offset(x, y)
            )
        }

        net.nodes.forEachIndexed { i, node ->
            val twinkle = 0.5f + 0.5f * sin(t * 2.2f + net.phases[i] * 2f * PI.toFloat())
            val isWarm = net.warm[i]
            val color = if (isWarm) warm else cyan
            val center = Offset(node.x * w, node.y * h)
            if (isWarm) {
                drawCircle(
                    color = color.copy(alpha = (0.10f + 0.18f * twinkle) * (0.5f + e)),
                    radius = (5f + 5f * twinkle * e).dp.toPx(),
                    center = center
                )
            }
            drawCircle(
                color = color.copy(alpha = 0.55f + 0.45f * twinkle),
                radius = (1.5f + 1.6f * twinkle * (0.4f + 0.6f * e)).dp.toPx(),
                center = center
            )
        }
    }
}

private val BRAIN_ELLIPSES = listOf(
    Ellipse(0.48f, 0.38f, 0.45f, 0.36f),
    Ellipse(0.40f, 0.66f, 0.25f, 0.14f),
    Ellipse(0.78f, 0.72f, 0.15f, 0.12f),
    Ellipse(0.60f, 0.86f, 0.06f, 0.13f)
)

private data class Ellipse(val cx: Float, val cy: Float, val rx: Float, val ry: Float)

private class BrainNet(
    val nodes: List<Offset>,
    val links: List<Pair<Int, Int>>,
    val phases: FloatArray,
    val warm: BooleanArray
)

private fun insideBrain(p: Offset): Boolean = BRAIN_ELLIPSES.any { el ->
    val dx = (p.x - el.cx) / el.rx
    val dy = (p.y - el.cy) / el.ry
    dx * dx + dy * dy <= 1f
}

private fun buildBrainNet(): BrainNet {
    val rnd = Random(7L)
    val nodes = ArrayList<Offset>()
    var tries = 0
    while (nodes.size < 78 && tries < 6000) {
        tries++
        val p = Offset(rnd.nextFloat(), rnd.nextFloat())
        if (!insideBrain(p)) continue
        if (nodes.any { (it - p).getDistance() < 0.062f }) continue
        nodes.add(p)
    }

    val seen = HashSet<Long>()
    val links = ArrayList<Pair<Int, Int>>()
    for (i in nodes.indices) {
        nodes.indices
            .filter { it != i }
            .sortedBy { (nodes[it] - nodes[i]).getDistance() }
            .take(3)
            .forEach { j ->
                val d = (nodes[i] - nodes[j]).getDistance()
                if (d < 0.19f) {
                    val a = minOf(i, j)
                    val b = maxOf(i, j)
                    if (seen.add(a.toLong() * 1000L + b)) links.add(a to b)
                }
            }
    }

    val phases = FloatArray(nodes.size) { rnd.nextFloat() }
    val warm = BooleanArray(nodes.size) { rnd.nextFloat() < 0.45f }
    return BrainNet(nodes, links, phases, warm)
}
