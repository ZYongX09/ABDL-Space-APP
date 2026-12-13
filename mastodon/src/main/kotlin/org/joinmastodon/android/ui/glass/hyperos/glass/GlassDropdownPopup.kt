// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package org.joinmastodon.android.ui.glass.hyperos.glass

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.joinmastodon.android.ui.glass.hyperos.blur.Backdrop
import top.yukonga.miuix.kmp.basic.DropdownEntry

object GlassDropdownDefaults {
    val CornerRadius: Dp = 24.dp
    val StartCornerRadius: Dp = 4.dp
}

/**
 * Arc dropdown for a native or Compose anchor. [anchorBounds] are window pixels, not host-relative
 * pixels. Mount in a full-size Box in the same window; keep the call through [onDismissFinished].
 * [onPanelBoundsInWindow] reports the moving panel and sends null on removal. An optional [anchor]
 * fades and aligns to the value marked with [glassPopupAnchorValue].
 */
@Composable
fun BoxScope.GlassDropdownPopup(
    show: Boolean,
    onDismissRequest: () -> Unit,
    anchorBounds: Rect,
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    anchor: GlassPopupAnchor? = null,
    sizing: GlassPopupSizing = GlassPopupSizing(),
    visuals: GlassPopupVisuals = GlassPopupDefaults.visuals(),
    cornerRadius: Dp = GlassDropdownDefaults.CornerRadius,
    contentPadding: PaddingValues = PaddingValues(vertical = GlassPopupDefaults.ContentPaddingVertical),
    onDismissFinished: (() -> Unit)? = null,
    onPanelBoundsInWindow: ((Rect?) -> Unit)? = null,
    handleBack: Boolean = true,
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
    content: @Composable ColumnScope.() -> Unit,
) {
    GlassDropdownPopupContent(
        show = show,
        onDismissRequest = onDismissRequest,
        anchorBounds = anchorBounds,
        backdrop = backdrop,
        modifier = modifier,
        anchor = anchor,
        sizing = sizing,
        visuals = visuals,
        cornerRadius = cornerRadius,
        contentPadding = contentPadding,
        onDismissFinished = onDismissFinished,
        onPanelBoundsInWindow = onPanelBoundsInWindow,
        handleBack = handleBack,
        horizontalAlignment = horizontalAlignment,
        content = content,
    )
}

/** Arc entry plus upstream secondary popup motion for existing two-level Miuix dropdown entries. */
@Composable
fun BoxScope.GlassDropdownPopup(
    show: Boolean,
    onDismissRequest: () -> Unit,
    anchorBounds: Rect,
    backdrop: Backdrop?,
    entries: List<DropdownEntry>,
    modifier: Modifier = Modifier,
    anchor: GlassPopupAnchor? = null,
    sizing: GlassPopupSizing = GlassPopupSizing(),
    visuals: GlassPopupVisuals = GlassPopupDefaults.visuals(),
    cornerRadius: Dp = GlassDropdownDefaults.CornerRadius,
    contentPadding: PaddingValues = PaddingValues(vertical = GlassPopupDefaults.ContentPaddingVertical),
    secondaryBackdrop: Backdrop? = backdrop,
    collapseOnSelection: Boolean = entries.size <= 1,
    onDismissFinished: (() -> Unit)? = null,
    onPanelBoundsInWindow: ((Rect?) -> Unit)? = null,
    handleBack: Boolean = true,
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
    editorSelector: Boolean = false,
) {
    val cascadeAnchor = anchor ?: rememberGlassPopupAnchor()
    val editorPrimaryInput = if (editorSelector) remember { mutableStateOf(false) } else null
    GlassCascadingMenu(
        show = show,
        onDismissRequest = onDismissRequest,
        triggerBounds = { anchorBounds },
        anchor = cascadeAnchor,
        entries = entries,
        secondaryBackdrop = secondaryBackdrop,
        sizing = sizing,
        visuals = visuals,
        contentPadding = contentPadding,
        collapseOnSelection = collapseOnSelection,
        onDismissFinished = onDismissFinished,
        onPanelBoundsInWindow = onPanelBoundsInWindow,
        handleBack = handleBack,
        editorPrimaryInput = editorPrimaryInput,
        primary = { popupShow, stacked, dismiss, onMeasure, report, finished, rows ->
            GlassDropdownPopupContent(
                show = popupShow,
                onDismissRequest = dismiss,
                anchorBounds = anchorBounds,
                backdrop = backdrop,
                modifier = modifier,
                anchor = cascadeAnchor,
                sizing = sizing,
                visuals = visuals,
                cornerRadius = cornerRadius,
                contentPadding = contentPadding,
                onDismissFinished = finished,
                onPanelBoundsInWindow = report,
                handleBack = handleBack && !editorSelector,
                horizontalAlignment = horizontalAlignment,
                stacked = stacked,
                onMeasured = onMeasure,
                editorPrimaryInput = editorPrimaryInput,
                content = rows,
            )
        },
    )
}

