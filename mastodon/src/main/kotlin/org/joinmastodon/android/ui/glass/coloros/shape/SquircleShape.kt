// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Outline from COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-squircle/SquircleShape.kt.
package org.joinmastodon.android.ui.glass.coloros.shape

import androidx.compose.foundation.background
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection

/**
 * A [Shape] whose outline is [addSquircleRect]: the Oplus smooth round rect with [cornerRadius] on
 * all four corners at [weight]. Use it for path-based backdrops, shadows and clips, not in place
 * of the example's shader-backed surface ([couiSquircleSurface]).
 */
@Immutable
data class SquircleShape(
    private val cornerRadius: Dp,
    private val weight: Float = SquircleDefaults.Weight,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = Path()
        path.addSquircleRect(size.width, size.height, with(density) { cornerRadius.toPx() }, weight)
        return Outline.Generic(path)
    }

    override fun equals(other: Any?): Boolean = other is SquircleShape && other.cornerRadius == cornerRadius && other.weight == weight

    override fun hashCode(): Int = 31 * cornerRadius.hashCode() + weight.hashCode()

    override fun toString(): String = "SquircleShape(cornerRadius=$cornerRadius, weight=$weight)"
}

/** Existing path-based App API; the COUI material surface is [couiSquircleSurface]. */
fun Modifier.squircleSurface(color: Color, cornerRadius: Dp, weight: Float = SquircleDefaults.Weight): Modifier {
    val shape = SquircleShape(cornerRadius, weight)
    return clip(shape).background(color)
}

/** App adapter for an effect that takes independent top and bottom corner radii in pixels. */
internal fun squircleOutline(size: Size, topRadius: Float, bottomRadius: Float, weight: Float): Outline {
    val path = Path()
    path.addSquircleRect(Rect(Offset.Zero, size), topRadius, topRadius, bottomRadius, bottomRadius, weight)
    return Outline.Generic(path)
}
