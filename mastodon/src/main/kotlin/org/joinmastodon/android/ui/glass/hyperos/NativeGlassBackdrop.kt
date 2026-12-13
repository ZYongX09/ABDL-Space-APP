package org.joinmastodon.android.ui.glass.hyperos

import android.graphics.Canvas
import android.graphics.RenderNode
import android.os.Build
import android.os.Trace
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Density
import org.joinmastodon.android.ui.glass.coloros.ColorOsWindowSample
import org.joinmastodon.android.ui.glass.coloros.blur.Backdrop as ColorOsBackdrop
import org.joinmastodon.android.ui.glass.hyperos.blur.Backdrop
import org.joinmastodon.android.ui.glass.hyperos.blur.BackdropEffectScope
import org.joinmastodon.android.ui.glass.hyperos.blur.internal.InverseLayerScope
import java.util.function.BooleanSupplier
import java.util.function.Consumer

/** The View equivalent of layerBackdrop: record children once, draw that list to screen and glass. */
@Stable
class NativeGlassBackdrop(
    private val source: View,
    backgroundColor: Int,
    private val allowed: BooleanSupplier,
) : Backdrop {
    private var frame: Frame? = null
    private var hasFrame by mutableStateOf(false)
    private var recordedBounds: Rect? = null
    private var revision by mutableIntStateOf(0)
    private val origin = IntArray(2)
    private val fill = Color(backgroundColor or android.graphics.Color.BLACK)
    private var inverseLayer: InverseLayerScope? = null
    private var recording = false

    override val isCoordinatesDependent = true
    override val backdropBoundsInWindow: Rect?
        get() {
            val bounds = recordedBounds ?: return null
            if (!canDraw() || source.width.toFloat() != bounds.width || source.height.toFloat() != bounds.height) return null
            source.getLocationInWindow(origin)
            val x = origin[0].toFloat()
            val y = origin[1].toFloat()
            return if (x == bounds.left && y == bounds.top) bounds
            else Rect(x, y, x + bounds.width, y + bounds.height).also { recordedBounds = it }
        }

    /** Composition observes readiness; frame revisions are read only by DrawScope. */
    val ready: Boolean get() = hasFrame

    internal val colorOs: ColorOsBackdrop = object : ColorOsBackdrop {
        private val sample by lazy(LazyThreadSafetyMode.NONE) { ColorOsWindowSample() }
        override val isCoordinatesDependent = true
        override val isReady get() = ready && backdropBoundsInWindow != null
        override val backdropBoundsInWindow get() = this@NativeGlassBackdrop.backdropBoundsInWindow
        override val offsetResidualX get() = sample.residualX
        override val offsetResidualY get() = sample.residualY

        override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?, layerBlock: (GraphicsLayerScope.() -> Unit)?, downscaleFactor: Int) {
            revision
            val bounds = backdropBoundsInWindow ?: return
            val current = frame ?: return
            if (!drawContext.canvas.nativeCanvas.isHardwareAccelerated) return
            drawRect(fill)
            with(sample) {
                draw(bounds, coordinates, density, layerBlock, downscaleFactor) {
                    drawIntoCanvas { current.draw(it.nativeCanvas) }
                }
            }
        }
    }

    /** Called from dispatchDraw; a false result means the caller must draw normally. */
    fun drawFrame(canvas: Canvas, drawChildren: Consumer<Canvas>): Boolean {
        if (recording || Build.VERSION.SDK_INT < 33 || !canvas.isHardwareAccelerated || !canDraw()) {
            if (!recording && canvas.isHardwareAccelerated) clear()
            return false
        }
        val width = source.width
        val height = source.height
        if (width !in 1..MAX_RECORDING_EDGE || height !in 1..MAX_RECORDING_EDGE) {
            clear()
            return false
        }
        val current = frame ?: Api29Frame().also { frame = it }
        val target = try {
            current.begin(width, height, canvas.density)
        } catch (_: IllegalArgumentException) {
            clear()
            return false
        }
        Trace.beginSection("HyperOSGlass.recordView")
        recording = true
        try {
            // This is also the screen's only dispatchDraw. Do not swallow a child draw failure.
            drawChildren.accept(target)
        } finally {
            try { current.end() }
            finally {
                recording = false
                Trace.endSection()
            }
        }
        current.draw(canvas)
        if (frame === current && canDraw()) {
            source.getLocationInWindow(origin)
            val x = origin[0].toFloat()
            val y = origin[1].toFloat()
            val bounds = recordedBounds
            if (bounds == null || bounds.left != x || bounds.top != y || bounds.width != width.toFloat() || bounds.height != height.toFloat()) {
                recordedBounds = Rect(x, y, x + width, y + height)
            }
            hasFrame = true
            revision++
        } else {
            clear()
        }
        return true
    }

    fun onDescendantInvalidated() {
        // Sibling glass layers are deliberately outside this source. A dragging menu does not
        // invalidate this ViewGroup, whereas an image/list update does.
        if (!recording && canDraw()) source.postInvalidateOnAnimation()
    }

    fun clear() {
        val current = frame
        frame = null
        if (hasFrame) {
            hasFrame = false
            recordedBounds = null
            revision++
        }
        // The screen may still reference the old list. Replace that display list at the next draw
        // instead of discarding a RenderNode already submitted to the renderer.
        if (current != null && source.isAttachedToWindow) source.invalidate()
    }

    private fun canDraw() = source.isAttachedToWindow && source.isShown && allowed.asBoolean

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        revision
        val target = coordinates?.takeIf { it.isAttached } ?: return
        val bounds = backdropBoundsInWindow ?: return
        val current = frame ?: return
        if (!drawContext.canvas.nativeCanvas.isHardwareAccelerated) return
        val offset = target.positionInWindow() - bounds.topLeft
        val factor = downscaleFactor.coerceAtLeast(1f)
        val consumerSize = (density as? BackdropEffectScope)?.size ?: size
        // Fill the sample, not the native screen, just like the example's opaque recording fill.
        drawRect(fill)
        withTransform({
            if (layerBlock != null) {
                val inverse = inverseLayer ?: InverseLayerScope().also { inverseLayer = it }
                inverse.reset()
                with(inverse) { inverseTransform(density, consumerSize, layerBlock) }
            }
            translate(-offset.x / factor, -offset.y / factor)
            if (factor > 1f) scale(1f / factor, 1f / factor, Offset.Zero)
        }) {
            drawIntoCanvas { current.draw(it.nativeCanvas) }
        }
    }

    private interface Frame {
        fun begin(width: Int, height: Int, density: Int): Canvas
        fun end()
        fun draw(canvas: Canvas)
    }

    @RequiresApi(29)
    private class Api29Frame : Frame {
        private val node = RenderNode("Miuix glass source")
        override fun begin(width: Int, height: Int, density: Int): Canvas {
            node.setPosition(0, 0, width, height)
            return node.beginRecording().apply { this.density = density }
        }
        override fun end() = node.endRecording()
        override fun draw(canvas: Canvas) = canvas.drawRenderNode(node)
    }

    private companion object {
        const val MAX_RECORDING_EDGE = 8192
    }
}
