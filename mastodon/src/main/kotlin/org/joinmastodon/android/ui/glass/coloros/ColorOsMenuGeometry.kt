// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Adapted from COUI ListPopup and CascadingListPopupLayout (2a6ac5478295), Android window coordinates.
package org.joinmastodon.android.ui.glass.coloros

import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal fun popupSpring(response: Float, bounce: Float, threshold: Float = .001f): SpringSpec<Float> = spring(
    dampingRatio = (1f - bounce).coerceAtLeast(.01f),
    stiffness = (2f * PI.toFloat() / response).let { it * it },
    visibilityThreshold = threshold,
)

internal object ColorOsMenuMotion {
    val PathEnter = popupSpring(.29f, .13f)
    val ScaleEnter = popupSpring(.40f, .20f)
    val OpacityEnter = popupSpring(.27f, 0f)
    val PathExit = popupSpring(.26f, 0f)
    val ScaleExit = popupSpring(.21f, 0f)
    val OpacityExit = popupSpring(.23f, 0f)
    val Submenu = popupSpring(.35f, 0f, .0005f)
}

internal fun colorOsMenuSideBarrierDp(width: Float, height: Float): Int = when {
    width < 600f -> 16
    width < 840f || height < 480f -> 24
    height < 900f -> 40
    height > width && width < 960f -> 24
    else -> 40
}

internal fun locateDropdownPopup(anchor: IntRect, available: IntRect, size: IntSize, gap: Int): IntOffset {
    var x = anchor.left + anchor.width / 2 - size.width / 2
    if (x < available.left) x = available.left
    if (x + size.width > available.right) x = available.right - size.width
    if (x < available.left) x = available.left + (available.width - size.width) / 2
    val below = max(anchor.bottom + gap, available.top)
    val above = min(anchor.top - gap, available.bottom)
    val y = when {
        available.bottom - below >= size.height -> below
        above - available.top >= size.height -> above - size.height
        else -> available.top
    }
    return IntOffset(
        x.coerceIn(available.left, max(available.left, available.right - size.width)),
        y.coerceIn(available.top, max(available.top, available.bottom - size.height)),
    )
}

/** The menu centre follows the COUI gravity Bézier in raw Android pixels. */
@Immutable
internal data class PopupGravityPath(val ax: Float, val ay: Float, val p1x: Float, val p1y: Float, val p2x: Float, val p2y: Float) {
    fun pointAt(t: Float): Offset {
        val u = 1f - t
        val b0 = u * u * u
        val b1 = 3f * u * u * t
        val b2 = 3f * u * t * t
        return Offset(ax * b0 + p1x * b1 + p2x * b2, ay * b0 + p1y * b1 + p2y * b2)
    }

    companion object {
        val None = PopupGravityPath(0f, 0f, 0f, 0f, 0f, 0f)

        fun from(ax: Float, ay: Float): PopupGravityPath {
            val dx = -ax
            val dy = -ay
            val length = sqrt(dx * dx + dy * dy)
            if (length < 1f) return PopupGravityPath(ax, ay, ax, ay, 0f, 0f)
            val distanceFactor = ((length - 30f) / (400f - 30f)).coerceIn(0f, 1f)
            val absX = abs(dx)
            val absY = abs(dy)
            val gravity = 130f * distanceFactor * (min(absX, absY) / (max(absX, absY) + .0001f))
            var nx = -dy / length
            var ny = dx / length
            if (ny < 0f) {
                nx = -nx
                ny = -ny
            }
            if (abs(ny) < .001f) {
                nx = 0f
                ny = 1f
            }
            return PopupGravityPath(ax, ay, ax + .35f * dx + nx * gravity, ay + .35f * dy + ny * gravity,
                ax + .65f * dx + nx * gravity, ay + .65f * dy + ny * gravity)
        }
    }
}

internal fun popupGravityPathFor(anchor: IntRect, menu: IntRect): PopupGravityPath {
    if (menu.width <= 0 || menu.height <= 0) return PopupGravityPath.None
    val centerX = menu.left + menu.width / 2f
    val centerY = menu.top + menu.height / 2f
    val anchorY = if (centerY > anchor.top + anchor.height / 2f) anchor.bottom else anchor.top
    return PopupGravityPath.from(anchor.left + anchor.width / 2f - centerX, anchorY - centerY)
}

