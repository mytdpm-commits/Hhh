package com.jarvis.assistant.ui.orb

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jarvis.assistant.data.AssistantState
import com.jarvis.assistant.ui.theme.NeutralGray
import com.jarvis.assistant.ui.theme.PureBlack
import com.jarvis.assistant.ui.theme.PureWhite
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val DOT_COUNT = 700
private val GOLDEN_ANGLE = PI * (3.0 - sqrt(5.0))

private data class FibonacciPoint(
    val x: Float,
    val y: Float,
    val z: Float,
    val index: Int
)

private class ProjectedDot(
    var sx: Float = 0f,
    var sy: Float = 0f,
    var depth: Float = 0f,
    var radius: Float = 0f,
    var alpha: Float = 1f,
    var front: Boolean = true
)

private fun generateFibonacciSphere(count: Int): List<FibonacciPoint> {
    val points = ArrayList<FibonacciPoint>(count)
    for (i in 0 until count) {
        val y = 1f - (i.toFloat() / (count - 1).toFloat()) * 2f
        val r = sqrt((1f - y * y).coerceAtLeast(0f))
        val theta = GOLDEN_ANGLE * i
        val x = (cos(theta) * r).toFloat()
        val z = (sin(theta) * r).toFloat()
        points.add(FibonacciPoint(x, y, z, i))
    }
    return points
}

/**
 * Native 700-dot Fibonacci 3D orb rendered strictly in monochrome (#000000 / #FFFFFF / #808080).
 * Reacts smoothly to assistant state and real-time microphone/output PCM amplitude.
 */
