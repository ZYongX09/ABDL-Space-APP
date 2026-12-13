// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package org.joinmastodon.android.ui.glass.hyperos.glass

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastRoundToInt
import org.joinmastodon.android.ui.glass.hyperos.blur.Backdrop
import org.joinmastodon.android.ui.glass.hyperos.material.EdgeStroke
import org.joinmastodon.android.ui.glass.hyperos.material.GlassMaterial
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShadow
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShape
import org.joinmastodon.android.ui.glass.hyperos.material.GlassStyle
import org.joinmastodon.android.ui.glass.hyperos.material.drawEdgeStroke
import org.joinmastodon.android.ui.glass.hyperos.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.basic.ScrollBarDefaults
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Limits the settled viewport to the safe area, host and configured dimensions. */
@Immutable
data class GlassPopupSizing(
    val minWidth: Dp = GlassPopupDefaults.MinWidth,
    val maxWidth: Dp = GlassPopupDefaults.MaxWidth,
    val maxHeight: Dp = GlassPopupDefaults.MaxHeight,
    val safeMargin: Dp = GlassPopupDefaults.SafeMargin,
)

/** Surface appearance; the fallback uses [containerColor] but keeps the rim and shadow. */
@Immutable
data class GlassPopupVisuals(
    val style: GlassStyle,
    val alpha: Float,
    val stroke: EdgeStroke?,
    val shadow: GlassShadow?,
    val material: GlassMaterial?,
    val containerColor: Color,
)

/** Animation frame in window pixels. */
@Immutable
data class GlassPopupFrame(val rect: Rect, val cornerRadius: Dp)

/** Final popup bounds and vertical anchor alignment. */
@Immutable
class GlassPopupPlacement internal constructor(val rect: Rect, val alignTop: Boolean)

internal fun alignPopupLeft(
    anchorLeft: Float,
    anchorRight: Float,
    width: Float,
    direction: LayoutDirection,
    horizontalAlignment: Alignment.Horizontal,
): Float = when (horizontalAlignment) {
    Alignment.Start -> if (direction == LayoutDirection.Ltr) anchorLeft else anchorRight - width
    Alignment.CenterHorizontally -> (anchorLeft + anchorRight - width) * 0.5f
    else -> if (direction == LayoutDirection.Ltr) anchorRight - width else anchorLeft
}

/** Opens upwards when below would not fit and above has more room. Coordinates are window px. */
internal fun placeGlassPopup(
    anchor: Rect,
    size: Size,
    margin: Float,
    window: Rect,
    direction: LayoutDirection,
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
): GlassPopupPlacement {
    val alignedLeft = alignPopupLeft(anchor.left, anchor.right, size.width, direction, horizontalAlignment)
    val minLeft = window.left + margin
    val left = alignedLeft.coerceIn(minLeft, (window.right - size.width - margin).coerceAtLeast(minLeft))
    val minTop = minOf(window.top + margin, anchor.top).coerceAtLeast(window.top)
    val below = window.bottom - margin - anchor.top
    val above = anchor.bottom - minTop
    val alignTop = size.height <= below || below >= above
    val wanted = if (alignTop) anchor.top else anchor.bottom - size.height
    val top = wanted.coerceIn(minTop, (window.bottom - size.height - margin).coerceAtLeast(minTop))
    return GlassPopupPlacement(Rect(left, top, left + size.width, top + size.height), alignTop)
}

