// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package org.joinmastodon.android.ui.glass.hyperos.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastRoundToInt
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import org.joinmastodon.android.ui.glass.hyperos.blur.Backdrop
import org.joinmastodon.android.ui.glass.hyperos.material.EdgeStroke
import org.joinmastodon.android.ui.glass.hyperos.material.GlassMaterial
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShadow
import org.joinmastodon.android.ui.glass.hyperos.material.GlassStyle

/**
 * Geometry and appearance shared by a control and its popup. Use [rememberGlassPopupAnchor]
 * and mark the control with [glassPopupAnchor] and optionally [glassPopupAnchorContent].
 */
@Stable
class GlassPopupAnchor {
    internal var secondaryBackProgressState: State<Float>? by mutableStateOf(null)
    internal var dropdownBackProgressState: State<Float>? by mutableStateOf(null)
    internal var dropdownRetainedValueAlpha: Float by mutableFloatStateOf(0f)

    val secondaryBackProgress: Float get() = secondaryBackProgressState?.value ?: 0f

    internal var surface: GlassAnchorSurface? by mutableStateOf(null)
    internal var popupVisuals: GlassPopupVisuals? by mutableStateOf(null)
    internal var surfaceProgress: State<Float>? by mutableStateOf(null)
    internal var surfaceMaterialAlpha: Float by mutableFloatStateOf(1f)
    internal val surfaceVisibility: Float get() = surfaceProgress?.value ?: 1f
    internal var surfaceFloating: Boolean by mutableStateOf(false)

    private val container = AnchorBounds()
    private val content = AnchorBounds()
    private val value = AnchorBounds()
    internal val containerBounds: Rect get() = container.bounds ?: Rect.Zero
    internal val contentBounds: Rect get() = content.bounds ?: Rect.Zero
    internal val dropdownValueBounds: Rect? get() = value.bounds
    internal var cornerRadius: Dp by mutableStateOf(0.dp)
    internal var floating: Boolean by mutableStateOf(false)

    /** Hides the transform anchor or fades only the dropdown value while open. */
    internal var contentHidden: Boolean by mutableStateOf(false)
    internal var valueAlphaState: State<Float>? by mutableStateOf(null)
    internal val dropdownValueAlpha: Float
        get() = (dropdownBackProgressState?.value ?: dropdownRetainedValueAlpha).coerceIn(0f, 1f)

    internal val reboundBounds = Animatable(0f)
    internal val reboundCenter = Animatable(0f)
    internal var reboundScaleXFactor: Float by mutableFloatStateOf(0f)
    internal var reboundScaleYFactor: Float by mutableFloatStateOf(0f)
    internal var reboundOffsetX: Float by mutableFloatStateOf(0f)
    internal var reboundOffsetY: Float by mutableFloatStateOf(0f)
    internal var coroutineScope: CoroutineScope? = null

    internal fun startCloseRebound(
        boundsValue: Float,
        boundsVelocity: Float,
        centerValue: Float,
        centerVelocity: Float,
        scaleXFactor: Float,
        scaleYFactor: Float,
        offsetX: Float,
        offsetY: Float,
    ) {
        val hasBoundsRebound = (boundsValue < 0f || boundsVelocity < 0f) && (scaleXFactor > 0f || scaleYFactor > 0f)
        val hasCenterRebound = (centerValue < 0f || centerVelocity < 0f) && (offsetX != 0f || offsetY != 0f)
        if (!hasBoundsRebound && !hasCenterRebound) return
        val scope = coroutineScope ?: return
        reboundScaleXFactor = scaleXFactor
        reboundScaleYFactor = scaleYFactor
        reboundOffsetX = offsetX
        reboundOffsetY = offsetY
        if (hasBoundsRebound) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                reboundBounds.snapTo(boundsValue)
                reboundBounds.animateTo(0f, GlassMotion.transformBounds(false), initialVelocity = boundsVelocity)
            }
        }
        if (hasCenterRebound) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                reboundCenter.snapTo(centerValue)
                reboundCenter.animateTo(0f, GlassMotion.transformCenter(false), initialVelocity = centerVelocity)
            }
        }
    }

    internal fun cancelCloseRebound() {
        val scope = coroutineScope ?: return
        if (reboundBounds.isRunning || reboundBounds.value != 0f) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) { reboundBounds.snapTo(0f) }
        }
        if (reboundCenter.isRunning || reboundCenter.value != 0f) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) { reboundCenter.snapTo(0f) }
        }
    }

    internal fun updateContainerCoordinates(coordinates: LayoutCoordinates) = container.update(coordinates, contentHidden)
    internal fun clearContainerCoordinates(coordinates: LayoutCoordinates?) = container.clear(coordinates)
    internal fun updateContentCoordinates(coordinates: LayoutCoordinates) = content.update(coordinates, contentHidden)
    internal fun clearContentCoordinates(coordinates: LayoutCoordinates?) = content.clear(coordinates)
    internal fun updateDropdownValueCoordinates(coordinates: LayoutCoordinates) = value.update(coordinates, contentHidden)
    internal fun clearDropdownValueCoordinates(coordinates: LayoutCoordinates?) = value.clear(coordinates)
    internal fun freezeDropdownValueBounds() = value.freeze()
}

