// Copyright 2026, compose-coui-ui contributors
// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android subset of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-blur/internal/Shaders.kt.

package org.joinmastodon.android.ui.glass.coloros.shader

/** Builds a separable Blur shader with [tapCount] symmetric tap pairs (1..7). */
internal fun buildBlurShader(tapCount: Int): String {
    require(tapCount in 1..MAX_BLUR_TAPS)
    return """
    uniform shader child;
    uniform float2 in_blurOffset[$tapCount];
    uniform float in_blurWeight[$tapCount];
    uniform float2 in_maxCoord;

    half4 main(float2 xy) {
        half4 color = half4(0);
        for (int i = 0; i < $tapCount; i++) {
            float2 offset = in_blurOffset[i];
            float2 c1 = clamp(xy + offset, float2(0.5), in_maxCoord);
            float2 c2 = clamp(xy - offset, float2(0.5), in_maxCoord);
            color += (child.eval(c1) + child.eval(c2)) * half(in_blurWeight[i]);
        }
        if (color.a > 0.0039) {
            return half4(color.rgb / color.a, 1.0);
        }
        return color;
    }
"""
}

/** Maximum number of tap pairs for the Blur shader. */
internal const val MAX_BLUR_TAPS = 7

/** Pre-built per-tap-count shader sources; index 0 is unused. */
internal val BLUR_SHADER_BY_TAP: Array<String> = Array(MAX_BLUR_TAPS + 1) { i ->
    if (i == 0) "" else buildBlurShader(i)
}

/** Loop bound (± taps) for the progressive Blur shader; covers the max downscaled kernel radius. */
internal const val PROGRESSIVE_BLUR_MAX_TAP = 24

/**
 * Builds the separable **progressive** Blur shader: each fragment derives a per-pixel radius from
 * the two-point gradient and runs a 1D Gaussian up to it (`σ = radius·0.5 + 0.5`). The radius
 * follows the reference gradient blur's falloff, i.e.
 * `radius = maxRadius · (1 − raw^curve)` with `raw` the linear 0..1 position along the band; every
 * shader below shapes `raw` with the same bare power so the stack stays in lockstep. Adjacent taps
 * are merged into one bilinear fetch at their weight-averaged fractional offset (the per-pixel-σ
 * analogue of [buildBlurShader]'s static pair merge; child sampling is bilinear on both
 * platforms), sampled as symmetric ± pairs with the center hoisted out — halving the texture
 * fetches. The loop bound [maxTap] must be an EVEN compile-time constant (AGSL) — pick it via
 * [progressiveLoopTapBound] so a small max radius doesn't pay for [PROGRESSIVE_BLUR_MAX_TAP]
 * unrolled iterations per fragment.
 *
 * The outermost tap feathers in over its last pixel of reach (`clamp(radius − i + 1, 0, 1)`),
 * keeping the kernel — its normalization AND the merged offsets — continuous in radius: a hard
 * cutoff drops taps with weight up to `e⁻² ≈ 0.135` as the per-pixel radius crosses integer
 * offsets, which reads as equal-radius stripes along the gradient. The feather also makes the
 * kernel collapse smoothly to identity at radius 0, so the early-exit is a pure fast path for
 * the clear plateau, not a visible switch.
 *
 * With [masked], the sharp overlay's clear-end cross-fade weight (`smoothstep(clamp(3·raw′ − 2))`
 * over its own `in_maskBand`/`in_maskCurve`) is folded into the output, saving the separate
 * [PROGRESSIVE_LEVEL_MASK_SHADER] pass; fully-masked fragments (the band bbox's reach margin,
 * where the radius is at its most expensive) skip the kernel outright.
 */
