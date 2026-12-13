// Copyright 2026, compose-coui-ui contributors
// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android subset of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-blur/BackdropEffects.kt.

package org.joinmastodon.android.ui.glass.coloros.blur

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.RenderEffect
import org.joinmastodon.android.ui.glass.coloros.shader.Api33Shaders
import org.joinmastodon.android.ui.glass.coloros.shader.ColorOsShaderCache
import org.joinmastodon.android.ui.glass.coloros.shader.MATERIAL_BLEND_SHADER

/** The three paths used here: uniform Gaussian, three-level ramp, and the two material finishes. */
internal data class BackdropEffects(
    val radiusX: Float = 0f,
    val radiusY: Float = radiusX,
    val gradient: ProgressiveBlur? = null,
    val view: ViewBlurStyle? = null,
    val material: MaterialBlurStyle? = null,
    val materialStrength: Float = 1f,
    val dither: Float = 0f,
)

/** Retains the finish while the sample bounds/radius change. Mutable draw shaders are not shared. */
internal class BackdropFinish {
    private var view: ViewBlurStyle? = null
    private var material: MaterialBlurStyle? = null
    private var strength = 0f
    private var effect: RenderEffect? = null

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun effect(config: BackdropEffects, shaders: ColorOsShaderCache): RenderEffect? {
        if (view == config.view && material == config.material && strength == config.materialStrength) return effect
        view = config.view
        material = config.material
        strength = config.materialStrength
        effect = when {
            config.view != null -> {
                // Native Android/Skia blending: constant layer is src, the sample is dst.
                // Keep both filters even when the color is transparent (e.g. Src can clear it).
                Api33Shaders.chain(
                    Api33Shaders.blendColor(config.view.layer1, config.view.mode1),
                    Api33Shaders.blendColor(config.view.layer2, config.view.mode2),
                )
            }
            config.material != null && strength > 0f -> shaders.effect(MATERIAL_BLEND_SHADER) {
                val s = config.material
                val mix = s.mixColor
                val blend = s.blendColor
                set("uMixColor", mix.red, mix.green, mix.blue, mix.alpha * strength)
                set("uBlendColor", blend.red, blend.green, blend.blue, blend.alpha * strength)
                set("uColorDodge", if (s.blendMode.usesDodge) 1f else 0f)
                set("uLuminosity", if (s.blendMode.usesLuminosity) 1f else 0f)
            }
            else -> null
        }
        return effect
    }

    fun clear() {
        view = null
        material = null
        strength = 0f
        effect = null
    }
}
