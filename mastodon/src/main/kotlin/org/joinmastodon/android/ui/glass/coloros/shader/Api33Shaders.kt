// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android subset of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-shader/RuntimeShader.android.kt
// and coui-blur/internal/RenderEffectCompat.android.kt, isolated behind the GPU draw guard.

package org.joinmastodon.android.ui.glass.coloros.shader

import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.graphics.asComposeRenderEffect
import android.graphics.RenderEffect as NativeRenderEffect

/** No Android RuntimeShader references may escape these API-33-only class bodies. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object Api33Shaders {
    @DoNotInline
    fun program(source: String): ShaderProgram = Api33Program(source)

    @DoNotInline
    fun chain(input: RenderEffect, outer: RenderEffect): RenderEffect = NativeRenderEffect.createChainEffect(
        outer.asAndroidRenderEffect(), input.asAndroidRenderEffect(),
    ).asComposeRenderEffect()

    @DoNotInline
    fun compositeOver(background: RenderEffect, foreground: RenderEffect): RenderEffect =
        NativeRenderEffect.createBlendModeEffect(
            background.asAndroidRenderEffect(), foreground.asAndroidRenderEffect(), android.graphics.BlendMode.SRC_OVER,
        ).asComposeRenderEffect()

    @DoNotInline
    fun identity(): RenderEffect = NativeRenderEffect.createOffsetEffect(0f, 0f).asComposeRenderEffect()

    @DoNotInline
    fun gaussian(sigmaX: Float, sigmaY: Float): RenderEffect? {
        val x = sigmaToRadius(sigmaX)
        val y = sigmaToRadius(sigmaY)
        return if (x > 0f || y > 0f) NativeRenderEffect.createBlurEffect(x, y, Shader.TileMode.CLAMP).asComposeRenderEffect() else null
    }

    @DoNotInline
    fun blendColor(color: Color, mode: BlendMode): RenderEffect =
        NativeRenderEffect.createColorFilterEffect(ColorFilter.tint(color, mode).asAndroidColorFilter()).asComposeRenderEffect()

    private fun sigmaToRadius(sigma: Float) = ((sigma - 0.5f) / 0.57735f).coerceAtLeast(0f)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class Api33Program(source: String) : ShaderProgram {
    private val shader = RuntimeShader(source)
    override val brush by lazy(LazyThreadSafetyMode.NONE) { ShaderBrush(shader) }

    @DoNotInline
    override fun set(name: String, value: Float) = shader.setFloatUniform(name, value)
    @DoNotInline
    override fun set(name: String, x: Float, y: Float) = shader.setFloatUniform(name, x, y)
    @DoNotInline
    override fun set(name: String, x: Float, y: Float, z: Float, w: Float) = shader.setFloatUniform(name, x, y, z, w)
    @DoNotInline
    override fun set(name: String, values: FloatArray) = shader.setFloatUniform(name, values)
    @DoNotInline
    override fun effect(): RenderEffect = NativeRenderEffect.createRuntimeShaderEffect(shader, "child").asComposeRenderEffect()
}