/** Keep idle anchors cheap; query their window geometry only when a popup reads it. */
private class AnchorBounds {
    private var coordinates: LayoutCoordinates? = null
    private var frozenOwner: LayoutCoordinates? = null
    private var cached: Rect? = null
    private val revision = mutableIntStateOf(0)

    val bounds: Rect?
        get() {
            @Suppress("UNUSED_EXPRESSION")
            revision.intValue
            return cached ?: coordinates?.takeIf { it.isAttached }?.boundsInWindow()?.also { cached = it }
        }

    fun update(coordinates: LayoutCoordinates, movingWhileOpen: Boolean) {
        val first = this.coordinates == null
        this.coordinates = coordinates
        frozenOwner = null
        cached = null
        if (first || movingWhileOpen) revision.intValue++
    }

    fun clear(coordinates: LayoutCoordinates?) {
        if (coordinates != null && (this.coordinates === coordinates || frozenOwner === coordinates)) {
            this.coordinates = null
            frozenOwner = null
            cached = null
            revision.intValue++
        }
    }

    fun freeze() {
        if (coordinates != null) {
            cached = bounds
            frozenOwner = coordinates
            coordinates = null
        }
    }
}

/** Sampling and colour treatment at a glass button's collapsed endpoint. */
internal data class GlassAnchorSurface(
    val backdrop: Backdrop?,
    val style: GlassStyle,
    val material: GlassMaterial,
    val underlayMaterial: GlassMaterial?,
    val stroke: EdgeStroke?,
    val fill: Color,
    val shadow: GlassShadow?,
)

/** The surface also reads this marker to publish the actual collapsed material. */
internal data class GlassPopupAnchorElement(
    val anchor: GlassPopupAnchor,
    val cornerRadius: Dp,
    val floating: Boolean,
) : ModifierNodeElement<GlassPopupAnchorNode>() {
    override fun create(): GlassPopupAnchorNode = GlassPopupAnchorNode(anchor, cornerRadius, floating)
    override fun update(node: GlassPopupAnchorNode) = node.update(anchor, cornerRadius, floating)

    override fun InspectorInfo.inspectableProperties() {
        name = "glassPopupAnchor"
        properties["cornerRadius"] = cornerRadius
        properties["floating"] = floating
    }
}

