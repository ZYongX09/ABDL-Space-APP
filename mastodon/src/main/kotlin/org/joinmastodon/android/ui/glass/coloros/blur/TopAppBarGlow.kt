// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android adaptation of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-blur/TopAppBarGlow.kt.

package org.joinmastodon.android.ui.glass.coloros.blur

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import org.joinmastodon.android.ui.glass.coloros.blur.internal.kernelRadius

object TopAppBarGlowDefaults {
    const val BlurRadiusPx = 30f
    val AlphaScrollThreshold = 30.dp
    val ExtraHeight = 24.dp
    val Gradient = ProgressiveBlur(angle = 90f, startFraction = 0f, endFraction = 1f, curve = 3f)
}

internal fun topAppBarGlowAlpha(scrollPx: Float, thresholdPx: Float): Float =
    if (scrollPx.isFinite() && thresholdPx > 0f) (scrollPx / thresholdPx).coerceIn(0f, 1f) else 0f

/** COUI's cubic condensed-light ramp, without any colour blend or dither pass. */
@Composable
fun BoxScope.TopAppBarGlow(
    backdrop: Backdrop,
    scrollOffsetPx: Float,
    isDark: Boolean,
    baseColor: Color,
    modifier: Modifier = Modifier,
    blurRadiusPx: Float = TopAppBarGlowDefaults.BlurRadiusPx,
    shape: Shape = RectangleShape,
    enabled: Boolean = false,
    content: @Composable () -> Unit = {},
) {
    if (!enabled) return
    val gradient = remember(baseColor, isDark) {
        if (isDark) Brush.verticalGradient(0f to baseColor.copy(alpha = 0.4f), 1f to baseColor.copy(alpha = 0f))
        else Brush.verticalGradient(0f to baseColor.copy(alpha = 1f), 0.6f to baseColor.copy(alpha = 0.7f), 1f to baseColor.copy(alpha = 0f))
    }
    Box(
        modifier = modifier.matchParentSize().drawBackdrop(
            backdrop = backdrop,
            shape = shape,
            effects = BackdropEffects(radiusX = kernelRadius(blurRadiusPx), gradient = TopAppBarGlowDefaults.Gradient),
            onDrawSurface = { drawRect(gradient) },
            surfaceAlpha = { topAppBarGlowAlpha(scrollOffsetPx, TopAppBarGlowDefaults.AlphaScrollThreshold.toPx()) },
            fadeContent = true,
            onDrawFallback = {
                // Unsupported/unready: just the opaque app bar, no alpha fade or extra strip.
                val height = (size.height - TopAppBarGlowDefaults.ExtraHeight.toPx()).coerceAtLeast(0f)
                if (height > 0f) drawRect(baseColor.copy(alpha = 1f), size = Size(size.width, height))
            },
        ),
    ) { content() }
}
