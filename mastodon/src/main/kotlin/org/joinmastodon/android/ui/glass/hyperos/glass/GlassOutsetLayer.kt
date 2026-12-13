// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package org.joinmastodon.android.ui.glass.hyperos.glass

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.offset
import androidx.compose.ui.util.fastRoundToInt
import org.joinmastodon.android.ui.glass.hyperos.material.GlassDefaults
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShadow

/** Match drawGlassShadow's bounds, including its density conversion and offset. */
internal fun Density.popupShadowOutsets(shadow: GlassShadow?): IntRect {
    if (shadow == null) return IntRect.Zero
    val sourceScale = density / GlassDefaults.SourceDensity
    val reach = (shadow.radius * sourceScale).coerceAtLeast(1f)
    val x = shadow.offsetX * sourceScale
    val y = shadow.offsetY * sourceScale
    return IntRect(
        left = (reach - x).coerceAtLeast(0f).fastRoundToInt(),
        top = (reach - y).coerceAtLeast(0f).fastRoundToInt(),
        right = (reach + x).coerceAtLeast(0f).fastRoundToInt(),
        bottom = (reach + y).coerceAtLeast(0f).fastRoundToInt(),
    )
}

/** Compose 1.11 has no LayerOutsets. Grow only the layer, not the measured/hit-tested panel. */
internal fun Modifier.glassOutsetLayer(
    outsets: IntRect,
    block: GraphicsLayerScope.() -> Unit,
): Modifier {
    if (outsets == IntRect.Zero) return graphicsLayer(block)
    val h = outsets.left + outsets.right
    val v = outsets.top + outsets.bottom
    val outer = Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.offset(h, v))
        layout(placeable.width - h, placeable.height - v) {
            placeable.place(-outsets.left, -outsets.top)
        }
    }
    val layer = outer.graphicsLayer {
        block()
        val pivot = transformOrigin
        // The animation still pivots around the original panel, not the shadow rectangle.
        if (size.width > 0f && size.height > 0f) {
            transformOrigin = TransformOrigin(
                (outsets.left + (size.width - h) * pivot.pivotFractionX) / size.width,
                (outsets.top + (size.height - v) * pivot.pivotFractionY) / size.height,
            )
        }
    }.layout { measurable, constraints ->
        val panel = measurable.measure(constraints.offset(-h, -v))
        layout(panel.width + h, panel.height + v) {
            panel.place(outsets.left, outsets.top)
        }
    }
    return this.then(layer)
}