@Immutable
internal data class SubmenuGeometry(
    val compact: Boolean,
    val subRect: IntRect,
    val mainPivot: TransformOrigin,
    val mainScale: Float,
    val mainTranslationY: Float,
    val mainContentAlpha: Float,
    val subStartTranslationY: Float,
    val clipTopStart: Float,
    val clipHeightStart: Float,
    val subPivot: TransformOrigin,
    val anchorDepth: Float = 0f,
) {
    fun collapseStartTranslationY(progress: Float): Float {
        val scale = 1f + (mainScale - 1f) * progress.coerceIn(0f, 1f)
        return subStartTranslationY - (1f - scale) * anchorDepth
    }

    fun bandTop(progress: Float) = if (compact) clipTopStart * (1f - progress) else 0f
    fun bandHeight(progress: Float, height: Float): Float = if (compact) {
        (clipHeightStart + (height - clipHeightStart) * progress).coerceIn(0f, (height - bandTop(progress)).coerceAtLeast(0f))
    } else height
}

internal fun computeSubmenuGeometry(
    main: IntRect, anchorRow: IntRect, popupAnchor: IntRect, subSize: IntSize, available: IntRect,
    compact: Boolean, layoutDirection: LayoutDirection, verticalOverlap: Int, horizontalOverlap: Int, minGap: Int, listInset: Int,
): SubmenuGeometry {
    val shrink = .9f
    val relocatedWidth = (main.width * shrink).toInt()
    val relocatedHeight = (main.height * shrink).toInt()
    if (compact) {
        val offsetX = when {
            popupAnchor.center.x < main.center.x - 1 -> 0
            popupAnchor.center.x > main.center.x + 1 -> main.width - relocatedWidth
            else -> (main.width - relocatedWidth) / 2
        }
        val offsetY = if (main.top + minGap + subSize.height < available.bottom) 0
            else available.bottom - subSize.height - minGap - main.top
        val relocatedLeft = main.left + offsetX
        val ratio = if (main.height > 0) relocatedHeight.toFloat() / main.height else 1f
        val anchorTop = (main.top + offsetY + ratio * (anchorRow.top - main.top)).toInt()
        val subTop = min(anchorTop - verticalOverlap, available.bottom - subSize.height)
        val pivotX = when {
            main.left == relocatedLeft -> 0f
            main.right == relocatedLeft + relocatedWidth -> 1f
            else -> .5f
        }
        return SubmenuGeometry(
            true, IntRect(main.left, subTop, main.left + subSize.width, subTop + subSize.height),
            TransformOrigin(pivotX, 0f), relocatedWidth.toFloat() / main.width.coerceAtLeast(1),
            max((available.top - main.top).toFloat(), min(0f, (subTop - minGap - main.top).toFloat())), .3f,
            (anchorRow.top - subTop - listInset).toFloat(), listInset.toFloat(),
            min(anchorRow.height, main.bottom - anchorRow.top).toFloat(), TransformOrigin.Center,
            (anchorRow.top - main.top).toFloat(),
        )
    }
    val relocatedLeft = main.center.x - relocatedWidth / 2
    val relocatedRight = relocatedLeft + relocatedWidth
    val subLeft = if (layoutDirection == LayoutDirection.Rtl) {
        if (relocatedRight - horizontalOverlap + subSize.width < available.right) relocatedRight - horizontalOverlap
        else relocatedLeft + horizontalOverlap - subSize.width
    } else if (relocatedLeft + horizontalOverlap - subSize.width > available.left) relocatedLeft + horizontalOverlap - subSize.width
    else relocatedRight - horizontalOverlap
    val subTop = min(anchorRow.top, available.bottom - subSize.height)
    val rect = IntRect(subLeft, subTop, subLeft + subSize.width, subTop + subSize.height)
    val pivot = TransformOrigin(if (rect.left > main.left) 0f else 1f,
        ((anchorRow.center.y - rect.top).toFloat() / subSize.height.coerceAtLeast(1)).coerceIn(0f, 1f))
    return SubmenuGeometry(false, rect, TransformOrigin.Center, shrink, 0f, .7f, 0f, 0f, subSize.height.toFloat(), pivot)
}