@Composable
fun FibonacciOrb(
    state: AssistantState,
    inputLevel: Float,
    outputLevel: Float,
    isLightTheme: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val points = remember { generateFibonacciSphere(DOT_COUNT) }
    val projectedPool = remember { Array(DOT_COUNT) { ProjectedDot() } }
    val indices = remember { IntArray(DOT_COUNT) { it } }

    var phase by remember { mutableFloatStateOf(0f) }

    val targetEnergy = when (state) {
        AssistantState.SPEAKING -> outputLevel.coerceIn(0f, 1f)
        AssistantState.LISTENING -> inputLevel.coerceIn(0f, 1f)
        AssistantState.WAKE_LISTENING -> (inputLevel * 0.4f).coerceIn(0f, 0.25f)
        AssistantState.CONNECTING, AssistantState.RECONNECTING -> 0.22f
        AssistantState.THINKING, AssistantState.EXECUTING_TOOL -> 0.30f
        AssistantState.AWAITING_CONFIRMATION -> 0.16f
        AssistantState.ERROR -> 0.08f
        AssistantState.IDLE -> 0.04f
    }

    val smoothEnergy by animateFloatAsState(
        targetValue = targetEnergy,
        animationSpec = tween(durationMillis = 90),
        label = "orb_energy"
    )

    val rotationSpeed = when (state) {
        AssistantState.IDLE -> 0.28f
        AssistantState.WAKE_LISTENING -> 0.38f
        AssistantState.CONNECTING, AssistantState.RECONNECTING -> 0.85f
        AssistantState.LISTENING -> 0.55f + smoothEnergy * 0.8f
        AssistantState.THINKING -> 1.15f
        AssistantState.SPEAKING -> 0.65f + smoothEnergy * 1.1f
        AssistantState.EXECUTING_TOOL -> 0.95f
        AssistantState.AWAITING_CONFIRMATION -> 0.20f
        AssistantState.ERROR -> 0.06f
    }

    LaunchedEffect(rotationSpeed) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos != 0L) {
                    val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    phase += dt * rotationSpeed
                }
                lastNanos = nanos
            }
        }
    }

    val primaryDotColor: Color = if (isLightTheme) PureBlack else PureWhite
    val rearDotColor: Color = NeutralGray

    val description = when (state) {
        AssistantState.IDLE -> "Jarvis orb. Tap to start live voice conversation."
        AssistantState.WAKE_LISTENING -> "Jarvis listening for wake word. Tap to talk now."
        AssistantState.LISTENING -> "Jarvis listening. Tap to end conversation."
        AssistantState.SPEAKING -> "Jarvis speaking. Tap to stop conversation."
        AssistantState.CONNECTING -> "Jarvis connecting."
        AssistantState.THINKING -> "Jarvis thinking."
        AssistantState.EXECUTING_TOOL -> "Jarvis executing phone action."
        AssistantState.AWAITING_CONFIRMATION -> "Jarvis awaiting your confirmation."
        AssistantState.RECONNECTING -> "Jarvis reconnecting."
        AssistantState.ERROR -> "Jarvis error. Tap to retry."
    }

    Box(
        modifier = modifier
            .sizeIn(minWidth = 220.dp, minHeight = 220.dp, maxWidth = 340.dp, maxHeight = 340.dp)
            .aspectRatio(1f)
            .testTag("orb_button")
            .semantics { contentDescription = description }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val minSide = minOf(size.width, size.height)
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val baseRadius = minSide * 0.36f
            val cameraDist = 3.1f

            val yaw = phase
            val pitch = sin(phase * 0.45f) * 0.24f + 0.16f
            val cosY = cos(yaw)
            val sinY = sin(yaw)
            val cosX = cos(pitch)
            val sinX = sin(pitch)

            val breathe = when (state) {
                AssistantState.SPEAKING -> 1f + smoothEnergy * 0.16f + sin(phase * 5.2f) * 0.025f
                AssistantState.LISTENING -> 1f + smoothEnergy * 0.12f + sin(phase * 3.1f) * 0.015f
                AssistantState.THINKING -> 0.94f + sin(phase * 4.0f) * 0.045f
                AssistantState.CONNECTING, AssistantState.RECONNECTING -> 0.97f + sin(phase * 3.4f) * 0.04f
                AssistantState.EXECUTING_TOOL -> 1f + sin(phase * 4.5f) * 0.03f
                AssistantState.WAKE_LISTENING -> 1f + sin(phase * 1.9f) * 0.02f
                AssistantState.ERROR -> 0.92f + sin(phase * 12f) * 0.015f
                else -> 1f + sin(phase * 1.4f) * 0.015f
            }

            val baseDotSize = (minSide / 175f).coerceIn(1.3f, 3.0f)

            for (i in 0 until DOT_COUNT) {
                val p = points[i]

                // State-driven surface harmonic displacement
                val radialWave = when (state) {
                    AssistantState.SPEAKING ->
                        1f + sin(p.y * 7f + phase * 8f) * (smoothEnergy * 0.14f) +
                            cos(p.x * 6f - phase * 6f) * (smoothEnergy * 0.07f)
                    AssistantState.LISTENING ->
                        1f + sin(p.y * 5f - phase * 5f) * (smoothEnergy * 0.10f)
                    AssistantState.THINKING ->
                        1f + sin(p.y * 8f + phase * 5f) * 0.045f
                    AssistantState.CONNECTING, AssistantState.RECONNECTING ->
                        1f + sin(p.y * 4f + phase * 6f) * 0.06f
                    AssistantState.EXECUTING_TOOL ->
                        1f + cos(p.y * 10f + phase * 4f) * 0.035f
                    else -> 1f
                }

                val px = p.x * radialWave
                val py = p.y * radialWave
                val pz = p.z * radialWave

                // Rotate around Y then X
                val x1 = px * cosY - pz * sinY
                val z1 = px * sinY + pz * cosY
                val y2 = py * cosX - z1 * sinX
                val z2 = py * sinX + z1 * cosX

                val perspective = cameraDist / (cameraDist - z2)
                val sx = cx + x1 * baseRadius * breathe * perspective
                val sy = cy + y2 * baseRadius * breathe * perspective

                val depthNorm = ((z2 + 1.2f) / 2.4f).coerceIn(0f, 1f)
                val dot = projectedPool[i]
                dot.sx = sx
                dot.sy = sy
                dot.depth = z2
                dot.front = z2 >= 0f
                dot.radius = baseDotSize * (0.42f + depthNorm * 0.92f) *
                    (1f + if (state == AssistantState.SPEAKING) smoothEnergy * 0.25f else 0f)
                dot.alpha = if (dot.front) {
                    (0.45f + depthNorm * 0.55f).coerceIn(0.45f, 1f)
                } else {
                    (0.18f + depthNorm * 0.45f).coerceIn(0.18f, 0.6f)
                }
                indices[i] = i
            }

            // In-place insertion sort by z depth (700 almost-coherent points across frames is fast).
            for (i in 1 until DOT_COUNT) {
                val key = indices[i]
                val keyDepth = projectedPool[key].depth
                var j = i - 1
                while (j >= 0 && projectedPool[indices[j]].depth > keyDepth) {
                    indices[j + 1] = indices[j]
                    j--
                }
                indices[j + 1] = key
            }

            for (k in 0 until DOT_COUNT) {
                val dot = projectedPool[indices[k]]
                val color = if (dot.front) {
                    primaryDotColor.copy(alpha = dot.alpha)
                } else {
                    rearDotColor.copy(alpha = dot.alpha)
                }
                drawCircle(
                    color = color,
                    radius = dot.radius,
                    center = Offset(dot.sx, dot.sy)
                )
            }
        }
    }
}