internal fun buildProgressiveBlurShader(maxTap: Int, masked: Boolean = false): String {
    require(maxTap % 2 == 0) { "maxTap must be even for pair merging" }
    val maskUniforms = if (masked) {
        """
    uniform float2 in_maskBand;
    uniform float in_maskCurve;
"""
    } else {
        ""
    }
    val maskWeight = if (masked) {
        """
        float mraw = clamp((p - in_maskBand.x) / (in_maskBand.y - in_maskBand.x), 0.0, 1.0);
        mraw = pow(mraw, in_maskCurve);
        float mw = clamp(mraw * 3.0 - 2.0, 0.0, 1.0);
        mw = mw * mw * (3.0 - 2.0 * mw);
        if (mw <= 0.0) {
            return half4(0.0);
        }
"""
    } else {
        "        float mw = 1.0;"
    }
    return """
    uniform shader child;
    uniform float2 in_maxCoord;
    uniform float2 in_step;
    uniform float in_maxRadius;
    uniform float2 in_gradAxis;
    uniform float2 in_gradBand;
    uniform float in_curve;
$maskUniforms
    half4 main(float2 xy) {
        float p = dot(xy, in_gradAxis);
$maskWeight
        float raw = clamp((p - in_gradBand.x) / (in_gradBand.y - in_gradBand.x), 0.0, 1.0);
        float intensity = 1.0 - pow(raw, in_curve);
        float radius = in_maxRadius * intensity;
        if (radius <= 0.0) {
            half4 s = child.eval(clamp(xy, float2(0.5), in_maxCoord));
            if (s.a > 0.0039) {
                return half4(s.rgb / s.a, 1.0) * half(mw);
            }
            return s * half(mw);
        }
        float inv2s2 = -1.0 / (2.0 * (radius * 0.5 + 0.5) * (radius * 0.5 + 0.5));
        half4 color = child.eval(clamp(xy, float2(0.5), in_maxCoord));
        float total = 1.0;
        for (int j = 0; j < ${maxTap / 2}; j++) {
            float a = float(2 * j + 1);
            float ra = clamp(radius - a + 1.0, 0.0, 1.0);
            if (ra <= 0.0) continue;
            float b = a + 1.0;
            float wa = exp(a * a * inv2s2) * ra;
            float wb = exp(b * b * inv2s2) * clamp(radius - b + 1.0, 0.0, 1.0);
            float wsum = wa + wb;
            float2 o = ((a * wa + b * wb) / wsum) * in_step;
            color += (child.eval(clamp(xy + o, float2(0.5), in_maxCoord)) +
                child.eval(clamp(xy - o, float2(0.5), in_maxCoord))) * half(wsum);
            total += 2.0 * wsum;
        }
        color = color / half(max(total, 0.0001));
        if (color.a > 0.0039) {
            return half4(color.rgb / color.a, 1.0) * half(mw);
        }
        return color * half(mw);
    }
"""
}

/** Lazily built progressive Blur shader sources, indexed by tap bound; second array = masked. */
private val PROGRESSIVE_BLUR_SHADER_BY_TAP = arrayOfNulls<String>(PROGRESSIVE_BLUR_MAX_TAP + 1)
private val PROGRESSIVE_BLUR_SHADER_MASKED_BY_TAP = arrayOfNulls<String>(PROGRESSIVE_BLUR_MAX_TAP + 1)

/** The progressive Blur shader source with loop bound [tapBound] (from [progressiveLoopTapBound]). */
internal fun progressiveBlurShaderForTap(tapBound: Int, masked: Boolean = false): String {
    val cache = if (masked) PROGRESSIVE_BLUR_SHADER_MASKED_BY_TAP else PROGRESSIVE_BLUR_SHADER_BY_TAP
    return cache[tapBound] ?: buildProgressiveBlurShader(tapBound, masked).also { cache[tapBound] = it }
}

/**
 * Compile-time loop bound for [maxRadius]: the next multiple of 4 covering it, capped at
 * [PROGRESSIVE_BLUR_MAX_TAP]. Quantizing keeps the shader-variant count small (and an animating
 * radius from recompiling per frame) while a small radius skips most of the unrolled iterations
 * the full bound would cost per fragment.
 */
internal fun progressiveLoopTapBound(maxRadius: Float): Int {
    val needed = kotlin.math.ceil(maxRadius).toInt()
    return (((needed + 3) / 4) * 4).coerceIn(4, PROGRESSIVE_BLUR_MAX_TAP)
}

/** Gaussian sigma fractions of the three graduated composite levels (`blur0` … `blur2`). */
internal const val PROGRESSIVE_LEVEL_FRACTION_0 = 1.0f
internal const val PROGRESSIVE_LEVEL_FRACTION_1 = 0.4f
internal const val PROGRESSIVE_LEVEL_FRACTION_2 = 0.13f

/**
 * Renormalizes a premultiplied blur result to opaque — [buildBlurShader]'s unpremul terminator as
 * a standalone pass. Chained after the Android progressive stack's unmasked base blur, the one
 * level whose alpha nothing else renormalizes (masked levels get it inline from
 * [PROGRESSIVE_LEVEL_MASK_SHADER]; the portable reference composite applies it as its own terminator).
 */
