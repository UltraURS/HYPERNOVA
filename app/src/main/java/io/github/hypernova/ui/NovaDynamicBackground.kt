// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.ui

import android.animation.ValueAnimator
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.dp
import io.github.hypernova.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

private const val ORBIT_PERIOD_MS = 22_000L

/**
 * Animated orbital and radial-glow backdrop shared by Home and About pages.
 * Uses frame-driven draw-phase reads so animation never stalls after page transitions.
 */
@Composable
fun NovaDynamicBackground(
    modifier: Modifier = Modifier,
    active: Boolean = true,
) {
    val skyTop = colorResource(R.color.nova_sky_top)
    val skyBottom = colorResource(R.color.nova_sky_bottom)
    val glowBlue = colorResource(R.color.nova_glow_blue)
    val glowCyan = colorResource(R.color.nova_glow_cyan)
    val starlight = colorResource(R.color.nova_starlight)
    val orbitBlue = colorResource(R.color.nova_orbit_blue)
    val orbitCyan = colorResource(R.color.nova_orbit_cyan)

    var phaseRad by remember { mutableDoubleStateOf(currentOrbitPhase()) }

    LaunchedEffect(active) {
        if (!active || !ValueAnimator.areAnimatorsEnabled()) {
            phaseRad = 0.0
            return@LaunchedEffect
        }
        while (true) {
            withFrameMillis {
                if (ValueAnimator.areAnimatorsEnabled()) {
                    phaseRad = currentOrbitPhase()
                }
            }
        }
    }

    Canvas(modifier = modifier) {
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas

        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(skyTop, skyBottom),
                startY = 0f,
                endY = height,
            ),
        )

        val phase = phaseRad
        val driftX = cos(phase).toFloat() * 0.10f
        val driftY = sin(phase).toFloat() * 0.09f
        val glowRadius = max(width, height) * 0.68f
        val starRadius = max(width, height) * 0.50f

        drawRadialGlow(
            color = glowBlue,
            center = Offset(width * (0.10f + driftX), height * (0.75f + driftY)),
            radius = glowRadius,
        )
        drawRadialGlow(
            color = glowCyan,
            center = Offset(width * (0.94f - driftX), height * (0.28f - driftY)),
            radius = glowRadius,
        )
        drawRadialGlow(
            color = starlight,
            center = Offset(width * (0.46f + driftX * 0.3f), height * (0.24f + driftY * 0.35f)),
            radius = starRadius,
        )

        val orbitHalfW = width * 0.76f
        val orbitHalfH = width * 0.34f
        val strokePx = 1.25.dp.toPx()
        translate(left = width * 0.48f, top = height * 0.30f) {
            rotate(degrees = -26f, pivot = Offset.Zero) {
                drawOval(
                    brush = Brush.linearGradient(
                        colors = listOf(orbitBlue, orbitCyan),
                        start = Offset(-orbitHalfW, 0f),
                        end = Offset(orbitHalfW, 0f),
                    ),
                    topLeft = Offset(-orbitHalfW, -orbitHalfH),
                    size = Size(orbitHalfW * 2f, orbitHalfH * 2f),
                    style = Stroke(width = strokePx),
                )
            }
        }
    }
}

private fun currentOrbitPhase(): Double {
    val cyclePos = SystemClock.uptimeMillis() % ORBIT_PERIOD_MS
    return cyclePos * (2.0 * PI / ORBIT_PERIOD_MS)
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawRadialGlow(
    color: Color,
    center: Offset,
    radius: Float,
) {
    if (radius <= 0f) return
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color, Color.Transparent),
            center = center,
            radius = radius,
        ),
        radius = radius,
        center = center,
    )
}
