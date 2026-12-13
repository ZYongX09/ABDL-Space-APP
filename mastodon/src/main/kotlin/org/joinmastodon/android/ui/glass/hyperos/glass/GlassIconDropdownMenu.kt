// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package org.joinmastodon.android.ui.glass.hyperos.glass

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import org.joinmastodon.android.ui.glass.hyperos.blur.Backdrop
import org.joinmastodon.android.ui.glass.hyperos.blur.layerBackdrop
import org.joinmastodon.android.ui.glass.hyperos.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.HorizontalDivider

/**
 * Transform menu for an existing icon/pill in the same window. Entries with children open the
 * secondary menu. Keep the supplied scene backdrop outside the two popup layers. The window-bounds
 * callback reports the union of the panels (without shadows), and null after both exit.
 */
@Composable
fun BoxScope.GlassIconDropdownMenu(
    show: Boolean,
    onDismissRequest: () -> Unit,
    anchor: GlassPopupAnchor,
    anchorContent: @Composable () -> Unit,
    entries: List<DropdownEntry>,
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    secondaryBackdrop: Backdrop? = backdrop,
    sizing: GlassPopupSizing = GlassPopupSizing(),
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
    visuals: GlassPopupVisuals = GlassPopupDefaults.visuals(),
    collapseOnSelection: Boolean = entries.size <= 1,
    onDismissFinished: (() -> Unit)? = null,
    onPanelBoundsInWindow: ((Rect?) -> Unit)? = null,
    handleBack: Boolean = true,
) {
    GlassCascadingMenu(
        show = show,
        onDismissRequest = onDismissRequest,
        triggerBounds = { anchor.containerBounds },
        anchor = anchor,
        entries = entries,
        secondaryBackdrop = secondaryBackdrop ?: anchor.surface?.backdrop,
        sizing = sizing,
        visuals = visuals,
        contentPadding = PaddingValues(vertical = GlassPopupDefaults.ContentPaddingVertical),
        collapseOnSelection = collapseOnSelection,
        onDismissFinished = onDismissFinished,
        onPanelBoundsInWindow = onPanelBoundsInWindow,
        handleBack = handleBack,
        primary = { popupShow, stacked, dismiss, onMeasure, report, finished, rows ->
            GlassTransformPopup(
                show = popupShow,
                onDismissRequest = dismiss,
                anchor = anchor,
                backdrop = backdrop,
                anchorContent = anchorContent,
                modifier = modifier,
                stacked = stacked,
                sizing = sizing,
                horizontalAlignment = horizontalAlignment,
                visuals = visuals,
                onMeasured = onMeasure,
                onDismissFinished = finished,
                onPanelBoundsInWindow = report,
                handleBack = handleBack,
                content = rows,
            )
        },
    )
}

