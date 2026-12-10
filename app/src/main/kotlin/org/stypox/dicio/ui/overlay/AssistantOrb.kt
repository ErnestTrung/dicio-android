package org.stypox.dicio.ui.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

private val OrbRadius = 28.dp
private val OrbColors = listOf(Color(0xFFFF2D95), Color(0xFF00D4FF), Color(0xFF8A5CFF))

/**
 * A glowing orb that pulses with [speechLevel], and turns into waves while [listening].
 */
@Composable
fun AssistantOrb(
    listening: Boolean,
    speechLevel: () -> Float?,
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val waves by animateFloatAsState(if (listening) 1f else 0f, tween(500), label = "waves")
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        appear.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessLow))
    }

    // only read while drawing, so updating them every frame does not cause recompositions
    var seconds by remember { mutableFloatStateOf(0f) }
    var level by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                seconds = (now - start) / 1e9f
                // speech is rarely louder than 0.25 RMS, so amplify it, then smooth out flicker
                val target = ((speechLevel() ?: 0f) * 4f).coerceAtMost(1f)
                level += (target - level) * 0.3f
            }
        }
    }

    Box(modifier = modifier.fillMaxWidth().height(OrbRadius * 3.5f)) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                // offscreen, so that additive blending does not blend with the transparent window
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        ) {
            drawWaves(seconds, waves)
            drawOrb(seconds, level, (1f - waves) * appear.value)
        }
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(OrbRadius * 2)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { this.contentDescription = contentDescription }
        )
    }
}

private fun DrawScope.drawOrb(seconds: Float, level: Float, scale: Float) {
    val breathing = 1f + 0.04f * sin(seconds * 2f)
    val radius = OrbRadius.toPx() * scale * (breathing + 0.35f * level)
    if (radius < 1f) {
        return // gradients can't have a zero radius
    }

    drawCircle(
        Brush.radialGradient(listOf(Color(0xFF3A2D9C), Color(0xFF0B0B2B)), center, radius),
        radius,
    )
    clipPath(Path().apply { addOval(Rect(center, radius)) }) {
        OrbColors.forEachIndexed { i, color ->
            val direction = if (i % 2 == 0) 1 else -1
            val angle = direction * seconds * (0.8f + 0.35f * i) + i * 2.1f
            val blobCenter = center + Offset(cos(angle), sin(angle)) * (radius * 0.45f)
            val blobRadius = radius * (0.75f + 0.25f * level)
            drawCircle(
                Brush.radialGradient(listOf(color, Color.Transparent), blobCenter, blobRadius),
                blobRadius,
                blobCenter,
                blendMode = BlendMode.Plus,
            )
        }
    }
    val highlight = center + Offset(-0.3f, -0.35f) * radius
    drawCircle(
        Brush.radialGradient(
            listOf(Color.White.copy(alpha = 0.5f), Color.Transparent),
            highlight,
            radius * 0.5f,
        ),
        radius * 0.5f,
        highlight,
    )
}

private fun DrawScope.drawWaves(seconds: Float, progress: Float) {
    if (progress <= 0f) {
        return
    }
    val width = lerp(OrbRadius.toPx() * 2, size.width, progress)
    val left = (size.width - width) / 2
    val maxAmplitude = size.height / 2 * 0.9f * progress

    OrbColors.forEachIndexed { i, color ->
        val speed = 1f + 0.4f * i
        val frequency = 3f + 1.3f * i
        // made up loudness: the STT engines don't expose the microphone level
        val amplitude = maxAmplitude * (0.35f + 0.65f * abs(sin(seconds * speed * 0.7f + i)))
        val phase = seconds * speed * 4f

        // y offset of the wave at step s, centered and fading out towards the edges
        fun waveY(s: Int): Float {
            val x = s * 4f / WAVE_STEPS - 2f // -2..2
            val attenuation = (2f / (2f + x.pow(4))).pow(2)
            return amplitude * attenuation * sin(frequency * x - phase)
        }

        // fill between the wave and its mirror image, so that it looks like a lens
        val path = Path()
        for (s in 0..WAVE_STEPS) {
            val x = left + width * s / WAVE_STEPS
            if (s == 0) path.moveTo(x, center.y - waveY(s)) else path.lineTo(x, center.y - waveY(s))
        }
        for (s in WAVE_STEPS downTo 0) {
            path.lineTo(left + width * s / WAVE_STEPS, center.y + waveY(s))
        }
        path.close()
        drawPath(path, color.copy(alpha = 0.6f * progress), blendMode = BlendMode.Plus)
    }
}

private const val WAVE_STEPS = 64
