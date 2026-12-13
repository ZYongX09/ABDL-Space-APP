package org.joinmastodon.android.ui.glass.coloros

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Density
import org.joinmastodon.android.ui.glass.coloros.blur.BackdropEffectScope
import org.joinmastodon.android.ui.glass.coloros.blur.internal.InverseLayerScope
import androidx.compose.ui.geometry.isSpecified
import org.joinmastodon.android.ui.glass.coloros.blur.snappedBackdropOffset

/** Replays an App-owned window source on the same two-pixel sample grid as COUI LayerBackdrop. */
internal class ColorOsWindowSample {
    var residualX = 0f
        private set
    var residualY = 0f
        private set
    private var inverseLayer: InverseLayerScope? = null

    fun DrawScope.draw(
        bounds: Rect, coordinates: LayoutCoordinates?, density: Density,
        layerBlock: (GraphicsLayerScope.() -> Unit)?, downscaleFactor: Int,
        content: DrawScope.() -> Unit,
    ) {
        residualX = 0f
        residualY = 0f
        val offset = (coordinates?.takeIf { it.isAttached }?.positionInWindow() ?: return) - bounds.topLeft
        if (!offset.isSpecified || !offset.x.isFinite() || !offset.y.isFinite()) return
        val factor = downscaleFactor.coerceAtLeast(1)
        val scale = 1f / factor
        val gridX = snappedBackdropOffset(offset.x, factor)
        val gridY = snappedBackdropOffset(offset.y, factor)
        residualX = offset.x - gridX * factor
        residualY = offset.y - gridY * factor
        val consumerSize = (density as? BackdropEffectScope)?.size ?: size
        withTransform({
            if (layerBlock != null) {
                val inverse = inverseLayer ?: InverseLayerScope().also { inverseLayer = it }
                inverse.reset()
                with(inverse) { inverseTransform(density, consumerSize, layerBlock) }
            }
            translate(-gridX, -gridY)
            if (factor > 1) scale(scale, scale, Offset.Zero)
        }, content)
    }
}
