package org.joinmastodon.android.ui.glass.hyperos

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Density
import org.joinmastodon.android.ui.glass.coloros.ColorOsWindowSample
import org.joinmastodon.android.ui.glass.coloros.blur.Backdrop as ColorOsBackdrop
import org.joinmastodon.android.ui.glass.hyperos.blur.Backdrop

/** For SDK surfaces that cannot be part of a View display list. No duplicate pixels or GPU readback. */
internal class WindowBitmapBackdrop : Backdrop {
    private var bitmap by mutableStateOf<Bitmap?>(null)
    private var bounds by mutableStateOf<Rect?>(null)
    private var sourceView by mutableStateOf<View?>(null)
    private val location = IntArray(2)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val destination = RectF()
    override val isCoordinatesDependent = true
    override val backdropBoundsInWindow: Rect?
        get() {
            if (bitmap?.isRecycled != false) return null
            val view = sourceView ?: return bounds
            if (!view.isAttachedToWindow || !view.isShown || view.width <= 0 || view.height <= 0) return null
            view.getLocationInWindow(location)
            return Rect(location[0].toFloat(), location[1].toFloat(), (location[0] + view.width).toFloat(), (location[1] + view.height).toFloat())
        }

    fun update(snapshot: Bitmap?, origin: Offset, width: Int, height: Int) {
        sourceView = null
        bitmap = snapshot?.takeUnless { it.isRecycled }
        bounds = if (bitmap != null && width > 0 && height > 0) Rect(origin.x, origin.y, origin.x + width, origin.y + height) else null
    }

    fun update(source: View?, snapshot: Bitmap?) {
        sourceView = source
        bitmap = snapshot?.takeUnless { it.isRecycled || source == null }
        bounds = null
    }

    val colorOs: ColorOsBackdrop = object : ColorOsBackdrop {
        private val sample by lazy(LazyThreadSafetyMode.NONE) { ColorOsWindowSample() }
        override val isCoordinatesDependent = true
        override val isReady get() = backdropBoundsInWindow != null
        override val offsetResidualX get() = sample.residualX
        override val offsetResidualY get() = sample.residualY
        override val backdropBoundsInWindow get() = this@WindowBitmapBackdrop.backdropBoundsInWindow

        override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?, layerBlock: (GraphicsLayerScope.() -> Unit)?, downscaleFactor: Int) {
            val window = backdropBoundsInWindow ?: return
            val image = bitmap?.takeUnless { it.isRecycled } ?: return
            with(sample) {
                draw(window, coordinates, density, layerBlock, downscaleFactor) {
                    drawIntoCanvas { canvas ->
                        destination.set(0f, 0f, window.width, window.height)
                        canvas.nativeCanvas.drawBitmap(image, null, destination, paint)
                    }
                }
            }
        }
    }

    override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?, layerBlock: (GraphicsLayerScope.() -> Unit)?, downscaleFactor: Float) {
        val window = backdropBoundsInWindow ?: return
        val image = bitmap?.takeUnless { it.isRecycled } ?: return
        val offset = (coordinates?.takeIf { it.isAttached }?.positionInWindow() ?: return) - window.topLeft
        val inverse = 1f / downscaleFactor.coerceAtLeast(1f)
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            val save = native.save()
            try {
                native.translate(-offset.x * inverse, -offset.y * inverse)
                native.scale(inverse, inverse)
                destination.set(0f, 0f, window.width, window.height)
                native.drawBitmap(image, null, destination, paint)
            } finally { native.restoreToCount(save) }
        }
    }
}