@Composable
internal fun BoxScope.GlassDropdownPopupContent(
    show: Boolean,
    onDismissRequest: () -> Unit,
    anchorBounds: Rect,
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    anchor: GlassPopupAnchor? = null,
    sizing: GlassPopupSizing = GlassPopupSizing(),
    visuals: GlassPopupVisuals = GlassPopupDefaults.visuals(),
    cornerRadius: Dp = GlassDropdownDefaults.CornerRadius,
    contentPadding: PaddingValues = PaddingValues(vertical = GlassPopupDefaults.ContentPaddingVertical),
    onDismissFinished: (() -> Unit)? = null,
    onPanelBoundsInWindow: ((Rect?) -> Unit)? = null,
    handleBack: Boolean = true,
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
    stacked: Boolean = false,
    onMeasured: ((Size) -> Unit)? = null,
    editorPrimaryInput: MutableState<Boolean>? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val visibility = remember { MutableTransitionState(false) }
    LaunchedEffect(show) { visibility.targetState = show }
    val transition = rememberTransition(visibility, label = "glassDropdown")
    val size = transition.animateFloat(
        transitionSpec = { GlassMotion.popupProgressSpring(GlassMotion.arcBounds(targetState)) },
        label = "glassDropdownSize",
    ) { if (it) 1f else 0f }
    val position = transition.animateFloat(
        transitionSpec = { GlassMotion.popupProgressSpring(GlassMotion.arcPosition(targetState)) },
        label = "glassDropdownPosition",
    ) { if (it) 1f else 0f }
    val fade = transition.animateFloat(
        transitionSpec = { GlassMotion.arcFade(targetState) },
        label = "glassDropdownFade",
    ) { if (it) 1f else 0f }
    val sharpness = transition.animateFloat(
        transitionSpec = { GlassMotion.arcBlur(targetState) },
        label = "glassDropdownBlur",
    ) { if (it) 1f else 0f }
    // Arc's center and exit fade can outlive its quicker closing size spring. Keep the
    // surface and its modal input shield through the entire exit, including reversals.
    val active = show || visibility.currentState || !visibility.isIdle
    NotifyGlassPopupDismissed(show, active, onDismissFinished)
    val direction = LocalLayoutDirection.current
    val backProgress = rememberGlassPopupBackProgress(
        show = show,
        active = active,
        enabled = show && !stacked,
        retainWhenInactive = true,
        resetSpec = GlassMotion.popupProgressSpring(GlassMotion.arcBounds(true)),
        onDismissRequest = onDismissRequest,
        handleBack = handleBack,
    )
    DisposableEffect(anchor, backProgress) {
        anchor?.dropdownBackProgressState = backProgress
        anchor?.dropdownRetainedValueAlpha = 0f
        onDispose {
            if (anchor != null && anchor.dropdownBackProgressState === backProgress) {
                anchor.dropdownRetainedValueAlpha = backProgress.value.coerceIn(0f, 1f)
                anchor.dropdownBackProgressState = null
            }
        }
    }
    fun geometryProgress() = popupFractionWithBack(size.value, backProgress.value)
    fun positionProgress() = popupFractionWithBack(position.value, backProgress.value)
    fun fadeProgress() = fade.value * (1f - backProgress.value.coerceIn(0f, 1f))
    fun sharpnessProgress() = sharpness.value * (1f - backProgress.value.coerceIn(0f, 1f))
    if (editorPrimaryInput != null) {
        val visible = remember(size, fade) { derivedStateOf { isEditorArcTouchable(size.value, fade.value) } }
        val acceptsInput = show && !stacked && visible.value
        SideEffect { editorPrimaryInput.value = acceptsInput }
    }
    DisposableEffect(anchor, active) {
        anchor?.contentHidden = active
        onDispose { anchor?.contentHidden = false }
    }
    if (!active) return

    val pushedBack = animateFloatAsState(
        targetValue = if (stacked) 1f else 0f,
        animationSpec = GlassMotion.secondaryPopup(stacked),
        label = "glassDropdownStacked",
    )
    val maskAlpha = animateFloatAsState(
        targetValue = if (stacked) 1f else 0f,
        animationSpec = GlassMotion.secondaryPopupMask(stacked),
        label = "glassDropdownMask",
    )
    val maskColor = GlassPopupDefaults.maskColor()
    GlassPopupSurface(
        onDismissRequest = onDismissRequest,
        backdrop = backdrop,
        sizing = sizing,
        visuals = visuals,
        contentPadding = contentPadding,
        panelLayer = {
            alpha = if (show && geometryProgress() <= GlassMotion.ARC_VISIBLE_FRACTION) 0f else fadeProgress()
            val blur = (1f - sharpnessProgress()) * GlassMotion.ARC_EXIT_BLUR_DP * density
            renderEffect = if (blur > 0.5f) BlurEffect(blur, blur, TileMode.Decal) else null
            val fraction = popupFractionWithBack(pushedBack.value, anchor?.secondaryBackProgress ?: 0f)
            val scale = 1f - 0.05f * fraction
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(if (direction == LayoutDirection.Ltr) 1f else 0f, 0f)
        },
        overlay = {
            val fraction = popupFractionWithBack(maskAlpha.value, anchor?.secondaryBackProgress ?: 0f).coerceIn(0f, 1f)
            if (fraction > GlassMotion.POPUP_MASK_MIN_VISIBLE_CHANGE) drawRect(maskColor.copy(alpha = maskColor.alpha * fraction))
        },
        frame = { end, windowBounds ->
            arcFrame(
                anchorBounds, anchor?.dropdownValueBounds, end, windowBounds, sizing.safeMargin.toPx(),
                geometryProgress(), positionProgress(), GlassDropdownDefaults.StartCornerRadius, cornerRadius,
                direction, horizontalAlignment,
            )
        },
        contentLayer = { _, _ ->
            val scale = (GlassMotion.ARC_START_WIDTH + (1f - GlassMotion.ARC_START_WIDTH) * geometryProgress()).coerceAtLeast(0f)
            scaleX = scale
            scaleY = scale
        },
        modifier = modifier,
        onMeasured = onMeasured,
        onPanelBoundsInWindow = onPanelBoundsInWindow,
        interactive = show && !stacked,
        acceptPanelInput = editorPrimaryInput?.let { gate -> { gate.value } },
        content = content,
    )
}