/** Modal surface with a fixed foreground viewport and an independently animated silhouette. */
@Composable
internal fun GlassPopupSurface(
    onDismissRequest: () -> Unit,
    backdrop: Backdrop?,
    sizing: GlassPopupSizing,
    visuals: GlassPopupVisuals,
    contentPadding: PaddingValues,
    panelLayer: GraphicsLayerScope.() -> Unit,
    overlay: DrawScope.() -> Unit,
    frame: Density.(end: Size, windowBounds: Rect) -> GlassPopupFrame,
    contentLayer: GraphicsLayerScope.(end: Size, rect: Rect) -> Unit,
    modifier: Modifier = Modifier,
    shadowAlpha: () -> Float = { visuals.alpha },
    surface: (@Composable BoxScope.(GlassShape) -> Unit)? = null,
    onMeasured: ((Size) -> Unit)? = null,
    onPanelBoundsInWindow: ((Rect?) -> Unit)? = null,
    interactive: Boolean = true,
    dismissOnOutsideTap: Boolean = interactive,
    acceptPanelInput: (() -> Boolean)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val canDismissFromOutside by rememberUpdatedState(dismissOnOutsideTap)
    val panelInputGate by rememberUpdatedState(acceptPanelInput)
    val systemBars = WindowInsets.systemBars
    val displayCutout = WindowInsets.displayCutout
    val safeInsets = remember(systemBars, displayCutout) { systemBars.union(displayCutout) }
    val windowInfo = LocalWindowInfo.current
    val hostOrigin = remember { mutableStateOf(Offset.Zero) }
    // The dismiss layer and positioned panel are siblings. Consume an outside stream until up,
    // so a parent list/editor cannot take over the drag. A consumed up denotes cancellation.
    Box(
        modifier = Modifier.fillMaxSize().pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    val released = change.changedToUp()
                    change.consume()
                    if (!change.pressed) {
                        if (released && canDismissFromOutside) currentOnDismissRequest()
                        break
                    }
                }
            }
        },
    )

    val density = LocalDensity.current
    val shadowOutsets = remember(visuals.shadow, density) { with(density) { popupShadowOutsets(visuals.shadow) } }
    val measured = remember { MeasuredPanel() }
    // Intrinsics depend on content and viewport constraints, not animation frames.
    val intrinsics = remember { PopupIntrinsicCache() }
    val contentToken = remember(content) { Any() }
    val shape = remember(measured) {
        val corner = MeasuredCorner(measured)
        GlassShape(corner, corner, corner, corner)
    }
    val boundsObserver = if (onPanelBoundsInWindow != null) Modifier.reportPanelBounds(onPanelBoundsInWindow) else Modifier

    Layout(
        modifier = modifier
            // Outer coordinates describe the full-size host; inner ones describe the moving panel.
            .onGloballyPositioned { hostOrigin.value = it.positionInWindow() }
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.place(
                        (measured.rect.left - hostOrigin.value.x).fastRoundToInt(),
                        (measured.rect.top - hostOrigin.value.y).fastRoundToInt(),
                    )
                }
            }
            .glassOutsetLayer(shadowOutsets, panelLayer)
            .then(boundsObserver)
            .glassShadow(shape, visuals.shadow, shadowAlpha)
            .clip(shape)
            .drawWithContent {
                drawContent()
                overlay()
            }
            .then(
                if (interactive) {
                    // Empty space inside the panel is still inside, not an outside dismissal.
                    if (acceptPanelInput == null) Modifier.pointerInput(Unit) {
                        awaitPointerEventScope { while (true) awaitPointerEvent() }
                    } else Modifier.pointerInput(Unit) {
                        // An editor gesture started on invisible rows must never become a click
                        // when the enter animation crosses the visibility threshold before UP.
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            if (panelInputGate?.invoke() == false) {
                                down.consume()
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                            }
                        }
                    }
                } else {
                    Modifier.clearAndSetSemantics { }
                        .focusProperties { canFocus = false }
                        .onPreviewKeyEvent { true }
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                            }
                        }
                },
            ),
        content = {
            Box {
                if (surface != null) surface(shape) else GlassPopupBackground(backdrop, shape, visuals)
            }
            val scrollState = rememberScrollState()
            GlassPopupColumn(
                modifier = Modifier.menuScrollbar(scrollState)
                    .verticalScroll(scrollState)
                    .padding(contentPadding),
                content = content,
            )
        },
    ) { measurables, constraints ->
        val origin = hostOrigin.value
        val containerSize = windowInfo.containerSize
        val windowWidth = containerSize.width.takeIf { it > 0 } ?: (origin.x + constraints.maxWidth).toInt().coerceAtLeast(0)
        val windowHeight = containerSize.height.takeIf { it > 0 } ?: (origin.y + constraints.maxHeight).toInt().coerceAtLeast(0)
        val safeLeft = safeInsets.getLeft(this, layoutDirection).coerceIn(0, windowWidth)
        val safeTop = safeInsets.getTop(this).coerceIn(0, windowHeight)
        val safeRight = (windowWidth - safeInsets.getRight(this, layoutDirection)).coerceIn(safeLeft, windowWidth)
        val safeBottom = (windowHeight - safeInsets.getBottom(this)).coerceIn(safeTop, windowHeight)
        val left = maxOf(safeLeft.toFloat(), origin.x)
        val top = maxOf(safeTop.toFloat(), origin.y)
        val placementBounds = Rect(
            left = left,
            top = top,
            right = minOf(safeRight.toFloat(), origin.x + constraints.maxWidth).coerceAtLeast(left),
            bottom = minOf(safeBottom.toFloat(), origin.y + constraints.maxHeight).coerceAtLeast(top),
        )
        val margins = sizing.safeMargin.toPx() * 2f
        val availableWidth = (placementBounds.width - margins).toInt().coerceAtLeast(0)
        val availableHeight = (placementBounds.height - margins).toInt().coerceAtLeast(0)
        val widest = sizing.maxWidth.roundToPx().coerceIn(0, availableWidth)
        val narrowest = sizing.minWidth.roundToPx().coerceIn(0, widest)
        val tallest = sizing.maxHeight.roundToPx().coerceIn(0, availableHeight)
        val width = intrinsics.width(contentToken, widest, tallest, measurables.size) {
            measurables[1].maxIntrinsicWidth(tallest)
        }.coerceIn(narrowest, widest)
        val viewportHeight = intrinsics.height(contentToken, width, tallest, measurables.size) {
            measurables[1].minIntrinsicHeight(width)
        }.coerceIn(0, tallest)
        val foreground = measurables[1].measure(
            Constraints(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = viewportHeight),
        )
        val end = Size(foreground.width.toFloat(), foreground.height.toFloat())
        if (end != measured.end) {
            measured.end = end
            onMeasured?.invoke(end)
        }
        val current = frame(end, placementBounds)
        measured.rect = current.rect
        measured.cornerRadius = current.cornerRadius
        val panelWidth = current.rect.width.fastRoundToInt().coerceAtLeast(0)
        val panelHeight = current.rect.height.fastRoundToInt().coerceAtLeast(0)
        val localLeft = current.rect.left - origin.x
        val localTop = current.rect.top - origin.y
        val background = measurables[0].measure(Constraints.fixed(panelWidth, panelHeight))
        layout(panelWidth, panelHeight) {
            background.place(0, 0)
            foreground.placeWithLayer(0, 0) {
                transformOrigin = TransformOrigin(0f, 0f)
                contentLayer(end, current.rect)
                translationX = localLeft - localLeft.fastRoundToInt()
                translationY = localTop - localTop.fastRoundToInt()
            }
        }
    }
}

