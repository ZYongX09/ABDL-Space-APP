package org.joinmastodon.android.ui.compose.navigation

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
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
import org.joinmastodon.android.ui.glass.hyperos.blur.Backdrop as HyperOsBackdrop
import top.yukonga.miuix.kmp.blur.Backdrop
import kotlin.math.round
import kotlin.math.roundToInt

/** Main-thread map-only frame source. All materials sample the same provider pixels. */
class MapNavigationBackdrop : Backdrop {
    private data class Frame<out V : View>(val view: V, val bitmap: Bitmap)

    private var source: View? = null
    private var snapshot: Frame<View>? = null
    private var liveFrame: Frame<TextureView>? = null
    private var captureBuffer: Bitmap? = null
    private var pending: Runnable? = null
    private var pendingHost: View? = null
    private var generation by mutableIntStateOf(0)
    private val location = IntArray(2)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val destination = RectF()

    val hasFrame: Boolean by derivedStateOf(structuralEqualityPolicy()) { currentFrame() != null }

    internal val colorOs: ColorOsBackdrop = object : ColorOsBackdrop {
        private val sample by lazy(LazyThreadSafetyMode.NONE) { ColorOsWindowSample() }
        override val isCoordinatesDependent = true
        override val isReady get() = currentFrame() != null
        override val backdropBoundsInWindow get() = currentFrame()?.view?.let(::windowBounds)
        override val offsetResidualX get() = sample.residualX
        override val offsetResidualY get() = sample.residualY

        override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?, layerBlock: (GraphicsLayerScope.() -> Unit)?, downscaleFactor: Int) {
            val (view, bitmap) = currentFrame() ?: return
            with(sample) {
                draw(windowBounds(view), coordinates, density, layerBlock, downscaleFactor) {
                    drawPixels(bitmap, view)
                }
            }
        }
    }

    internal val hyperOs: HyperOsBackdrop = object : HyperOsBackdrop {
        override val isCoordinatesDependent = true
        override val backdropBoundsInWindow get() = currentFrame()?.view?.let(::windowBounds)

        override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?, layerBlock: (GraphicsLayerScope.() -> Unit)?, downscaleFactor: Float) {
            drawFrame(coordinates, downscaleFactor, false)
        }
    }

    override val isCoordinatesDependent = true
    override var offsetResidualX = 0f
        private set
    override var offsetResidualY = 0f
        private set

    fun update(mapView: View?, bitmap: Bitmap?) {
        val next = if (mapView != null && bitmap != null && !bitmap.isRecycled) Frame(mapView, bitmap) else null
        if (source !== mapView || next != null || snapshot != null) {
            // A fresh SDK snapshot supersedes the last live frame until the camera moves again.
            cancelFrame()
            clearLiveFrame()
            if (source !== mapView) captureBuffer = null
        }
        source = mapView
        snapshot = next
        generation++
    }

    /** Coalesce camera callbacks into at most one readback per animation frame. */
    fun requestFrame(host: View) {
        val expected = source ?: return
        if (pending != null || !shown(host) || !shown(expected)) return
        val task = object : Runnable {
            override fun run() {
                if (pending !== this) return
                pending = null
                pendingHost = null
                if (source === expected && shown(host)) captureLiveFrame()
            }
        }
        pending = task
        pendingHost = host
        host.postOnAnimation(task)
    }

    private fun cancelFrame() {
        pending?.let { pendingHost?.removeCallbacks(it) }
        pending = null
        pendingHost = null
    }

    internal fun captureLiveFrame() {
        val texture = source?.takeIf(::visible)?.let(::findTexture)
        if (texture == null || !texture.isAvailable || !visible(texture)) {
            clearLiveFrame()
            return
        }
        // Bound each readback to 1 MiB; transparent or unavailable texture frames fall back to the SDK snapshot.
        val scale = minOf(1f, 512f / maxOf(texture.width, texture.height))
        val width = (texture.width * scale).roundToInt().coerceAtLeast(1)
        val height = (texture.height * scale).roundToInt().coerceAtLeast(1)
        val buffer = captureBuffer?.takeUnless { it.isRecycled || it.width != width || it.height != height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { captureBuffer = it }
        val frame = try {
            buffer.eraseColor(Color.TRANSPARENT)
            texture.getBitmap(buffer)
        } catch (_: RuntimeException) {
            null
        }
        if (frame == null || frame.isRecycled || !hasTexturePixels(frame)) {
            clearLiveFrame()
            return
        }
        if (liveFrame?.view !== texture || liveFrame?.bitmap !== frame) liveFrame = Frame(texture, frame)
        generation++ // The same Bitmap object may contain new pixels.
    }

    fun releaseLiveFrames() {
        cancelFrame()
        clearLiveFrame()
        // A preceding graphics layer can still reference this bitmap.
        captureBuffer = null
        generation++
    }

    fun clear() {
        source = null
        snapshot = null
        releaseLiveFrames()
    }

    private fun clearLiveFrame() {
        if (liveFrame != null) {
            liveFrame = null
            generation++
        }
    }

    private fun shown(view: View) = view.isAttachedToWindow && view.isShown && view.windowVisibility == View.VISIBLE

    private fun visible(view: View) = shown(view) && view.width > 0 && view.height > 0

    private fun currentFrame(): Frame<View>? {
        generation
        if (source?.let(::visible) != true) return null
        return liveFrame?.takeIf { visible(it.view) && it.view.isAvailable && !it.bitmap.isRecycled }
            ?: snapshot?.takeUnless { it.bitmap.isRecycled }
    }

    private fun windowBounds(view: View): Rect {
        view.getLocationInWindow(location)
        return Rect(location[0].toFloat(), location[1].toFloat(), (location[0] + view.width).toFloat(), (location[1] + view.height).toFloat())
    }

    override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?, layerBlock: (GraphicsLayerScope.() -> Unit)?, downscaleFactor: Int) {
        offsetResidualX = 0f
        offsetResidualY = 0f
        drawFrame(coordinates, downscaleFactor.toFloat(), true)
    }

    private fun DrawScope.drawFrame(coordinates: LayoutCoordinates?, downscaleFactor: Float, snap: Boolean) {
        val target = coordinates?.takeIf { it.isAttached } ?: return
        val (view, bitmap) = currentFrame() ?: return
        val offset = target.positionInWindow() - windowBounds(view).topLeft
        if (!offset.x.isFinite() || !offset.y.isFinite()) return
        val factor = downscaleFactor.coerceAtLeast(1f)
        val x = offset.x / factor
        val y = offset.y / factor
        val gridX = if (snap && factor > 1f) round(x * .5f) * 2f else x
        val gridY = if (snap && factor > 1f) round(y * .5f) * 2f else y
        if (snap) {
            offsetResidualX = offset.x - gridX * factor
            offsetResidualY = offset.y - gridY * factor
        }
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            val save = native.save()
            try {
                native.translate(-gridX, -gridY)
                native.scale(1f / factor, 1f / factor)
                destination.set(0f, 0f, view.width.toFloat(), view.height.toFloat())
                native.drawBitmap(bitmap, null, destination, paint)
            } finally {
                native.restoreToCount(save)
            }
        }
    }

    private fun DrawScope.drawPixels(bitmap: Bitmap, view: View) {
        drawIntoCanvas { canvas ->
            destination.set(0f, 0f, view.width.toFloat(), view.height.toFloat())
            canvas.nativeCanvas.drawBitmap(bitmap, null, destination, paint)
        }
    }

    private fun hasTexturePixels(bitmap: Bitmap): Boolean {
        for (y in 1..3) for (x in 1..3) {
            if (Color.alpha(bitmap.getPixel((bitmap.width - 1) * x / 4, (bitmap.height - 1) * y / 4)) > 0) return true
        }
        return false
    }

    private fun findTexture(view: View): TextureView? {
        if (!view.isShown) return null
        if (view is TextureView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) findTexture(view.getChildAt(index))?.let { return it }
        }
        return null
    }
}
