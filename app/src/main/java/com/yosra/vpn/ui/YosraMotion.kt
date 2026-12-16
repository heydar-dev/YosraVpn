// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0

package com.yosra.vpn.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import com.yosra.vpn.core.ConnectionState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

private val YosraGold = Color(0xFFF2C14E)
private val YosraTeal = Color(0xFFC9A7EB)

/**
 * Living home background: two slowly drifting emerald/gold glows plus a field
 * of rising dust particles. All animation state is read only inside the draw
 * phase, so nothing recomposes per frame.
 */
@Composable
internal fun YosraLiveBackground(
    accent: Color,
    motionEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "yosra-live-bg")
    val phase = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 24_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "yosra-live-bg-phase",
    )
    val particles = remember {
        // Deterministic pseudo-random field: x, speed, radius, hue pick, wobble.
        List(46) { i ->
            val seed = (i * 2654435761L) and 0xFFFFFF
            floatArrayOf(
                (seed % 1000) / 1000f,
                0.35f + ((seed shr 8) % 100) / 130f,
                1.1f + ((seed shr 12) % 100) / 55f,
                (i % 3).toFloat(),
                ((seed shr 16) % 628) / 100f,
            )
        }
    }
    Canvas(modifier = modifier) {
        val t = if (motionEnabled) phase.value else 0.18f
        val angle = t * 2f * PI.toFloat()
        // Drifting glows.
        val glowA = Offset(
            size.width * (0.22f + 0.10f * cos(angle)),
            size.height * (0.20f + 0.06f * sin(angle)),
        )
        val glowB = Offset(
            size.width * (0.82f + 0.09f * cos(angle + 2.4f)),
            size.height * (0.78f + 0.07f * sin(angle + 2.4f)),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = 0.13f), Color.Transparent),
                center = glowA,
                radius = size.width * 0.55f,
            ),
            radius = size.width * 0.55f,
            center = glowA,
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(YosraGold.copy(alpha = 0.08f), Color.Transparent),
                center = glowB,
                radius = size.width * 0.48f,
            ),
            radius = size.width * 0.48f,
            center = glowB,
        )
        // Rising particles with a gentle sideways wobble.
        for (p in particles) {
            val rise = (t * p[1] + p[0]) % 1f
            val y = size.height * (1f - rise)
            val x = size.width * p[0] +
                sin(angle * 2f + p[4]) * size.width * 0.012f
            val fade = sin(rise * PI.toFloat()).coerceIn(0f, 1f)
            val color = when (p[3].toInt()) {
                0 -> accent
                1 -> YosraGold
                else -> YosraTeal
            }
            drawCircle(
                color = color.copy(alpha = 0.34f * fade),
                radius = p[2],
                center = Offset(x, y),
            )
        }
    }
}

/**
 * Breathing pulse rings behind the connect button: slow sonar rings while
 * disconnected, a brighter success ripple + calm breathing glow once
 * connected, faster rings while connecting. Draw-phase only.
 */
@Composable
internal fun YosraPulseRings(
    state: ConnectionState,
    accent: Color,
    diameter: Dp,
    motionEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "yosra-pulse")
    val cycleMs = when (state) {
        ConnectionState.CONNECTING -> 1_600
        ConnectionState.CONNECTED -> 3_600
        else -> 2_800
    }
    val phase = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = cycleMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "yosra-pulse-phase",
    )
    // One-shot success ripple whenever the tunnel comes up.
    var success by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(state) {
        if (state == ConnectionState.CONNECTED) {
            val start = System.nanoTime()
            while (true) {
                val elapsed = (System.nanoTime() - start) / 1_000_000f
                success = (elapsed / 1_400f).coerceIn(0f, 1f)
                if (success >= 1f) break
                delay(16)
            }
        } else {
            success = 0f
        }
    }
    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val base = diameter.toPx() / 2f
        val maxReach = (minOf(size.width, size.height) / 2f - base).coerceAtLeast(0f)
        if (motionEnabled) {
            val t = phase.value
            val ringCount = 3
            for (i in 0 until ringCount) {
                val local = (t + i.toFloat() / ringCount) % 1f
                val eased = 1f - (1f - local) * (1f - local)
                val alpha = (1f - local) * when (state) {
                    ConnectionState.CONNECTED -> 0.20f
                    ConnectionState.CONNECTING -> 0.42f
                    ConnectionState.ERROR -> 0.30f
                    else -> 0.34f
                }
                if (alpha <= 0.004f) continue
                drawCircle(
                    color = accent.copy(alpha = alpha),
                    radius = base + maxReach * eased,
                    center = center,
                    style = Stroke(width = 1.6f + 1.4f * (1f - local)),
                )
            }
            if (success > 0f && success < 1f) {
                val eased = 1f - (1f - success) * (1f - success)
                drawCircle(
                    color = YosraGold.copy(alpha = 0.55f * (1f - success)),
                    radius = base + maxReach * 1.15f * eased,
                    center = center,
                    style = Stroke(width = 3f),
                )
            }
        }
    }
}

/**
 * Staggered entrance: each home element fades/rises in with a small delay
 * based on its index. Runs once per composition of the home screen.
 */
@Composable
internal fun Modifier.yosraEntrance(index: Int): Modifier {
    var shown by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        delay(70L * index)
        val start = System.nanoTime()
        while (true) {
            val elapsed = (System.nanoTime() - start) / 1_000_000f
            shown = (elapsed / 520f).coerceIn(0f, 1f)
            if (shown >= 1f) break
            delay(16)
        }
    }
    val progress by animateFloatAsState(
        targetValue = shown,
        animationSpec = tween(durationMillis = 60, easing = FastOutSlowInEasing),
        label = "yosra-entrance-$index",
    )
    return this.graphicsLayer {
        val eased = 1f - (1f - progress) * (1f - progress)
        alpha = eased
        translationY = (1f - eased) * 42f
        scaleX = 0.97f + 0.03f * eased
        scaleY = 0.97f + 0.03f * eased
    }
}
