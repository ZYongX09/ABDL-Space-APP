package org.joinmastodon.android.ui.glass.coloros.shape

import android.graphics.Path

/** Full Lamé contour in bounds normalized by their half-width and half-height. */
object AvatarSuperellipse {
    private val quarter = SuperellipseCorner.unitQuarter(3f).apply {
        // The Hermite controls next to an axis may overshoot 1 by a fraction of a pixel.
        for (i in indices) this[i] = this[i].coerceIn(0f, 1f)
    }

    @JvmStatic
    fun setPath(path: Path, left: Float, top: Float, right: Float, bottom: Float) {
        setPath(path, left, top, right, bottom, 0f)
    }

    /** At [reveal] = 1 the avatar contour has opened into the full image rectangle. */
    @JvmStatic
    fun setPath(path: Path, left: Float, top: Float, right: Float, bottom: Float, reveal: Float) {
        path.rewind()
        if (!(right > left && bottom > top)) return
        val progress = reveal.coerceIn(0f, 1f)
        if (progress == 1f) {
            path.addRect(left, top, right, bottom, Path.Direction.CW)
            return
        }
        val rx = (right - left) * .5f
        val ry = (bottom - top) * .5f
        val cx = left + rx
        val cy = top + ry
        path.moveTo(cx, top)
        for (index in 0..3) {
            val sx = if (index < 2) rx else -rx
            val sy = if (index == 0 || index == 3) -ry else ry
            val x = cx + sx * progress
            val y = cy + sy * progress
            val dx = sx * (1f - progress)
            val dy = sy * (1f - progress)
            // Adjacent quadrants swap the two coordinates of the same unit quarter.
            val a = index % 2
            val b = 1 - a
            if (progress > 0f) path.lineTo(x + dx * a, y + dy * b)
            var i = 0
            while (i < quarter.size) {
                path.cubicTo(
                    x + dx * quarter[i + a], y + dy * quarter[i + b],
                    x + dx * quarter[i + a + 2], y + dy * quarter[i + b + 2],
                    x + dx * quarter[i + a + 4], y + dy * quarter[i + b + 4],
                )
                i += 6
            }
        }
        path.close()
    }
}
