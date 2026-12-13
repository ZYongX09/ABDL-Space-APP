// Copyright 2026, compose-coui-ui contributors
// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android adaptation of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-blur/LayerBackdrop.kt.
// Optional sampling fill reflects the reference example's PageUtils.kt.

package org.joinmastodon.android.ui.glass.coloros.blur

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Density
import org.joinmastodon.android.ui.glass.coloros.blur.internal.InverseLayerScope

private val DefaultOnDraw: ContentDrawScope.() -> Unit = { drawContent() }

/**
 * Holds one reusable display list, also drawn to the screen with the default [onDraw].
 * [backgroundColor] (normally the opaque page surface) is drawn only into samples, behind the
 * recorded content. [Color.Unspecified] and [Color.Transparent] keep the recording transparent.
 * A custom [onDraw] changes the sampled content only. Put consumers outside the recorded subtree.
 */
@Composable
fun rememberLayerBackdrop(
    graphicsLayer: GraphicsLayer = rememberGraphicsLayer(),
    backgroundColor: Color = Color.Unspecified,
    onDraw: ContentDrawScope.() -> Unit = DefaultOnDraw,
): LayerBackdrop {
    val currentDraw by rememberUpdatedState(onDraw)
    val currentBackground by rememberUpdatedState(backgroundColor)
    return remember(graphicsLayer) {
        LayerBackdrop(graphicsLayer, { currentBackground }, { currentDraw === DefaultOnDraw }) { currentDraw() }
    }
}

@Stable
class LayerBackdrop internal constructor(
    val graphicsLayer: GraphicsLayer,
    private val backgroundColor: () -> Color,
    internal val drawsUnmodifiedContent: () -> Boolean,
    internal val onDraw: ContentDrawScope.() -> Unit,
) : Backdrop {
    override val isCoordinatesDependent = true
    internal var layerCoordinates: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
    internal var hasRecording by mutableStateOf(false)
    override val isReady: Boolean get() = hasRecording && layerCoordinates?.isAttached == true
    override val backdropBoundsInWindow: Rect?
        get() {
            if (!hasRecording) return null
            val coords = layerCoordinates?.takeIf { it.isAttached } ?: return null
            val origin = coords.positionInWindow()
            if (!origin.isSpecified) return null
            return Rect(origin.x, origin.y, origin.x + coords.size.width, origin.y + coords.size.height)
        }

    override var offsetResidualX = 0f
        private set
    override var offsetResidualY = 0f
        private set
    private var inverseLayer: InverseLayerScope? = null

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Int,
    ) {
        offsetResidualX = 0f
        offsetResidualY = 0f
        if (!hasRecording) return
        val target = coordinates?.takeIf { it.isAttached } ?: return
        val source = layerCoordinates?.takeIf { it.isAttached } ?: return
        // Non-Compose popup windows need window coordinates; localPositionOf aligns transforms
        // more accurately when the source and receiver belong to the same Compose tree.
        val offset = try {
            source.localPositionOf(target)
        } catch (_: IllegalArgumentException) {
            target.positionInWindow() - source.positionInWindow()
        } catch (_: IllegalStateException) {
            target.positionInWindow() - source.positionInWindow()
        }
        if (!offset.isSpecified || !offset.x.isFinite() || !offset.y.isFinite()) return
        val consumerSize = (density as? BackdropEffectScope)?.size ?: size
        val factor = downscaleFactor.coerceAtLeast(1)
        val x = snappedBackdropOffset(offset.x, factor)
        val y = snappedBackdropOffset(offset.y, factor)
        if (factor > 1) {
            offsetResidualX = offset.x - x * factor
            offsetResidualY = offset.y - y * factor
        }
        val fill = backgroundColor()
        withTransform({
            if (layerBlock != null) {
                val inverse = inverseLayer ?: InverseLayerScope().also { inverseLayer = it }
                inverse.reset()
                with(inverse) { inverseTransform(density, consumerSize, layerBlock) }
            }
            translate(-x, -y)
            if (factor > 1) scale(1f / factor, 1f / factor, Offset.Zero)
        }) {
            if (fill.isSpecified && fill.alpha > 0f) {
                val sourceExtent = source.size
                drawRect(fill, size = Size(sourceExtent.width.toFloat(), sourceExtent.height.toFloat()))
            }
            drawLayer(graphicsLayer)
        }
    }
}
