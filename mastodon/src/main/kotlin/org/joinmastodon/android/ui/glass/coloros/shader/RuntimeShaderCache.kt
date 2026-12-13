// Copyright 2026, compose-coui-ui contributors
// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android adaptation of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-blur/RuntimeShaderCache.kt.

package org.joinmastodon.android.ui.glass.coloros.shader

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas

internal fun supportsColorOsRenderEffects(sdk: Int, hardwareAccelerated: Boolean): Boolean =
    sdk >= Build.VERSION_CODES.TIRAMISU && hardwareAccelerated

/** Both the SDK and the *actual draw canvas* need to support the GPU path. */
@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
internal fun DrawScope.canDrawRuntimeShaders(): Boolean =
    supportsColorOsRenderEffects(Build.VERSION.SDK_INT, drawContext.canvas.nativeCanvas.isHardwareAccelerated)

/** API-neutral handle: Android's RuntimeShader is not in the caller's field or method signatures. */
internal interface ShaderProgram {
    val brush: ShaderBrush
    fun set(name: String, value: Float)
    fun set(name: String, x: Float, y: Float)
    fun set(name: String, x: Float, y: Float, z: Float, w: Float)
    fun set(name: String, values: FloatArray)
    fun effect(): RenderEffect
}

/** Compiled programs are reused, but a RenderEffect snapshots its uniform values on creation. */
internal class ColorOsShaderCache {
    private val programs = LinkedHashMap<String, ShaderProgram>(16, 0.75f, true)

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun effect(source: String, uniforms: ShaderProgram.() -> Unit = {}): RenderEffect = synchronized(programs) {
        val program = programs[source] ?: Api33Shaders.program(source).also { newProgram ->
            programs[source] = newProgram
            if (programs.size > MAX_PROGRAMS) programs.entries.iterator().apply { next(); remove() }
        }
        program.uniforms()
        program.effect()
    }

    private companion object {
        const val MAX_PROGRAMS = 24
    }
}

internal val LocalColorOsShaderCache = staticCompositionLocalOf<ColorOsShaderCache?> { null }

/** Share programs within this composition only; no process-global cache or retained View. */
@Composable
fun ProvideColorOsShaderCache(content: @Composable () -> Unit) {
    val cache = remember { ColorOsShaderCache() }
    CompositionLocalProvider(LocalColorOsShaderCache provides cache, content = content)
}