internal class GlassPopupAnchorNode(
    private var anchor: GlassPopupAnchor,
    private var cornerRadius: Dp,
    private var floating: Boolean,
) : Modifier.Node(), LayoutModifierNode, GlobalPositionAwareModifierNode {
    private var lastCoordinates: LayoutCoordinates? = null

    override fun onAttach() {
        anchor.cornerRadius = cornerRadius
        anchor.floating = floating
    }

    fun update(anchor: GlassPopupAnchor, cornerRadius: Dp, floating: Boolean) {
        if (this.anchor !== anchor) {
            this.anchor.clearContainerCoordinates(lastCoordinates)
            this.anchor = anchor
            lastCoordinates?.takeIf { it.isAttached }?.let { anchor.updateContainerCoordinates(it) }
        }
        this.cornerRadius = cornerRadius
        this.floating = floating
        anchor.cornerRadius = cornerRadius
        anchor.floating = floating
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        lastCoordinates = coordinates
        anchor.updateContainerCoordinates(coordinates)
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val hidden = anchor.contentHidden
                alpha = if (hidden) 0f else 1f
                if (!hidden) {
                    val bounds = anchor.reboundBounds.value
                    val center = anchor.reboundCenter.value
                    scaleX = (1f + anchor.reboundScaleXFactor * bounds).coerceAtLeast(0.5f)
                    scaleY = (1f + anchor.reboundScaleYFactor * bounds).coerceAtLeast(0.5f)
                    translationX = anchor.reboundOffsetX * center
                    translationY = anchor.reboundOffsetY * center
                }
            }
        }
    }

    override fun onDetach() {
        anchor.clearContainerCoordinates(lastCoordinates)
        lastCoordinates = null
    }
}

private data class GlassPopupAnchorPartElement(
    val anchor: GlassPopupAnchor,
    val part: AnchorPart,
    val trackBounds: Boolean = true,
) : ModifierNodeElement<GlassPopupAnchorPartNode>() {
    override fun create(): GlassPopupAnchorPartNode = GlassPopupAnchorPartNode(anchor, part, trackBounds)
    override fun update(node: GlassPopupAnchorPartNode) = node.update(anchor, part, trackBounds)

    override fun InspectorInfo.inspectableProperties() {
        name = when (part) {
            AnchorPart.Container -> "glassPopupAnchorRow"
            AnchorPart.Content -> "glassPopupAnchorContent"
            AnchorPart.Value -> "glassPopupAnchorValue"
        }
    }
}

private enum class AnchorPart { Container, Content, Value }

private class GlassPopupAnchorPartNode(
    private var anchor: GlassPopupAnchor,
    private var part: AnchorPart,
    private var trackBounds: Boolean,
) : Modifier.Node(), GlobalPositionAwareModifierNode {
    private var coordinates: LayoutCoordinates? = null
    private var trackedCoordinates: LayoutCoordinates? = null

    fun update(anchor: GlassPopupAnchor, part: AnchorPart, trackBounds: Boolean) {
        val changedOwner = this.anchor !== anchor || this.part != part
        if (changedOwner) {
            clearCoordinates()
            this.anchor = anchor
            this.part = part
        }
        if (trackBounds && (changedOwner || !this.trackBounds)) {
            coordinates?.takeIf { it.isAttached }?.let(::recordCoordinates)
        } else if (!trackBounds && this.trackBounds && !changedOwner && part == AnchorPart.Value) {
            anchor.freezeDropdownValueBounds()
        }
        this.trackBounds = trackBounds
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
        if (trackBounds) recordCoordinates(coordinates)
    }

    override fun onDetach() {
        clearCoordinates()
        coordinates = null
    }

    private fun recordCoordinates(coordinates: LayoutCoordinates) {
        trackedCoordinates = coordinates
        when (part) {
            AnchorPart.Container -> anchor.updateContainerCoordinates(coordinates)
            AnchorPart.Content -> anchor.updateContentCoordinates(coordinates)
            AnchorPart.Value -> anchor.updateDropdownValueCoordinates(coordinates)
        }
    }

    private fun clearCoordinates() {
        when (part) {
            AnchorPart.Container -> anchor.clearContainerCoordinates(trackedCoordinates)
            AnchorPart.Content -> anchor.clearContentCoordinates(trackedCoordinates)
            AnchorPart.Value -> anchor.clearDropdownValueCoordinates(trackedCoordinates)
        }
        trackedCoordinates = null
    }
}

/** Remembers the anchor and value fade, which can outlive the popup. */
@Composable
fun rememberGlassPopupAnchor(): GlassPopupAnchor {
    val scope = rememberCoroutineScope()
    val anchor = remember { GlassPopupAnchor() }
    val alpha = animateFloatAsState(
        targetValue = if (anchor.contentHidden) 0f else 1f,
        animationSpec = GlassMotion.default(),
        label = "glassPopupAnchorValue",
    )
    SideEffect {
        anchor.coroutineScope = scope
        anchor.valueAlphaState = alpha
    }
    return anchor
}