/** Shared cascade; only the first level's entry path differs between Transform and Arc. */
@Composable
internal fun BoxScope.GlassCascadingMenu(
    show: Boolean,
    onDismissRequest: () -> Unit,
    triggerBounds: () -> Rect,
    anchor: GlassPopupAnchor,
    entries: List<DropdownEntry>,
    secondaryBackdrop: Backdrop?,
    sizing: GlassPopupSizing,
    visuals: GlassPopupVisuals,
    contentPadding: PaddingValues,
    collapseOnSelection: Boolean,
    onDismissFinished: (() -> Unit)?,
    onPanelBoundsInWindow: ((Rect?) -> Unit)?,
    handleBack: Boolean,
    editorPrimaryInput: State<Boolean>? = null,
    primary: @Composable BoxScope.(
        show: Boolean,
        stacked: Boolean,
        onDismissRequest: () -> Unit,
        onMeasured: (Size) -> Unit,
        onBounds: ((Rect?) -> Unit)?,
        onFinished: () -> Unit,
        rows: @Composable ColumnScope.() -> Unit,
    ) -> Unit,
) {
    var hasOpened by remember { mutableStateOf(false) }
    SideEffect { if (show) hasOpened = true }
    if (!show && !hasOpened) return
    var primaryFinished by remember { mutableStateOf(!show) }
    SideEffect { if (show) primaryFinished = false }
    var submenuOpen by remember { mutableStateOf(false) }
    var submenuPresent by remember { mutableStateOf(false) }
    val submenuPathState = remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val submenuPath = submenuPathState.value
    var submenuAnchor by remember { mutableStateOf(Rect.Zero) }
    var primaryWidth by remember { mutableStateOf(sizing.minWidth) }
    val hostOriginState = remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val groups = remember(entries) { entries.filter { it.items.isNotEmpty() } }
    val submenuEntry = submenuPath?.let { groups.getOrNull(it.first) }
    val submenuItem = submenuPath?.let { submenuEntry?.items?.getOrNull(it.second) }
    val submenuShown = show && submenuOpen && !submenuItem?.children.isNullOrEmpty()
    LaunchedEffect(show, submenuShown) { if (!show || !submenuShown) submenuOpen = false }
    val cascadeActive = show || !primaryFinished || submenuPresent
    NotifyGlassPopupDismissed(show, cascadeActive) {
        hasOpened = false
        onDismissFinished?.invoke()
    }
    val escape = rememberUpdatedState(onDismissRequest)
    if (editorPrimaryInput != null) {
        // Native editor Back sends completion only. Use one handler reading live submenu state:
        // the next Back goes to the root, even before Compose applies the secondary exit.
        rememberGlassPopupBackProgress(
            show = show,
            active = cascadeActive,
            enabled = show,
            retainWhenInactive = false,
            resetSpec = GlassMotion.popupProgressSpring(GlassMotion.arcBounds(true)),
            onDismissRequest = {
                if (submenuOpen) {
                    submenuOpen = false
                    if (!submenuPresent) submenuPathState.value = null
                } else escape.value()
            },
            handleBack = handleBack,
        )
    }
    val arrowTurn = GlassMotion.submenuArrowRotation(LocalLayoutDirection.current)
    val submenuArrow = animateFloatAsState(
        targetValue = if (submenuShown) arrowTurn else 0f,
        animationSpec = GlassMotion.submenuArrowSpring(submenuShown),
        label = "glassCascadeArrow",
    )
    val menuVisibility = animateFloatAsState(
        targetValue = if (show) 1f else 0f,
        animationSpec = GlassMotion.transformBounds(show),
        label = "glassCascadeVisibility",
    )
    val secondaryActive = submenuShown || submenuPresent
    val trackBounds = onPanelBoundsInWindow != null
    val currentBoundsCallback = rememberUpdatedState(onPanelBoundsInWindow)
    val bounds = remember { CascadeBounds { currentBoundsCallback.value?.invoke(it) } }
    val primaryBounds = remember(bounds) { { rect: Rect? -> bounds.setPrimary(rect) } }
    val secondaryBounds = remember(bounds) { { rect: Rect? -> bounds.setSecondary(rect) } }
    val parentCanMove = rememberUpdatedState(!submenuPresent)

    // Record only while the secondary surface can sample the primary, never the other way round.
    val primaryBackdrop = if (secondaryActive && secondaryBackdrop != null) rememberLayerBackdrop() else null
    val layeredBackdrop = remember(secondaryBackdrop, primaryBackdrop) {
        if (secondaryBackdrop != null && primaryBackdrop != null) withPrimaryBackdrop(secondaryBackdrop, primaryBackdrop) else secondaryBackdrop
    }
    Box(Modifier.matchParentSize().then(if (primaryBackdrop != null) Modifier.layerBackdrop(primaryBackdrop) else Modifier)) {
        primary(
            show,
            submenuShown,
            {
                if (if (editorPrimaryInput != null) submenuOpen else submenuPresent) submenuOpen = false else escape.value()
            },
            { primaryWidth = with(density) { it.width.toDp() } },
            primaryBounds.takeIf { trackBounds },
            { primaryFinished = true },
        ) {
            groups.forEachIndexed { groupIndex, entry ->
                entry.items.forEachIndexed { itemIndex, item ->
                    val hasChildren = !item.children.isNullOrEmpty()
                    // This is read only on click. Avoid a composition write on every scroll/frame.
                    val row = if (hasChildren) remember(groupIndex, itemIndex) { CascadeRow() } else null
                    val rowModifier = if (row != null) {
                        remember(row) { Modifier.onGloballyPositioned { if (parentCanMove.value) row.coordinates = it } }
                    } else {
                        Modifier
                    }
                    val arrowRotationProvider = remember(groupIndex, itemIndex, submenuArrow, anchor) {
                        {
                            val path = submenuPathState.value
                            if (path?.first == groupIndex && path.second == itemIndex) {
                                submenuArrow.value * (1f - anchor.secondaryBackProgress)
                            } else {
                                0f
                            }
                        }
                    }
                    GlassPopupItem(
                        text = item.text,
                        summary = item.summary,
                        enabled = entry.enabled && item.enabled && (editorPrimaryInput?.value != false) &&
                            (editorPrimaryInput == null || !submenuOpen && !submenuPresent),
                        selected = item.selected,
                        showArrow = hasChildren,
                        arrowRotation = arrowRotationProvider,
                        iconContent = item.icon,
                        modifier = rowModifier,
                        onClick = rowClick@{
                            if (editorPrimaryInput != null && (!editorPrimaryInput.value || submenuOpen || submenuPresent)) return@rowClick
                            if (row != null) {
                                val trigger = row.coordinates?.takeIf { it.isAttached }?.boundsInWindow()
                                if (show && !submenuPresent && trigger != null && !trigger.isEmpty) {
                                    submenuAnchor = trigger
                                    submenuPathState.value = groupIndex to itemIndex
                                    if (editorPrimaryInput == null) submenuPresent = true
                                    submenuOpen = true
                                }
                            } else {
                                item.onClick?.invoke()
                                if (collapseOnSelection) escape.value()
                            }
                        },
                    )
                }
                if (groupIndex < groups.lastIndex) GlassMenuDivider()
            }
        }
    }
    if (secondaryActive) {
        if (editorPrimaryInput != null && submenuShown) {
            // Wait until the child is composed: Back can cancel a row click before the exit
            // effect that clears submenuPresent has ever been installed.
            SideEffect { submenuPresent = true }
        }
        // Local secondary collapse returns to the row; full close heads toward the original trigger.
        Box(
            Modifier.matchParentSize()
                .onGloballyPositioned { hostOriginState.value = it.positionInWindow() }
                .graphicsLayer {
                    val progress = menuVisibility.value.coerceIn(0f, 1f)
                    val trigger = triggerBounds()
                    val closedScale = (trigger.width / primaryWidth.toPx().coerceAtLeast(1f)).coerceIn(0f, 1f)
                    val scale = closedScale + (1f - closedScale) * progress
                    val origin = hostOriginState.value
                    transformOrigin = TransformOrigin(
                        if (size.width > 0f) (trigger.center.x - origin.x) / size.width else 0.5f,
                        if (size.height > 0f) (trigger.center.y - origin.y) / size.height else 0.5f,
                    )
                    scaleX = scale
                    scaleY = scale
                    alpha = progress
                },
        ) {
            GlassSecondaryPopup(
                show = submenuShown,
                onDismissRequest = { submenuOpen = false },
                anchorBounds = submenuAnchor,
                backdrop = layeredBackdrop,
                materialAnchor = anchor,
                sizing = sizing.copy(minWidth = primaryWidth),
                visuals = visuals,
                contentPadding = contentPadding,
                onDismissFinished = {
                    submenuPresent = false
                    submenuPathState.value = null
                },
                onPanelBoundsInWindow = secondaryBounds.takeIf { trackBounds },
                handleBack = handleBack && editorPrimaryInput == null,
            ) {
                submenuItem?.let { parent ->
                    val secondaryArrowRotation = remember(submenuArrow, anchor) {
                        { submenuArrow.value * (1f - anchor.secondaryBackProgress) }
                    }
                    GlassPopupItem(
                        text = parent.text,
                        summary = parent.summary,
                        selected = parent.selected,
                        showArrow = true,
                        arrowRotation = secondaryArrowRotation,
                        iconContent = parent.icon,
                        enabled = editorPrimaryInput == null || submenuShown,
                        onClick = { submenuOpen = false },
                    )
                    GlassMenuDivider()
                    parent.children.orEmpty().forEach { item ->
                        GlassPopupItem(
                            text = item.text,
                            summary = item.summary,
                            enabled = submenuEntry?.enabled == true && parent.enabled && item.enabled &&
                                (editorPrimaryInput == null || submenuShown),
                            selected = item.selected,
                            iconContent = item.icon,
                            onClick = childClick@{
                                if (editorPrimaryInput != null && !submenuOpen) return@childClick
                                item.onClick?.invoke()
                                if (collapseOnSelection) {
                                    submenuOpen = false
                                    escape.value()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun withPrimaryBackdrop(scene: Backdrop, primary: Backdrop): Backdrop = object : Backdrop {
    override val isCoordinatesDependent = true
    override val offsetResidualX: Float get() = scene.offsetResidualX
    override val offsetResidualY: Float get() = scene.offsetResidualY

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        with(scene) { drawBackdrop(density, coordinates, layerBlock, downscaleFactor) }
        with(primary) { drawBackdrop(density, coordinates, layerBlock, downscaleFactor) }
    }
}

private class CascadeRow(var coordinates: LayoutCoordinates? = null)

private class CascadeBounds(private val onBounds: (Rect?) -> Unit) {
    private var primary: Rect? = null
    private var secondary: Rect? = null
    private var previous: Rect? = null

    fun setPrimary(rect: Rect?) {
        primary = rect
        report()
    }

    fun setSecondary(rect: Rect?) {
        secondary = rect
        report()
    }

    private fun report() {
        val a = primary
        val b = secondary
        val combined = when {
            a == null -> b
            b == null -> a
            else -> Rect(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
        }
        if (combined != previous) {
            previous = combined
            onBounds(combined)
        }
    }
}

@Composable
private fun GlassMenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = GlassPopupDefaults.DividerPaddingHorizontal, vertical = GlassPopupDefaults.DividerPaddingVertical),
        thickness = GlassPopupDefaults.DividerThickness,
    )
}
