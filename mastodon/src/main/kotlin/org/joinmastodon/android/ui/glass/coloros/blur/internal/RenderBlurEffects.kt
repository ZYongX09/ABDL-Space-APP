// Copyright 2026, compose-coui-ui contributors
// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android subset of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-blur/internal/BlurEffect.kt
// and internal/RenderEffectCompat.android.kt. No general pre/post branches in the backdrop ramp.

package org.joinmastodon.android.ui.glass.coloros.blur.internal

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.unit.IntSize
import org.joinmastodon.android.ui.glass.coloros.blur.ProgressiveBlur
import org.joinmastodon.android.ui.glass.coloros.shader.Api33Shaders
import org.joinmastodon.android.ui.glass.coloros.shader.BLUR_SHADER_BY_TAP
import org.joinmastodon.android.ui.glass.coloros.shader.ColorOsShaderCache
import org.joinmastodon.android.ui.glass.coloros.shader.MAX_BLUR_TAPS
import org.joinmastodon.android.ui.glass.coloros.shader.PROGRESSIVE_BLUR_MAX_TAP
import org.joinmastodon.android.ui.glass.coloros.shader.PROGRESSIVE_LEVEL_FRACTION_0
import org.joinmastodon.android.ui.glass.coloros.shader.PROGRESSIVE_LEVEL_FRACTION_1
import org.joinmastodon.android.ui.glass.coloros.shader.PROGRESSIVE_LEVEL_FRACTION_2
import org.joinmastodon.android.ui.glass.coloros.shader.PROGRESSIVE_LEVEL_MASK_SHADER
import org.joinmastodon.android.ui.glass.coloros.shader.UNPREMUL_SHADER
import org.joinmastodon.android.ui.glass.coloros.shader.progressiveBlurShaderForTap
import org.joinmastodon.android.ui.glass.coloros.shader.progressiveLoopTapBound
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Per draw node, not per shader or per level. Uniform lengths match the compiled tap variant. */
internal class BlurScratch {
    private val raw = DoubleArray(BLUR_KERNEL_REACH + 1)
    private val offsets = FloatArray(MAX_BLUR_TAPS)
    private val weights = FloatArray(MAX_BLUR_TAPS)
    private val shaderOffsets = arrayOfNulls<FloatArray>(MAX_BLUR_TAPS + 1)
    private val shaderWeights = arrayOfNulls<FloatArray>(MAX_BLUR_TAPS + 1)

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun effect(shaders: ColorOsShaderCache, sigmaX: Float, sigmaY: Float, factor: Int, texture: IntSize): RenderEffect? {
        val exp = factor.countTrailingZeroBits()
        val horizontal = axis(shaders, sigmaX, exp, texture, horizontal = true)
        val vertical = axis(shaders, sigmaY, exp, texture, horizontal = false)
        return horizontal.followedBy(vertical)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun axis(shaders: ColorOsShaderCache, sigma: Float, exp: Int, tex: IntSize, horizontal: Boolean): RenderEffect? {
        if (sigma <= 0f) return null
        val pairs = computeBlurParamsInto(adjustedVarianceForExp(sigma * sigma, exp), raw, offsets, weights)
        if (pairs == 0) return null
        val taps = shaderOffsets[pairs] ?: FloatArray(pairs * 2).also { shaderOffsets[pairs] = it }
        val amplitudes = shaderWeights[pairs] ?: FloatArray(pairs).also { shaderWeights[pairs] = it }
        for (i in 0 until pairs) {
            taps[i * 2] = if (horizontal) offsets[i] else 0f
            taps[i * 2 + 1] = if (horizontal) 0f else offsets[i]
            amplitudes[i] = weights[i]
        }
        return shaders.effect(BLUR_SHADER_BY_TAP[pairs]) {
            set("in_blurOffset", taps)
            set("in_blurWeight", amplitudes)
            set("in_maxCoord", tex.width - 0.5f, tex.height - 0.5f)
        }
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal fun RenderEffect?.followedBy(next: RenderEffect?): RenderEffect? = when {
    next == null -> this
    this == null -> next
    else -> Api33Shaders.chain(this, next)
}

internal data class ProgressiveBand(val x: Float, val y: Float, val full: Float, val zero: Float, val exponent: Float) {
    val sharpStart: Float get() = full + (zero - full) * (2f / 3f).pow(1f / exponent)

    fun strength(projectedPx: Float): Float = 1f - ((projectedPx - full) / (zero - full)).coerceIn(0f, 1f).pow(exponent)

    fun localTo(left: Float, top: Float, factor: Int): ProgressiveBand {
        val shift = x * left + y * top
        return copy(full = (full - shift) / factor, zero = (zero - shift) / factor)
    }
}

internal fun progressiveBand(gradient: ProgressiveBlur, width: Float, height: Float): ProgressiveBand {
    val radians = gradient.angle * (PI / 180.0)
    val x = cos(radians).toFloat()
    val y = sin(radians).toFloat()
    val minimum = minOf(0f, x * width) + minOf(0f, y * height)
    val maximum = maxOf(0f, x * width) + maxOf(0f, y * height)
    val full = minimum + gradient.startFraction * (maximum - minimum)
    val zero = minimum + gradient.endFraction * (maximum - minimum)
    return ProgressiveBand(x, y, full, if (abs(zero - full) < 0.001f) full + 0.001f else zero, gradient.curve.coerceIn(0.05f, 20f))
}

/** Bounding rectangle of the ramp's last third, plus only the tap reach needed to filter it. */
internal fun sharpBandBounds(band: ProgressiveBand, width: Float, height: Float, margin: Float): Rect? {
    val threshold = band.sharpStart
    val sign = if (band.zero >= band.full) 1f else -1f
    var left = Float.POSITIVE_INFINITY
    var top = Float.POSITIVE_INFINITY
    var right = Float.NEGATIVE_INFINITY
    var bottom = Float.NEGATIVE_INFINITY
    fun include(x: Float, y: Float) {
        left = minOf(left, x)
        top = minOf(top, y)
        right = maxOf(right, x)
        bottom = maxOf(bottom, y)
    }
    val xs = floatArrayOf(0f, width, width, 0f)
    val ys = floatArrayOf(0f, 0f, height, height)
    for (i in 0..3) {
        val j = (i + 1) and 3
        val di = (xs[i] * band.x + ys[i] * band.y - threshold) * sign
        val dj = (xs[j] * band.x + ys[j] * band.y - threshold) * sign
        if (di >= 0f) include(xs[i], ys[i])
        if ((di < 0f) != (dj < 0f)) {
            val t = di / (di - dj)
            include(xs[i] + (xs[j] - xs[i]) * t, ys[i] + (ys[j] - ys[i]) * t)
        }
    }
    if (left > right || top > bottom) return null
    return Rect(maxOf(0f, left - margin), maxOf(0f, top - margin), minOf(width, right + margin), minOf(height, bottom + margin))
}

internal fun progressiveScale(sigma: Float): Int {
    val middle = sigma * PROGRESSIVE_LEVEL_FRACTION_1
    return 1 shl downScaleExpFor(middle * middle)
}

/** Android RenderEffect DAG: three graduated Gaussian levels, then native sharp at 1×. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal fun progressiveStack(shaders: ColorOsShaderCache, sigmaX: Float, sigmaY: Float, factor: Int, band: ProgressiveBand): RenderEffect {
    val variance = IMPLIED_BOX_VARIANCE[factor.countTrailingZeroBits()]
    fun sigma(sigma: Float, fraction: Float): Float {
        val target = sigma * fraction
        val residual = (target * target - variance) / (factor * factor)
        return if (residual > 0.01f) sqrt(residual) else 0f
    }
    fun blurAt(fraction: Float) = Api33Shaders.gaussian(sigma(sigmaX, fraction), sigma(sigmaY, fraction))
    val light = blurAt(PROGRESSIVE_LEVEL_FRACTION_2)
    var level = if (light != null) Api33Shaders.chain(light, shaders.effect(UNPREMUL_SHADER)) else Api33Shaders.identity()
    level = Api33Shaders.compositeOver(level, blurAt(PROGRESSIVE_LEVEL_FRACTION_1).followedBy(rampMask(shaders, band, 2f, 3f))!!)
    level = Api33Shaders.compositeOver(level, blurAt(PROGRESSIVE_LEVEL_FRACTION_0).followedBy(rampMask(shaders, band, 1f, 3f))!!)
    return if (factor == 1) Api33Shaders.compositeOver(level, rampMask(shaders, band, -2f, -3f)) else level
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun rampMask(shaders: ColorOsShaderCache, band: ProgressiveBand, level: Float, slope: Float) =
    shaders.effect(PROGRESSIVE_LEVEL_MASK_SHADER) {
        set("in_gradAxis", band.x, band.y)
        set("in_gradBand", band.full, band.zero)
        set("in_curve", band.exponent)
        set("in_level", level)
        set("in_slope", slope)
    }

internal fun sharpLoopRadius(sigma: Float, factor: Int): Float {
    val light = sigma * PROGRESSIVE_LEVEL_FRACTION_2
    return (2f * sqrt(maxOf(light * light, IMPLIED_BOX_VARIANCE[factor.countTrailingZeroBits()])) - 1f)
        .coerceIn(0f, PROGRESSIVE_BLUR_MAX_TAP.toFloat())
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal fun progressiveSharpEffect(
    shaders: ColorOsShaderCache,
    radiusX: Float,
    radiusY: Float,
    band: ProgressiveBand,
    textureSize: IntSize,
): RenderEffect {
    val start = band.sharpStart
    val loopZero = if (abs(band.zero - start) >= 0.001f) band.zero else start + 0.001f
    val hasX = radiusX >= 0.5f
    val hasY = radiusY >= 0.5f
    fun loop(horizontal: Boolean, radius: Float, masked: Boolean): RenderEffect =
        shaders.effect(progressiveBlurShaderForTap(progressiveLoopTapBound(radius), masked)) {
            set("in_maxCoord", textureSize.width - 0.5f, textureSize.height - 0.5f)
            set("in_step", if (horizontal) 1f else 0f, if (horizontal) 0f else 1f)
            set("in_maxRadius", radius)
            set("in_gradAxis", band.x, band.y)
            set("in_gradBand", start, loopZero)
            set("in_curve", 1f)
            if (masked) {
                set("in_maskBand", band.full, band.zero)
                set("in_maskCurve", band.exponent)
            }
        }
    return when {
        hasX && hasY -> Api33Shaders.chain(loop(true, radiusX, false), loop(false, radiusY, true))
        hasX -> loop(true, radiusX, true)
        hasY -> loop(false, radiusY, true)
        else -> rampMask(shaders, band, -2f, -3f)
    }
}