/** Reports the outer control geometry and hides it while its transform menu is showing. */
@Stable
fun Modifier.glassPopupAnchor(
    anchor: GlassPopupAnchor,
    cornerRadius: Dp,
    floating: Boolean = false,
): Modifier = then(GlassPopupAnchorElement(anchor, cornerRadius, floating))

/** Marks the portion of the control copied in the transform crossfade. */
@Stable
fun Modifier.glassPopupAnchorContent(anchor: GlassPopupAnchor): Modifier = then(GlassPopupAnchorPartElement(anchor, AnchorPart.Content))

/** Reports the row geometry without hiding the row. */
@Stable
fun Modifier.glassPopupAnchorRow(anchor: GlassPopupAnchor): Modifier = then(GlassPopupAnchorPartElement(anchor, AnchorPart.Container))

/** Marks the dropdown's displayed value: this fades while the popup is open. */
@Stable
fun Modifier.glassPopupAnchorValue(anchor: GlassPopupAnchor): Modifier = glassPopupAnchorValue(anchor, trackBounds = true)

@Stable
internal fun Modifier.glassPopupAnchorValue(anchor: GlassPopupAnchor, trackBounds: Boolean): Modifier = composed {
    val density = LocalDensity.current
    val outsets = remember(density) {
        with(density) { IntRect(12.dp.roundToPx(), 16.dp.roundToPx(), 12.dp.roundToPx(), 16.dp.roundToPx()) }
    }
    then(GlassPopupAnchorPartElement(anchor, AnchorPart.Value, trackBounds)).glassOutsetLayer(outsets) {
        alpha = maxOf(anchor.valueAlphaState?.value ?: 1f, anchor.dropdownValueAlpha).coerceIn(0f, 1f)
        val blur = 4.dp.toPx() * (1f - alpha)
        renderEffect = if (blur > 0.1f) BlurEffect(blur, blur, TileMode.Decal) else null
    }
}

/**
 * A menu that transforms from a control in the same window, with a blurred content handoff.
 * Mount in the full-size root [BoxScope] and keep composed through [onDismissFinished].
 * [onPanelBoundsInWindow] reports a moving panel rect in window px, and null after removal.
 * Set [handleBack] to false when the caller owns dismissal outside the shared host dispatcher.
 */
