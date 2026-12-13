// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package org.joinmastodon.android.ui.glass.hyperos.glass

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.lerp
import org.joinmastodon.android.ui.glass.hyperos.blur.Backdrop

/**
 * Submenu that expands from a resting primary row in window coordinates. Freeze that row before
 * stacking the primary panel. [backdrop] should include the primary menu but never this submenu.
 */
@Composable
fun BoxScope.GlassSecondaryPopup(
    show: Boolean,
    onDismissRequest: () -> Unit,
    anchorBounds: Rect,
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    materialAnchor: GlassPopupAnchor? = null,
    sizing: GlassPopupSizing = GlassPopupSizing(),
    visuals: GlassPopupVisuals = GlassPopupDefaults.visuals(),
    cornerRadius: Dp = GlassPopupDefaults.CornerRadius,
    contentPadding: PaddingValues = PaddingValues(vertical = GlassPopupDefaults.ContentPaddingVertical),
    onDismissFinished: (() -> Unit)? = null,
    onPanelBoundsInWindow: ((Rect?) -> Unit)? = null,
    handleBack: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val state = remember { MutableTransitionState(false) }
    state.targetState = show
    val transition = rememberTransition(state, label = "glassSecondaryPopup")
    val progress = transition.animateFloat(
        transitionSpec = { GlassMotion.secondaryPopup(targetState) },
        label = "glassSecondaryBounds",
    ) { if (it) 1f else 0f }
    val active = show || state.currentState || !state.isIdle
    val backProgress = rememberGlassPopupBackProgress(
        show = show,
        active = active,
        enabled = show,
        retainWhenInactive = false,
        resetSpec = GlassMotion.secondaryPopup(true),
        onDismissRequest = onDismissRequest,
        handleBack = handleBack,
    )
    DisposableEffect(materialAnchor, backProgress) {
        materialAnchor?.secondaryBackProgressState = backProgress
        onDispose {
            if (materialAnchor != null && materialAnchor.secondaryBackProgressState === backProgress) {
                materialAnchor.secondaryBackProgressState = null
            }
        }
    }
    NotifyGlassPopupDismissed(show, active, onDismissFinished)
    if (!active) return
    val direction = LocalLayoutDirection.current
    val source = materialAnchor?.surface
    val resolvedVisuals = materialAnchor?.popupVisuals ?: visuals
    GlassPopupSurface(
        onDismissRequest = onDismissRequest,
        backdrop = backdrop ?: source?.backdrop,
        sizing = sizing,
        visuals = resolvedVisuals,
        contentPadding = contentPadding,
        panelLayer = {},
        overlay = {},
        frame = { end, windowBounds ->
            val settled = placeGlassSecondaryPopup(anchorBounds, end, sizing.safeMargin.toPx(), windowBounds, direction)
            GlassPopupFrame(
                secondaryPopupRect(
                    anchorBounds, settled,
                    contentPadding.calculateTopPadding().toPx(),
                    contentPadding.calculateBottomPadding().toPx(),
                    popupFractionWithBack(progress.value, backProgress.value),
                ),
                cornerRadius,
            )
        },
        contentLayer = { _, _ -> },
        modifier = modifier,
        onPanelBoundsInWindow = onPanelBoundsInWindow,
        interactive = show,
        content = content,
    )
}

@Composable
internal fun NotifyGlassPopupDismissed(show: Boolean, active: Boolean, onDismissFinished: (() -> Unit)?) {
    val latest by rememberUpdatedState(onDismissFinished)
    val presentation = remember { PopupPresentation() }
    SideEffect { if (show) presentation.wasShown = true }
    LaunchedEffect(show, active) {
        if (!show && !active && presentation.wasShown) {
            presentation.wasShown = false
            latest?.invoke()
        }
    }
}

private class PopupPresentation(var wasShown: Boolean = false)

/** Start-edge alignment, then a shift upward to fit the window's safe area. */
internal fun placeGlassSecondaryPopup(anchor: Rect, size: Size, margin: Float, window: Rect, direction: LayoutDirection): Rect {
    val width = size.width.coerceAtMost((window.width - margin * 2f).coerceAtLeast(0f))
    val height = size.height.coerceAtMost((window.height - margin * 2f).coerceAtLeast(0f))
    val x = if (direction == LayoutDirection.Ltr) anchor.left else anchor.right - width
    val minLeft = window.left + margin
    val left = x.coerceIn(minLeft, (window.right - margin - width).coerceAtLeast(minLeft))
    val minTop = window.top + margin
    val top = anchor.top.coerceIn(minTop, (window.bottom - margin - height).coerceAtLeast(minTop))
    return Rect(left, top, left + width, top + height)
}

/** Full-size rows move with a rounded clip grown from the padded trigger row. */
internal fun secondaryPopupRect(anchor: Rect, end: Rect, topPadding: Float, bottomPadding: Float, fraction: Float): Rect {
    val t = fraction.coerceIn(0f, 1f)
    return Rect(
        lerp(anchor.left, end.left, t), lerp(anchor.top - topPadding, end.top, t),
        lerp(anchor.right, end.right, t), lerp(anchor.bottom + bottomPadding, end.bottom, t),
    )
}