internal fun isEditorArcTouchable(fraction: Float, alpha: Float): Boolean =
    fraction > GlassMotion.ARC_VISIBLE_FRACTION && alpha > 0f

/** Interpolates size and center independently for the dropdown's curved motion. */
internal fun arcFrame(
    anchor: Rect,
    valueAnchor: Rect?,
    end: Size,
    window: Rect,
    margin: Float,
    sizeFraction: Float,
    positionFraction: Float,
    startRadius: Dp,
    endRadius: Dp,
    layoutDirection: LayoutDirection,
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
): GlassPopupFrame {
    val placement = placeGlassDropdownPopup(anchor, valueAnchor, end, margin, window, layoutDirection, horizontalAlignment)
    val startWidth = end.width * GlassMotion.ARC_START_WIDTH
    val startHeight = startWidth * GlassMotion.ARC_START_RATIO
    val width = startWidth + (end.width - startWidth) * sizeFraction
    val endRatio = if (end.width > 0f) end.height / end.width else 1f
    val ratio = GlassMotion.ARC_START_RATIO + (endRatio - GlassMotion.ARC_START_RATIO) * sizeFraction
    val height = ratio * width

    val startCenterX = when {
        valueAnchor != null -> if (valueAnchor.center.x <= window.center.x) placement.rect.left + startWidth / 2f else placement.rect.right - startWidth / 2f
        horizontalAlignment == Alignment.CenterHorizontally -> placement.rect.center.x
        (horizontalAlignment == Alignment.Start) == (layoutDirection == LayoutDirection.Ltr) -> placement.rect.left + startWidth / 2f
        else -> placement.rect.right - startWidth / 2f
    }
    val targetAnchor = valueAnchor ?: anchor
    val clampedAnchor = targetAnchor.top > placement.rect.top && targetAnchor.bottom < placement.rect.bottom
    val minStartCenterY = placement.rect.top + startHeight / 2f
    val maxStartCenterY = (placement.rect.bottom - startHeight / 2f).coerceAtLeast(minStartCenterY)
    val startCenterY = when {
        clampedAnchor -> targetAnchor.center.y.coerceIn(minStartCenterY, maxStartCenterY)
        placement.alignTop -> minStartCenterY
        else -> maxStartCenterY
    }
    val centerX = startCenterX + (placement.rect.center.x - startCenterX) * positionFraction
    val centerY = startCenterY + (placement.rect.center.y - startCenterY) * positionFraction
    return GlassPopupFrame(
        rect = Rect(centerX - width / 2f, centerY - height / 2f, centerX + width / 2f, centerY + height / 2f),
        cornerRadius = startRadius + (endRadius - startRadius) * sizeFraction,
    )
}

internal fun placeGlassDropdownPopup(
    row: Rect,
    valueAnchor: Rect?,
    size: Size,
    margin: Float,
    window: Rect,
    direction: LayoutDirection = LayoutDirection.Ltr,
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
): GlassPopupPlacement {
    if (valueAnchor == null) return placeGlassPopup(row, size, margin, window, direction, horizontalAlignment)
    // Like the MIUI Spinner, anchor to the value on both axes, aligned to its nearest window edge.
    val wantedLeft = if (valueAnchor.center.x <= window.center.x) valueAnchor.left else valueAnchor.right - size.width
    val minLeft = window.left + margin
    val left = wantedLeft.coerceIn(minLeft, (window.right - size.width - margin).coerceAtLeast(minLeft))
    val vertical = placeGlassPopup(valueAnchor, size, margin, window, LayoutDirection.Ltr)
    return GlassPopupPlacement(Rect(left, vertical.rect.top, left + size.width, vertical.rect.bottom), vertical.alignTop)
}