@Composable
fun BoxScope.GlassTransformPopup(
    show: Boolean,
    onDismissRequest: () -> Unit,
    anchor: GlassPopupAnchor,
    backdrop: Backdrop?,
    anchorContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    simplified: Boolean = false,
    stacked: Boolean = false,
    sizing: GlassPopupSizing = GlassPopupSizing(),
    horizontalAlignment: Alignment.Horizontal = Alignment.End,
    visuals: GlassPopupVisuals = GlassPopupDefaults.visuals(),
    anchorAlpha: Float = 1f,
    maskColor: Color = GlassPopupDefaults.maskColor(),
    cornerRadius: Dp = GlassPopupDefaults.CornerRadius,
    gap: Dp = 0.dp,
    contentPadding: PaddingValues = PaddingValues(vertical = GlassPopupDefaults.ContentPaddingVertical),
    onMeasured: ((Size) -> Unit)? = null,
    onDismissFinished: (() -> Unit)? = null,
    onPanelBoundsInWindow: ((Rect?) -> Unit)? = null,
    handleBack: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Start closed even when a host is first mounted for this open request.
    val visibility = remember { MutableTransitionState(false) }
    visibility.targetState = show
    val transition = rememberTransition(visibility, label = "glassTransformPopup")
    val bounds = transition.animateFloat(
        transitionSpec = { GlassMotion.transformBounds(targetState) },
        label = "glassTransformBounds",
    ) { if (it) 1f else 0f }
    val center = transition.animateFloat(
        transitionSpec = { GlassMotion.transformCenter(targetState) },
        label = "glassTransformCenter",
    ) { if (it) 1f else 0f }
    val iconMaterial = transition.animateFloat(
        transitionSpec = { GlassMotion.transformIconMaterial(targetState) },
        label = "glassTransformIcon",
    ) { if (it) 1f else 0f }
    val contentMaterial = transition.animateFloat(
        transitionSpec = { GlassMotion.transformContentMaterial(targetState) },
        label = "glassTransformContent",
    ) { if (it) 1f else 0f }

    val pushedBack = animateFloatAsState(
        targetValue = if (stacked) 1f else 0f,
        animationSpec = GlassMotion.secondaryPopup(stacked),
        label = "glassTransformStacked",
    )
    val maskAlpha = animateFloatAsState(
        targetValue = if (stacked) 1f else 0f,
        animationSpec = GlassMotion.secondaryPopupMask(stacked),
        label = "glassTransformMask",
    )
    val active by remember(show, bounds, center) {
        derivedStateOf(structuralEqualityPolicy()) {
            show || bounds.value > GlassMotion.TRANSFORM_VISIBILITY_THRESHOLD || center.value > GlassMotion.TRANSFORM_VISIBILITY_THRESHOLD
        }
    }
    NotifyGlassPopupDismissed(show, active, onDismissFinished)
    val backProgress = rememberGlassPopupBackProgress(
        show = show,
        active = active,
        enabled = show && !stacked,
        retainWhenInactive = false,
        resetSpec = GlassMotion.transformBounds(true),
        onDismissRequest = onDismissRequest,
        handleBack = handleBack,
    )

    fun geometryProgress() = popupFractionWithBack(bounds.value, backProgress.value)
    fun centerProgress() = popupFractionWithBack(center.value, backProgress.value)
    val currentShow by rememberUpdatedState(show)
    val closeVelocity = remember { CloseVelocityTracker() }
    val travel = remember { TransformTravel() }
    LaunchedEffect(active, show) {
        if (!show && active) {
            var prevBounds = bounds.value
            var prevCenter = center.value
            var prevNanos = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val currBounds = bounds.value
                val currCenter = center.value
                val dt = (now - prevNanos) / 1_000_000_000f
                if (dt > 0f) {
                    closeVelocity.boundsVelocity = (currBounds - prevBounds) / dt
                    closeVelocity.centerVelocity = (currCenter - prevCenter) / dt
                }
                prevBounds = currBounds
                prevCenter = currCenter
                prevNanos = now
            }
        } else {
            closeVelocity.boundsVelocity = 0f
            closeVelocity.centerVelocity = 0f
        }
    }
    SideEffect { anchor.popupVisuals = visuals }
    DisposableEffect(anchor) {
        onDispose { anchor.popupVisuals = null }
    }
    DisposableEffect(active, anchor) {
        anchor.contentHidden = active
        if (active) anchor.cancelCloseRebound()
        onDispose {
            anchor.contentHidden = false
            if (active && !currentShow) {
                val anchorRect = anchor.containerBounds
                val scaleX = if (anchorRect.width > 0f && travel.endWidth > anchorRect.width) (travel.endWidth / anchorRect.width) - 1f else 0f
                val scaleY = if (anchorRect.height > 0f && travel.endHeight > anchorRect.height) (travel.endHeight / anchorRect.height) - 1f else 0f
                val offsetX = if (anchorRect.width > 0f) travel.endCenterX - anchorRect.center.x else 0f
                val offsetY = if (anchorRect.height > 0f) travel.endCenterY - anchorRect.center.y else 0f
                val momentum = backReboundMomentum(backProgress.value)
                anchor.startCloseRebound(
                    boundsValue = geometryProgress(),
                    boundsVelocity = closeVelocity.boundsVelocity * momentum,
                    centerValue = centerProgress(),
                    centerVelocity = closeVelocity.centerVelocity * momentum,
                    scaleXFactor = scaleX,
                    scaleYFactor = scaleY,
                    offsetX = offsetX,
                    offsetY = offsetY,
                )
            }
        }
    }
    if (!active) return

    val anchorSurface = anchor.surface
    val anchorMaterialAlpha = anchor.surfaceMaterialAlpha
    val anchorVisuals = remember(anchorSurface, visuals, anchorMaterialAlpha) {
        anchorSurface?.let {
            visuals.copy(
                style = it.style,
                material = it.material,
                stroke = it.stroke,
                containerColor = it.fill.copy(alpha = it.fill.alpha * anchorMaterialAlpha),
                alpha = anchorMaterialAlpha,
            )
        }
    }
    val menuBackdrop = backdrop ?: anchorSurface?.backdrop
    val materialProgress = remember(bounds, backProgress) {
        derivedStateOf(structuralEqualityPolicy()) { popupFractionWithBack(bounds.value, backProgress.value).coerceIn(0f, 1f) }
    }
    val drawAnchorSurface by remember(anchorSurface, materialProgress) {
        derivedStateOf(structuralEqualityPolicy()) { anchorSurface != null && materialProgress.value < 1f }
    }
    val drawMenuSurface by remember(anchorSurface, materialProgress) {
        derivedStateOf(structuralEqualityPolicy()) { anchorSurface == null || materialProgress.value > 0f }
    }

    val layoutDirection = LocalLayoutDirection.current
    fun startRect() = anchor.containerBounds
    fun iconRect() = anchor.contentBounds.takeUnless { it.isEmpty } ?: anchor.containerBounds
    fun iconProgress() = popupFractionWithBack(iconMaterial.value, backProgress.value)
    fun contentProgress() = popupFractionWithBack(contentMaterial.value, backProgress.value)
    fun stackedProgress() = popupFractionWithBack(pushedBack.value, anchor.secondaryBackProgress)
    fun panelAlpha() = transformPanelAlpha(
        floating = if (anchorSurface != null) anchor.surfaceFloating || anchor.surfaceVisibility > 0f else anchor.floating,
        anchorAlpha = if (anchorSurface != null) anchor.surfaceVisibility else anchorAlpha,
        geometryProgress = geometryProgress(),
        iconMaterial = iconProgress(),
    )
    val hostOrigin = remember { mutableStateOf(Offset.Zero) }
    val shadowAlpha = remember(anchorSurface, visuals.alpha, materialProgress) {
        { if (anchorSurface != null && anchorSurface.shadow == null) visuals.alpha * materialProgress.value else visuals.alpha }
    }

    GlassPopupSurface(
        onDismissRequest = onDismissRequest,
        backdrop = menuBackdrop,
        sizing = sizing,
        visuals = visuals,
        shadowAlpha = shadowAlpha,
        contentPadding = contentPadding,
        panelLayer = {
            val rect = startRect()
            alpha = panelAlpha()
            transformOrigin = TransformOrigin(
                if (rect.center.x < travel.endCenterX) 0f else 1f,
                if (rect.center.y < travel.endCenterY) 0f else 1f,
            )
            val s = 1f - 0.05f * stackedProgress()
            scaleX = s
            scaleY = s
        },
        overlay = {
            val fraction = popupFractionWithBack(maskAlpha.value, anchor.secondaryBackProgress).coerceIn(0f, 1f)
            if (fraction > GlassMotion.POPUP_MASK_MIN_VISIBLE_CHANGE) drawRect(maskColor.copy(alpha = maskColor.alpha * fraction))
        },
        frame = { end, windowBounds ->
            val rect = startRect()
            val settled = placeGlassPopup(rect.translate(0f, gap.toPx()), end, sizing.safeMargin.toPx(), windowBounds, layoutDirection, horizontalAlignment)
            travel.endCenterX = settled.rect.center.x
            travel.endCenterY = settled.rect.center.y
            travel.endWidth = end.width
            travel.endHeight = end.height
            transformFrame(rect, end, settled, geometryProgress(), centerProgress(), anchor.cornerRadius, cornerRadius)
        },
        contentLayer = { end, _ ->
            val rect = startRect()
            val width = rect.width + (end.width - rect.width) * geometryProgress()
            val scale = if (end.width > 0f) (width / end.width).coerceAtLeast(0f) else 1f
            scaleX = scale
            scaleY = scale
            val fraction = contentProgress()
            alpha = fraction
            val blur = GlassMotion.TRANSFORM_BLUR_PX * (1f - fraction)
            renderEffect = if (blur > 0.5f) BlurEffect(blur, blur, TileMode.Decal) else null
        },
        modifier = modifier,
        surface = { shape ->
            if (drawAnchorSurface && anchorSurface != null && anchorVisuals != null) {
                GlassPopupBackground(anchorSurface.backdrop, shape, anchorVisuals, underlayMaterial = anchorSurface.underlayMaterial)
            }
            if (drawMenuSurface) {
                GlassPopupBackground(
                    backdrop = menuBackdrop,
                    shape = shape,
                    visuals = visuals,
                    modifier = Modifier.graphicsLayer { alpha = if (anchorSurface != null) materialProgress.value else 1f },
                )
            }
        },
        onMeasured = onMeasured,
        onPanelBoundsInWindow = onPanelBoundsInWindow,
        interactive = isTransformPopupInteractive(show, stacked),
        content = content,
    )

    val renderAnchorContent by remember(simplified, show, iconMaterial, backProgress) {
        derivedStateOf(structuralEqualityPolicy()) {
            shouldRenderAnchorContent(simplified, show && backProgress.value == 0f) &&
                popupFractionWithBack(iconMaterial.value, backProgress.value) < 0.999f
        }
    }
    if (renderAnchorContent) {
        Box(
            modifier = Modifier
                .onGloballyPositioned { hostOrigin.value = it.positionInWindow() }
                .layout { measurable, constraints ->
                    val rect = iconRect()
                    val placeable = measurable.measure(
                        Constraints.fixed(rect.width.fastRoundToInt().coerceAtLeast(0), rect.height.fastRoundToInt().coerceAtLeast(0)),
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place((rect.left - hostOrigin.value.x).fastRoundToInt(), (rect.top - hostOrigin.value.y).fastRoundToInt())
                    }
                }
                .graphicsLayer {
                    val rect = startRect()
                    translationX = (travel.endCenterX - rect.center.x) * centerProgress()
                    translationY = (travel.endCenterY - rect.center.y) * centerProgress()
                    val width = rect.width + (travel.endWidth - rect.width) * geometryProgress()
                    val growth = if (rect.width > 0f) width / rect.width else 1f
                    scaleX = growth
                    scaleY = growth
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                    val fraction = iconProgress()
                    alpha = 1f - fraction
                    val blur = GlassMotion.TRANSFORM_BLUR_PX * fraction
                    renderEffect = if (blur > 0.5f) BlurEffect(blur, blur, TileMode.Decal) else null
                }
                .clearAndSetSemantics { },
            content = { anchorContent() },
        )
    }
}