/** Background layer follows the silhouette independently of foreground scale. */
@Composable
internal fun BoxScope.GlassPopupBackground(
    backdrop: Backdrop?,
    shape: GlassShape,
    visuals: GlassPopupVisuals,
    modifier: Modifier = Modifier,
    underlayMaterial: GlassMaterial? = null,
) {
    Box(
        modifier = Modifier.matchParentSize().then(modifier).then(
            if (backdrop == null || !isRuntimeShaderSupported()) {
                Modifier.background(visuals.containerColor).drawWithContent {
                    drawContent()
                    visuals.stroke?.let { drawEdgeStroke(shape, it, visuals.alpha) }
                }
            } else if (underlayMaterial != null) {
                Modifier.glassOnActionBar(
                    backdrop = backdrop,
                    shape = shape,
                    style = visuals.style,
                    alpha = visuals.alpha,
                    material = visuals.material,
                    underlayMaterial = underlayMaterial,
                    stroke = visuals.stroke,
                )
            } else {
                Modifier.glass(
                    backdrop = backdrop,
                    shape = shape,
                    style = visuals.style,
                    alpha = visuals.alpha,
                    material = visuals.material,
                    stroke = visuals.stroke,
                    shading = false,
                )
            },
        ),
    )
}

@Composable
private fun Modifier.reportPanelBounds(onBounds: (Rect?) -> Unit): Modifier {
    val latestOnBounds by rememberUpdatedState(onBounds)
    val reported = remember { PanelBounds() }
    DisposableEffect(reported) {
        onDispose { if (reported.rect != null) latestOnBounds(null) }
    }
    return onGloballyPositioned { coordinates ->
        val bounds = coordinates.boundsInWindow().takeUnless { it.isEmpty }
        if (bounds != reported.rect) {
            reported.rect = bounds
            latestOnBounds(bounds)
        }
    }
}

