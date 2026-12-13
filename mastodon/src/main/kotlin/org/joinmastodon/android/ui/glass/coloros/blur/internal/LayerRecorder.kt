// Copyright 2026, compose-coui-ui contributors
// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android adaptation of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-blur/internal/LayerRecorder.kt.

package org.joinmastodon.android.ui.glass.coloros.blur.internal

import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize

internal fun backdropTextureSize(width: Int, height: Int, factor: Int) =
    IntSize((width / factor).coerceAtLeast(1), (height / factor).coerceAtLeast(1))

internal fun ContentDrawScope.recordContentLayer(layer: GraphicsLayer, block: ContentDrawScope.() -> Unit) {
    val density = drawContext.density
    layer.record {
        val previous = drawContext.density
        drawContext.density = density
        try {
            this@recordContentLayer.block()
        } finally {
            drawContext.density = previous
        }
    }
}

internal fun DrawScope.recordLayer(density: Density, layer: GraphicsLayer, size: IntSize, block: DrawScope.() -> Unit) {
    layer.record(density, layoutDirection, size, block)
}