internal fun shouldRenderAnchorContent(simplified: Boolean, show: Boolean): Boolean = !simplified || !show
internal fun isTransformPopupInteractive(show: Boolean, stacked: Boolean): Boolean = show && !stacked

internal fun transformPanelAlpha(
    floating: Boolean,
    anchorAlpha: Float,
    geometryProgress: Float,
    iconMaterial: Float,
): Float = if (floating) lerp(anchorAlpha, 1f, geometryProgress.coerceIn(0f, 1f)) else iconMaterial

private fun transformFrame(
    anchor: Rect,
    end: Size,
    placement: GlassPopupPlacement,
    sizeFraction: Float,
    positionFraction: Float,
    startRadius: Dp,
    endRadius: Dp,
): GlassPopupFrame {
    val width = anchor.width + (end.width - anchor.width) * sizeFraction
    val height = anchor.height + (end.height - anchor.height) * sizeFraction
    val centerX = anchor.center.x + (placement.rect.center.x - anchor.center.x) * positionFraction
    val centerY = anchor.center.y + (placement.rect.center.y - anchor.center.y) * positionFraction
    return GlassPopupFrame(
        rect = Rect(centerX - width / 2f, centerY - height / 2f, centerX + width / 2f, centerY + height / 2f),
        cornerRadius = startRadius + (endRadius - startRadius) * sizeFraction,
    )
}

/** Written in measure, read during drawing to align the anchor copy without a frame of delay. */
private class TransformTravel {
    var endCenterX: Float = 0f
    var endCenterY: Float = 0f
    var endWidth: Float = 0f
    var endHeight: Float = 0f
}

private class CloseVelocityTracker {
    var boundsVelocity: Float = 0f
    var centerVelocity: Float = 0f
}
