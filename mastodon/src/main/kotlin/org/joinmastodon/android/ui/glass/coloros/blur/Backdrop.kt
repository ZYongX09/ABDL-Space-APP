// Copyright 2026, compose-coui-ui contributors
// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android adaptation of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-blur/Backdrop.kt.

package org.joinmastodon.android.ui.glass.coloros.blur

import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import kotlin.math.round

/** A source outside the consumer's own draw subtree. Positions are in physical pixels. */
@Stable
interface Backdrop {
    val isCoordinatesDependent: Boolean

    /** False until the first valid frame, and again when the source is lost. */
    val isReady: Boolean get() = true

    /** The source's optional bounds in the consumer's window, in full-resolution px. */
    val backdropBoundsInWindow: Rect? get() = null

    /** Full-resolution difference between the true sample origin and its snapped recording grid. */
    val offsetResidualX: Float get() = 0f
    val offsetResidualY: Float get() = 0f

    /** Draw the source at `1 / downscaleFactor`; the factor is an integer tier, not a dp scale. */
    fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
        downscaleFactor: Int = 1,
    )
}

/** The COUI two-texel grid for the first downsample stage. Full resolution is not snapped. */
internal fun snappedBackdropOffset(offsetPx: Float, factor: Int): Float =
    if (factor <= 1) offsetPx else round(offsetPx / (2f * factor)) * 2f
