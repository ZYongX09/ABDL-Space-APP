// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android adaptation of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f,
// coui-ui/effect/COUIMaterialEffect.kt (materialPanel draw order and hover/spotlight).

package org.joinmastodon.android.ui.glass.coloros.effect

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.isSupported
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.joinmastodon.android.ui.glass.coloros.blur.TopBarMaterialTier
import org.joinmastodon.android.ui.glass.coloros.blur.ViewBlurDefaults
import org.joinmastodon.android.ui.glass.coloros.colorOsColors
import kotlin.math.abs

/**
 * Append after touch motion, outer shadow and (when [useInPlaceFill] is false) any captured
 * backdrop fill. Do not clip this entire modifier: the spot/hover use the plain round rect,
 * while the stroke's own SDF and the content are drawn outside that clip, as in COUI.
 * [enabled] controls interaction/showing hover, not the surface's material or edge visibility.
 */
@Composable
internal fun Modifier.colorOsTopBarEffects(
    isDark: Boolean,
    interactionSource: MutableInteractionSource,
    cornerRadius: Dp = 20.dp,
    enabled: Boolean = true,
    useInPlaceFill: Boolean = true,
): Modifier {
    val colors = colorOsColors(isDark)
    val spot = remember { SpotLightState() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val hover = remember { Animatable(0f) }
    LaunchedEffect(hovered, enabled) {
        hover.animateTo(
            targetValue = if (hovered && enabled) 1f else 0f,
            animationSpec = spring(dampingRatio = 1f, stiffness = 438.65f),
        )
    }
    val blendSupported = remember { BlendMode.ColorDodge.isSupported() && BlendMode.Luminosity.isSupported() }
    val fill = ViewBlurDefaults.topBar(TopBarMaterialTier.Default, isDark)
    return topBarSpotLightInput(spot, enabled = enabled).drawWithCache {
        val radius = minOf(cornerRadius.toPx(), size.width * 0.5f, size.height * 0.5f)
        val outline = Path().apply { addRoundRect(RoundRect(size.toRect(), CornerRadius(radius))) }
        val capsule = abs(size.width - size.height) >= 0.5f
        val stroke = MaterialStrokePresets.topBar(isDark, capsule, TopBarMaterialTier.Default, inBlurredWindow = false)
        val strokePainter = MaterialStrokePainter(
            stroke, size.width, size.height, radius, radius, if (capsule) 1f else 2f,
            stroke.lineWidth.toPx(), density, framework = true,
        )
        val spotPainter = FrameworkSpotLightPainter(spot, SpotLightType.OpaqueSmall2, isDark)
        onDrawWithContent {
            clipPath(outline) {
                if (useInPlaceFill) {
                    if (blendSupported && canDrawMaterialLighting()) {
                        drawRect(fill.layer1, blendMode = fill.mode1)
                        drawRect(fill.layer2, blendMode = fill.mode2)
                    } else {
                        drawRect(colors.bar)
                    }
                }
                if (enabled) spotPainter.draw(this)
                val hoverAlpha = hover.value.coerceIn(0f, 1f)
                if (hoverAlpha > 0f) drawRect(colors.hover, alpha = hoverAlpha)
            }
            strokePainter.draw(this)
            drawContent()
        }
    }
}
