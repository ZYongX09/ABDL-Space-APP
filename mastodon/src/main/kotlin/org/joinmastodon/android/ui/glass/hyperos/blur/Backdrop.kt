// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android port of miuix d15a2e270566cab3c5348e2439f9404f3a00681a; adds native window bounds.

package org.joinmastodon.android.ui.glass.hyperos.blur

import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density

/**
 * Defines how backdrop content is drawn behind a blurred surface.
 */
@Stable
interface Backdrop {

    /**
     * Whether this backdrop needs layout coordinates to position itself correctly.
     */
    val isCoordinatesDependent: Boolean

    /**
     * Sub-pixel offset residual from rounding, in full-resolution px, compensated when drawing so
     * the recorded content can stay on a stable pixel grid.
     */
    val offsetResidualX: Float get() = 0f

    /** @see offsetResidualX */
    val offsetResidualY: Float get() = 0f

    /**
     * Attached coordinates of the underlying backdrop surface when bounded, or `null` when
     * unbounded or unavailable. Used to clamp blur sampling padding at backdrop edges.
     */
    val backdropCoordinates: LayoutCoordinates? get() = null

    /**
     * Optional bounds of a non-Compose backdrop in the consumer's window, in physical pixels.
     * Used to clamp blur sampling padding when [backdropCoordinates] and a layer transform are
     * absent. Return `null` when no captured bounds are available.
     */
    val backdropBoundsInWindow: Rect? get() = null

    /**
     * Draws the backdrop content into [DrawScope].
     *
     * @param density The current density for unit conversion.
     * @param coordinates The blur surface's layout coordinates, used for positioning.
     * @param layerBlock Optional graphics layer transformation.
     * @param downscaleFactor Recording scale: 1 = full resolution, `> 1` means draw at
     *   `1 / downscaleFactor`. Fractional, snapped to a 1/4-octave grid.
     */
    fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
        downscaleFactor: Float = 1f,
    )
}
