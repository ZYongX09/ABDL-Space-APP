// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android subset of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-blur/MaterialBlur.kt.
// The material shader is retained unchanged in shader/MaterialMixShader.kt.

package org.joinmastodon.android.ui.glass.coloros.blur

import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import org.joinmastodon.android.ui.glass.coloros.blur.internal.BLUR_RADIUS_TO_SIGMA
import org.joinmastodon.android.ui.glass.coloros.blur.internal.kernelRadius
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Two sequential mixes, preserving the popup's SDR luminosity then overlay. */
enum class MaterialBlendMode(internal val usesDodge: Boolean, internal val usesLuminosity: Boolean) {
    Overlay(false, false), ColorDodge(true, false), GlowOverlay(false, true), GlowColorDodge(true, true),
}

@Immutable
data class MaterialBlurStyle(
    val blurRadiusPx: Float,
    val mixColor: Color,
    val blendColor: Color,
    val blendMode: MaterialBlendMode,
)

object MaterialBlurDefaults {
    const val PopupBlurRadiusPx = 160f
    const val NoiseCoefficient = 0.005f

    fun popup(isDark: Boolean, hdr: Boolean = false): MaterialBlurStyle = when {
        hdr && isDark -> PopupHdrDark
        hdr -> PopupHdrLight
        isDark -> PopupDark
        else -> PopupLight
    }

    private val PopupLight = MaterialBlurStyle(PopupBlurRadiusPx, Color(0x99CDCDCD), Color(0xBFEEEEEE), MaterialBlendMode.GlowOverlay)
    private val PopupDark = MaterialBlurStyle(PopupBlurRadiusPx, Color(0x99262626), Color(0x99262626), MaterialBlendMode.GlowOverlay)
    private val PopupHdrLight = MaterialBlurStyle(PopupBlurRadiusPx, Color(0xDC7A7A7A), Color(0xC8868686), MaterialBlendMode.ColorDodge)
    private val PopupHdrDark = MaterialBlurStyle(PopupBlurRadiusPx, Color(0x50262626), Color(0x990F0F0F), MaterialBlendMode.Overlay)
}

/** Matches the COUI port's Gaussian spread for the renderer's four-pass Kawase schedule. */
fun couiMaterialBlurRadius(radiusPx: Float): Float {
    if (!radiusPx.isFinite() || radiusPx <= 0f) return 0f
    val half = radiusPx / 2f
    val passes = ceil(half).toInt().coerceIn(1, 4)
    val step = half / passes
    var sumSquares = 1f // Initial pass at step, then i * step.
    for (i in 1 until passes) sumSquares += i * i
    return step * sqrt(0.8f * sumSquares) / BLUR_RADIUS_TO_SIGMA
}

fun Modifier.couiMaterialBlur(
    backdrop: Backdrop,
    style: MaterialBlurStyle,
    shape: Shape = RectangleShape,
    fraction: Float = 1f,
    enabled: Boolean = true,
    noiseCoefficient: Float = MaterialBlurDefaults.NoiseCoefficient,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
    fallbackColor: Color = Color.Unspecified,
): Modifier {
    val strength = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    val radiusPx = if (style.blurRadiusPx.isFinite()) (style.blurRadiusPx * strength).roundToInt().toFloat() else 0f
    val radius = kernelRadius(couiMaterialBlurRadius(radiusPx))
    return drawBackdrop(
        backdrop = backdrop,
        shape = shape,
        effects = BackdropEffects(
            radiusX = radius,
            material = style,
            materialStrength = strength,
            // A zero radius skips the dither, like the reference material's no-blur branch.
            dither = if (radius > 0f && noiseCoefficient.isFinite()) noiseCoefficient.coerceIn(0f, 1f) else 0f,
        ),
        enabled = enabled,
        layerBlock = layerBlock,
        fallbackColor = fallbackColor,
    )
}