private class PanelBounds(var rect: Rect? = null)

/** Noninteractive thumb, matching the upstream scroll indicator without the newer modifier API. */
@OptIn(ExperimentalScrollBarApi::class)
@Composable
private fun Modifier.menuScrollbar(state: ScrollState): Modifier {
    val color = MiuixTheme.colorScheme.onSurface.copy(alpha = ScrollBarDefaults.ThumbAlpha)
    return drawWithContent {
        drawContent()
        val range = state.maxValue
        if (range <= 0 || range == Int.MAX_VALUE) return@drawWithContent
        val inset = 16.dp.toPx()
        val track = size.height - inset * 2
        if (track <= 0f) return@drawWithContent
        val length = (track * size.height / (range.toFloat() + size.height))
            .coerceIn(ScrollBarDefaults.ThumbMinLength.toPx().coerceAtMost(track), track)
        val top = inset + (track - length) * state.value.toFloat() / range
        val width = ScrollBarDefaults.ThumbWidth.toPx()
        val margin = ScrollBarDefaults.EndPadding.toPx()
        val left = if (layoutDirection == LayoutDirection.Ltr) size.width - margin - width else margin
        drawRoundRect(color, Offset(left, top), Size(width, length), CornerRadius(width * 0.5f))
    }
}

/** Panel intrinsic sizing reused across the frames of one popup transition. */
private class PopupIntrinsicCache {
    private var token: Any? = null
    private var widest = -1
    private var tallest = -1
    private var children = -1
    private var intrinsicWidth = 0
    private var heightWidth = -1
    private var intrinsicHeight = 0

    fun width(token: Any?, widest: Int, tallest: Int, children: Int, compute: () -> Int): Int {
        if (token === this.token && widest == this.widest && tallest == this.tallest && children == this.children) return intrinsicWidth
        this.token = token
        this.widest = widest
        this.tallest = tallest
        this.children = children
        intrinsicWidth = compute()
        heightWidth = -1
        return intrinsicWidth
    }

    fun height(token: Any?, width: Int, tallest: Int, children: Int, compute: () -> Int): Int {
        if (token === this.token && width == heightWidth && tallest == this.tallest && children == this.children) return intrinsicHeight
        heightWidth = width
        intrinsicHeight = compute()
        return intrinsicHeight
    }
}

/** Plain per-pass geometry: do not invalidate measure by writing its results into snapshot state. */
private class MeasuredPanel {
    var end: Size = Size.Zero
    var rect: Rect = Rect.Zero
    var cornerRadius: Dp = 0.dp
}

private class MeasuredCorner(private val measured: MeasuredPanel) : CornerSize {
    override fun toPx(shapeSize: Size, density: Density): Float = with(density) { measured.cornerRadius.toPx() }
    override fun toString(): String = "MeasuredCorner"
}
