// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android port of miuix d15a2e270566cab3c5348e2439f9404f3a00681a; merges common and Android declarations.

package org.joinmastodon.android.ui.glass.hyperos.blur.internal

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.nativeCanvas
import org.joinmastodon.android.ui.glass.hyperos.material.RuntimeShader
import org.joinmastodon.android.ui.glass.hyperos.material.asAndroidRuntimeShader

internal fun Canvas.rejectsTile(bounds: Rect): Boolean = nativeCanvas.quickReject(bounds.left, bounds.top, bounds.right, bounds.bottom)

/** Runs the effect in full-surface coordinates with tile-local input and output. */
internal fun RenderEffect.withTileOrigin(x: Float, y: Float): RenderEffect {
    val source = android.graphics.RenderEffect.createOffsetEffect(x, y)
    val effect = android.graphics.RenderEffect.createChainEffect(asAndroidRenderEffect(), source)
    return android.graphics.RenderEffect.createOffsetEffect(-x, -y, effect).asComposeRenderEffect()
}

/** Chains [other] after this [RenderEffect]. If this is null, returns [other] directly. */
internal fun RenderEffect?.chain(other: RenderEffect): RenderEffect = if (this != null) {
    android.graphics.RenderEffect.createChainEffect(
        other.asAndroidRenderEffect(),
        this.asAndroidRenderEffect(),
    ).asComposeRenderEffect()
} else {
    other
}

/** Creates a [RenderEffect] whose [RuntimeShader] reads its input from [uniformShaderName]. */
internal fun runtimeShaderEffect(
    runtimeShader: RuntimeShader,
    uniformShaderName: String,
): RenderEffect = android.graphics.RenderEffect.createRuntimeShaderEffect(
    runtimeShader.asAndroidRuntimeShader(),
    uniformShaderName,
).asComposeRenderEffect()