internal const val UNPREMUL_SHADER = """
    uniform shader child;

    half4 main(float2 xy) {
        half4 c = child.eval(xy);
        if (c.a > 0.0039) {
            return half4(c.rgb / c.a, 1.0);
        }
        return c;
    }
"""

/**
 * Band mask for the progressive composite: weight `clamp(in_level − in_slope·raw, 0, 1)` of the
 * smoothstepped gradient. `in_slope = 3`, `in_level` ∈ {1, 2} = the level stops of the Android
 * stack DAG (equivalent to a linear mixing chain); `in_level = in_slope = 1` = the
 * continuous `1 − raw` ramp for the post-effect chain; `in_level = −2`, `in_slope = −3` = the
 * rising `clamp(3·raw − 2, 0, 1)` ramp masking the sharp end (the full-resolution overlay, or the
 * Android stack's native source level at full resolution). The clamped
 * weight is smoothstepped to match the composite's per-segment fractions:
 * `s(1 − x) = 1 − s(x)` keeps the Android level masks complementary to the mix chain, so both
 * platforms zero the walk's derivative at the segment stops alike. The child is renormalized to
 * opaque before weighting — this is the Android masked levels' unpremul terminator (their native
 * blurs mix in the padding ring's transparency), folded in here to save a pass; a no-op for the
 * already-opaque children of the other mask uses.
 */
internal const val PROGRESSIVE_LEVEL_MASK_SHADER = """
    uniform shader child;
    uniform float2 in_gradAxis;
    uniform float2 in_gradBand;
    uniform float in_curve;
    uniform float in_level;
    uniform float in_slope;

    half4 main(float2 xy) {
        float p = dot(xy, in_gradAxis);
        float raw = clamp((p - in_gradBand.x) / (in_gradBand.y - in_gradBand.x), 0.0, 1.0);
        raw = pow(raw, in_curve);
        float w = clamp(in_level - raw * in_slope, 0.0, 1.0);
        w = w * w * (3.0 - 2.0 * w);
        half4 c = child.eval(xy);
        if (c.a > 0.0039) {
            c = half4(c.rgb / c.a, 1.0);
        }
        return c * half(w);
    }
"""

/** Noise dithering shader — 3-channel pseudo-random anti-banding. */
internal const val NOISE_DITHER_SHADER = """
    uniform shader child;
    uniform float noise_coeff;

    half4 main(float2 xy) {
        float3 d = float3(
            dot(xy, float2(6.9898, 78.233)),
            dot(xy, float2(7.9898, 78.233)),
            dot(xy, float2(8.9898, 78.233))
        );
        float3 n = (fract(sin(d) * float3(43734.5453, 43745.5453, 43767.5453)) - 0.5) * noise_coeff;
        half4 color = child.eval(xy);
        half3 delta = half3(n.x + n.y, n.x + n.z, n.y + n.z);
        return half4(clamp(color.rgb + delta * color.a, half3(0), half3(color.a)), color.a);
    }
"""

/** 2× downsample — 4-tap ±0.25 dual-filter, 9-tap tent footprint. */
internal const val DOWNSAMPLE_2X_SHADER = """
    uniform shader child;
    uniform float2 maxCoord;
    half4 main(float2 xy) {
        float2 minCoord = float2(0.5);
        half4 color = half4(0);
        color += child.eval(clamp(xy + float2(-0.25, -0.25), minCoord, maxCoord));
        color += child.eval(clamp(xy + float2( 0.25, -0.25), minCoord, maxCoord));
        color += child.eval(clamp(xy + float2(-0.25,  0.25), minCoord, maxCoord));
        color += child.eval(clamp(xy + float2( 0.25,  0.25), minCoord, maxCoord));
        return color * 0.25;
    }
"""

/** 4× downsample — 4-tap ±0.75 dual-filter, 16-tap tent footprint. */
internal const val DOWNSAMPLE_4X_SHADER = """
    uniform shader child;
    uniform float2 maxCoord;
    half4 main(float2 xy) {
        float2 minCoord = float2(0.5);
        half4 color = half4(0);
        color += child.eval(clamp(xy + float2(-0.75, -0.75), minCoord, maxCoord));
        color += child.eval(clamp(xy + float2( 0.75, -0.75), minCoord, maxCoord));
        color += child.eval(clamp(xy + float2(-0.75,  0.75), minCoord, maxCoord));
        color += child.eval(clamp(xy + float2( 0.75,  0.75), minCoord, maxCoord));
        return color * 0.25;
    }
"""
