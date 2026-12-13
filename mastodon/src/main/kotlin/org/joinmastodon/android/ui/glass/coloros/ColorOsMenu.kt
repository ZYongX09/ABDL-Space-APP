// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Adapted from COUI ListPopupLayout, CascadingListPopupLayout and PopupMaterial (2a6ac5478295).
package org.joinmastodon.android.ui.glass.coloros

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.joinmastodon.android.ui.compose.ui.isInDarkTheme
import org.joinmastodon.android.ui.glass.coloros.blur.Backdrop
import org.joinmastodon.android.ui.glass.coloros.blur.MaterialBlurDefaults
import org.joinmastodon.android.ui.glass.coloros.blur.couiMaterialBlur
import org.joinmastodon.android.ui.glass.coloros.effect.popupMaterialEffect
import org.joinmastodon.android.ui.glass.coloros.effect.popupPanelLightInput
import org.joinmastodon.android.ui.glass.coloros.effect.rememberPopupPanelLight
import org.joinmastodon.android.ui.glass.coloros.shape.addSquircleRect
import org.joinmastodon.android.ui.glass.coloros.shape.couiSquircleSurface
import org.joinmastodon.android.ui.glass.coloros.shape.isSquircleEnabled
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import kotlin.math.roundToInt

internal val ColorOsPopupCorner = 28.dp
internal const val ColorOsPopupWeight = 2.5f
private val shadowShape = RoundedCornerShape(ColorOsPopupCorner)
private const val MAIN = "main"
private const val SUB = "sub"

/** Home delegates Back from the existing AppKit stack without an additional window callback. */
internal class ColorOsMenuBackHandle {
    var dismiss: (() -> Unit)? = null
    fun handle(): Boolean {
        val action = dismiss ?: return false
        action()
        return true
    }
}

private class PanelGeometry {
    var main by mutableStateOf(IntRect.Zero)
    var path by mutableStateOf(PopupGravityPath.None)
    var enterPivot by mutableStateOf(TransformOrigin.Center)
    var submenu by mutableStateOf<SubmenuGeometry?>(null)
    var mainCoordinates: LayoutCoordinates? = null
    val rowCoordinates = mutableMapOf<DropdownItem, LayoutCoordinates>()
}

/** The caller owns the overlay lifetime; COUI's three waves own its drawn lifetime. */
@Composable
internal fun BoxScope.ColorOsMenu(
    show: Boolean,
    onDismissRequest: () -> Unit,
    anchorBounds: Rect,
    backdrop: Backdrop?,
    entries: List<DropdownEntry>,
    touchPoint: Offset = Offset.Unspecified,
    alignEnd: Boolean = false,
    collapseOnSelection: Boolean = true,
    handleBack: Boolean = true,
    onDismissFinished: (() -> Unit)? = null,
    onPanelBoundsInWindow: ((Rect?) -> Unit)? = null,
    onPresented: (() -> Unit)? = null,
    backHandle: ColorOsMenuBackHandle? = null,
    hostAvoidsIme: Boolean = false,
) {
    val groups = remember(entries) { entries.filter { it.items.isNotEmpty() } }
    val colors = colorOsColors(isInDarkTheme())
    val squircleEnabled = isSquircleEnabled()
    val currentDismiss by rememberUpdatedState(onDismissRequest)
    val currentFinished by rememberUpdatedState(onDismissFinished)
    val shownNow by rememberUpdatedState(show)
    var visible by remember { mutableStateOf(false) }
    var submenuOpen by remember { mutableStateOf<DropdownItem?>(null) }
    var displayedSubmenu by remember { mutableStateOf<DropdownItem?>(null) }
    var subAnchor by remember { mutableStateOf(IntRect.Zero) }
    val geometry = remember { PanelGeometry() }
    val path = remember { Animatable(0f) }
    val scale = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    val sub = remember { Animatable(0f) }
    val backRoot = remember { Animatable(0f) }
    val backSub = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val dismiss = remember {
        {
            if (shownNow) {
                if (submenuOpen != null) submenuOpen = null else currentDismiss()
            }
        }
    }
    LaunchedEffect(show) {
        if (show) {
            visible = true
            backRoot.snapTo(0f)
            backSub.snapTo(0f)
            if (displayedSubmenu != null) {
                sub.snapTo(0f)
                displayedSubmenu = null
                submenuOpen = null
            }
            snapshotFlow { geometry.main }.first { it.width > 0 && it.height > 0 }
            threeWaves(path, scale, alpha, true)
        } else if (visible) {
            // A full dismissal takes the currently drawn submenu along with the main menu.
            sub.stop()
            threeWaves(path, scale, alpha, false)
            path.snapTo(0f)
            scale.snapTo(0f)
            alpha.snapTo(0f)
            sub.snapTo(0f)
            backRoot.snapTo(0f)
            backSub.snapTo(0f)
            visible = false
            displayedSubmenu = null
            submenuOpen = null
            geometry.main = IntRect.Zero
            currentFinished?.invoke()
        }
    }
    LaunchedEffect(submenuOpen) {
        val item = submenuOpen
        if (item != null) {
            if (displayedSubmenu != null && displayedSubmenu !== item) sub.snapTo(0f)
            displayedSubmenu = item
            backSub.snapTo(0f)
            sub.animateTo(1f, ColorOsMenuMotion.Submenu)
        } else if (displayedSubmenu != null && shownNow) {
            // Continue at the gesture's displayed progress, not at its pre-Back target.
            if (backSub.value > 0f) sub.snapTo(sub.value * (1f - backSub.value))
            backSub.snapTo(0f)
            sub.animateTo(0f, ColorOsMenuMotion.Submenu)
            displayedSubmenu = null
        }
    }
    if ((!show && !visible) || groups.isEmpty() || anchorBounds.isEmpty) return

    DisposableEffect(backHandle, show) {
        if (show) backHandle?.dismiss = dismiss
        onDispose { if (backHandle != null && backHandle.dismiss === dismiss) backHandle.dismiss = null }
    }
    if (handleBack) {
        val event = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
        NavigationBackHandler(
            state = event, isBackEnabled = show,
            onBackCompleted = dismiss,
            onBackCancelled = {
                scope.launch { backRoot.animateTo(0f, ColorOsMenuMotion.ScaleEnter) }
                scope.launch { backSub.animateTo(0f, ColorOsMenuMotion.Submenu) }
            },
        )
        LaunchedEffect(event) {
            snapshotFlow { event.transitionState }.collect { state ->
                if (state is NavigationEventTransitionState.InProgress && state.direction == NavigationEventTransitionState.TRANSITIONING_BACK) {
                    val track = if (submenuOpen != null) backSub else backRoot
                    track.snapTo(state.latestEvent.progress.coerceIn(0f, 1f))
                }
            }
        }
    }
    if (show && onPresented != null) SideEffect { onPresented() }

    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val window = LocalWindowInfo.current.containerSize
    var hostRect by remember { mutableStateOf(IntRect.Zero) }
    val compact = window.width / density.density < 600f
    val gap = with(density) { 8.dp.roundToPx() }
    val anchor = if (touchPoint.isSpecified) {
        IntRect(touchPoint.x.roundToInt(), touchPoint.y.roundToInt(), touchPoint.x.roundToInt(), touchPoint.y.roundToInt())
    } else anchorBounds.toIntRect()
    val cutout = WindowInsets.displayCutout
    val statusTop = WindowInsets.statusBars.getTop(density)
    val systemBottom = WindowInsets.navigationBars.getBottom(density) + WindowInsets.captionBar.getBottom(density)
    val imeBottom = if (hostAvoidsIme) 0 else WindowInsets.ime.getBottom(density)
    val safe = with(density) {
        val margin = colorOsMenuSideBarrierDp(window.width / this.density, window.height / this.density).dp.roundToPx()
        val left = maxOf(hostRect.left, margin, cutout.getLeft(this, layoutDirection))
        val right = minOf(hostRect.right, window.width - maxOf(margin, cutout.getRight(this, layoutDirection)))
        val top = maxOf(hostRect.top, statusTop) + 16.dp.roundToPx()
        val bottom = minOf(hostRect.bottom, window.height - maxOf(systemBottom, imeBottom)) - 32.dp.roundToPx()
        IntRect(left, top, right.coerceAtLeast(left), bottom.coerceAtLeast(top))
    }
    val anchoredAtPoint = touchPoint.isSpecified
    val availableTop = (safe.top + gap).coerceAtMost(safe.bottom)
    val available = IntRect(safe.left, availableTop, safe.right, (safe.bottom - gap).coerceAtLeast(availableTop))
    val currentBounds by rememberUpdatedState(onPanelBoundsInWindow)
    // Read the actual logic state at the input event, not just the state of the exit layer.
    val rootEnabled = show && submenuOpen == null
    val rootInput: () -> Boolean = { shownNow && submenuOpen == null && alpha.value > 0f }
    val subProgress: () -> Float = { (sub.value * (1f - backSub.value)).coerceIn(0f, 1f) }
    val subInput: () -> Boolean = { shownNow && submenuOpen != null && subProgress() > .1f && geometry.submenu != null }
    val selection: (DropdownItem) -> Unit = { item ->
        if (collapseOnSelection) currentDismiss()
        item.onClick?.invoke()
    }
    val expand: (DropdownItem) -> Unit = { item ->
        val main = geometry.mainCoordinates
        val row = geometry.rowCoordinates[item]
        if (main?.isAttached == true && row?.isAttached == true) {
            val pos = main.localPositionOf(row, Offset.Zero)
            val left = pos.x.roundToInt()
            val top = pos.y.roundToInt()
            subAnchor = IntRect(left, top, left + row.size.width, top + row.size.height)
            submenuOpen = item
        }
    }
    val morph: () -> Float = { scale.value * (1f - backRoot.value) }
    val opacity: () -> Float = { (alpha.value * (1f - backRoot.value)).coerceIn(0f, 1f) }
    val mainTouch = remember { TouchMotionState() }
    val secondary = displayedSubmenu
    Box(Modifier.matchParentSize().onGloballyPositioned {
        val p = it.positionInWindow()
        val x = p.x.roundToInt()
        val y = p.y.roundToInt()
        hostRect = IntRect(x, y, x + it.size.width, y + it.size.height)
    }) {
        if (show) Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
        if (available.width <= 0 || available.height <= 0 || hostRect == IntRect.Zero) return@Box
        Layout(
            modifier = Modifier.fillMaxSize().graphicsLayer {
                val r = geometry.main
                if (size.width > 0 && size.height > 0 && r.width > 0) {
                    val factor = morph().coerceAtLeast(0f)
                    scaleX = factor
                    scaleY = factor
                    val offset = geometry.path.pointAt(path.value * (1f - backRoot.value))
                    translationX = offset.x
                    translationY = offset.y
                    transformOrigin = TransformOrigin((r.center.x - hostRect.left).toFloat() / size.width,
                        (r.center.y - hostRect.top).toFloat() / size.height)
                } else this.alpha = 0f
            },
            content = {
                val mainLight = rememberPopupPanelLight()
                Box(
                    Modifier.layoutId(MAIN).graphicsLayer {
                        val g = geometry.submenu
                        val p = subProgress()
                        scaleX = lerp(1f, g?.mainScale ?: 1f, p)
                        scaleY = scaleX
                        translationY = (g?.mainTranslationY ?: 0f) * p
                        transformOrigin = g?.mainPivot ?: TransformOrigin.Center
                    }.popupTouchMotion(mainTouch, enabled = rootEnabled && secondary == null) { geometry.submenu?.mainPivot ?: geometry.enterPivot }
                        .colorOsPopupShadow(colors.isDark, opacity)
                        .graphicsLayer { this.alpha = opacity() }
                        .colorOsPopupMaterial(backdrop, colors)
                        .popupMaterialEffect(colors.isDark, true, mainLight, trackTouches = rootEnabled,
                            spotLightSuppressed = { submenuOpen != null || displayedSubmenu != null })
                        .onGloballyPositioned {
                            geometry.mainCoordinates = it
                            currentBounds?.invoke(it.boundsInWindow())
                        },
                ) {
                    ColorOsMenuRows(groups, colors, Modifier.graphicsLayer {
                        this.alpha = lerp(1f, geometry.submenu?.mainContentAlpha ?: 1f, subProgress())
                    }, inputEnabled = rootEnabled, canChoose = rootInput, onExpand = expand, onSelected = selection,
                        onRow = { item, coordinates -> if (!item.children.isNullOrEmpty()) geometry.rowCoordinates[item] = coordinates })
                    if (show && submenuOpen != null) Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
                }
                if (secondary != null) {
                    val subTouch = remember(secondary) { TouchMotionState() }
                    val subLight = rememberPopupPanelLight()
                    val panelAlpha: () -> Float = {
                        val p = subProgress()
                        opacity() * if (compact) 1f else if (backdrop?.isReady == true && p <= .1f) 0f else p
                    }
                    Box(Modifier.layoutId(SUB).graphicsLayer {
                        val g = geometry.submenu ?: return@graphicsLayer
                        val p = subProgress()
                        translationX = mainTouch.translationX.value
                        if (g.compact) {
                            val start = if (submenuOpen == null) g.collapseStartTranslationY(p) else g.subStartTranslationY
                            translationY = maxOf((safe.top - g.subRect.top).toFloat(), lerp(start, 0f, p) + mainTouch.translationY.value)
                            scaleX = mainTouch.scaleX.value
                            scaleY = mainTouch.scaleY.value
                        } else {
                            translationY = mainTouch.translationY.value
                            scaleX = (p + mainTouch.scaleX.value - 1f).coerceAtLeast(0f)
                            scaleY = (p + mainTouch.scaleY.value - 1f).coerceAtLeast(0f)
                            transformOrigin = g.subPivot
                        }
                    }.popupTouchMotion(subTouch, enabled = show && submenuOpen != null) { geometry.submenu?.subPivot ?: TransformOrigin.Center }
                        .popupPanelLightInput(subLight, enabled = show && submenuOpen != null)) {
                        Box(Modifier.matchParentSize().cascadeBand(geometry, subProgress)
                            .colorOsPopupShadow(colors.isDark) { if (compact) opacity() * subProgress() else panelAlpha() })
                        Box(Modifier.graphicsLayer { this.alpha = panelAlpha() }) {
                            Box(Modifier.matchParentSize().cascadeBand(geometry, subProgress).colorOsPopupMaterial(backdrop, colors))
                            Box(Modifier.matchParentSize().cascadeClip(geometry, subProgress, squircleEnabled).popupMaterialEffect(colors.isDark, true, subLight, trackTouches = false))
                            val childGroups = remember(secondary, compact) { listOf(DropdownEntry(items = secondary.children.orEmpty())) }
                            ColorOsMenuRows(childGroups, colors, Modifier.cascadeClip(geometry, subProgress, squircleEnabled),
                                inputEnabled = show && submenuOpen != null, canChoose = subInput, onExpand = {}, onSelected = selection,
                                header = secondary.takeIf { compact }, onHeader = { submenuOpen = null })
                        }
                    }
                }
            },
        ) { measurables, constraints ->
            val mainConstraints = Constraints(maxWidth = available.width, maxHeight = available.height)
            val main = measurables.first { it.layoutId == MAIN }.measure(mainConstraints)
            val mainSize = IntSize(main.width, main.height)
            val point = locateDropdownPopup(anchor, available, mainSize, if (anchoredAtPoint) 0 else gap)
            val dirEnd = (layoutDirection == LayoutDirection.Ltr) == alignEnd
            val x = if (alignEnd && !anchoredAtPoint) {
                (if (dirEnd) anchor.right - main.width else anchor.left).coerceIn(available.left, (available.right - main.width).coerceAtLeast(available.left))
            } else point.x
            val positioned = IntOffset(x, point.y)
            val mainRect = IntRect(positioned, mainSize)
            val subGap = 12.dp.roundToPx()
            val child = measurables.firstOrNull { it.layoutId == SUB }?.measure(
                Constraints(minWidth = main.width, maxWidth = main.width, maxHeight = (safe.height - subGap).coerceAtLeast(0)),
            )
            val childGeometry = if (child == null || subAnchor == IntRect.Zero) null else computeSubmenuGeometry(
                mainRect, subAnchor.translate(mainRect.left, mainRect.top), anchor, IntSize(child.width, child.height), safe,
                compact, layoutDirection, 14.dp.roundToPx(), 14.dp.roundToPx(), subGap, 8.dp.roundToPx(),
            )
            geometry.main = mainRect
            geometry.path = popupGravityPathFor(anchor, mainRect)
            geometry.enterPivot = popupEnterPivot(anchor, positioned, mainSize)
            geometry.submenu = childGeometry
            layout(constraints.maxWidth, constraints.maxHeight) {
                main.place(x - hostRect.left, point.y - hostRect.top)
                if (child != null && childGeometry != null) child.place(childGeometry.subRect.left - hostRect.left,
                    childGeometry.subRect.top - hostRect.top, zIndex = 1f)
            }
        }
    }
    if (onPanelBoundsInWindow != null) DisposableEffect(Unit) { onDispose { currentBounds?.invoke(null) } }
}

private fun Rect.toIntRect() = IntRect(left.roundToInt(), top.roundToInt(), right.roundToInt(), bottom.roundToInt())

private suspend fun threeWaves(path: Animatable<Float, AnimationVector1D>, scale: Animatable<Float, AnimationVector1D>, alpha: Animatable<Float, AnimationVector1D>, opening: Boolean) = coroutineScope {
    val end = if (opening) 1f else 0f
    fun wave(value: Animatable<Float, AnimationVector1D>, enter: SpringSpec<Float>, exit: SpringSpec<Float>) = launch {
        value.animateTo(end, if (opening) enter else exit)
    }
    wave(path, ColorOsMenuMotion.PathEnter, ColorOsMenuMotion.PathExit)
    wave(scale, ColorOsMenuMotion.ScaleEnter, ColorOsMenuMotion.ScaleExit)
    wave(alpha, ColorOsMenuMotion.OpacityEnter, ColorOsMenuMotion.OpacityExit)
    Unit
}

@Composable
internal fun Modifier.colorOsPopupMaterial(backdrop: Backdrop?, colors: ColorOsColors, radius: androidx.compose.ui.unit.Dp = ColorOsPopupCorner): Modifier =
    couiSquircleSurface(if (backdrop == null) colors.popup else Color.Transparent, radius, ColorOsPopupWeight)
        .then(if (backdrop == null) Modifier else Modifier.couiMaterialBlur(
            backdrop = backdrop, style = MaterialBlurDefaults.popup(colors.isDark), fallbackColor = colors.popup,
        ))

@Composable
private fun Modifier.colorOsPopupShadow(dark: Boolean, alpha: () -> Float): Modifier {
    val e = if (dark) 36f else 180f
    val lightY = if (dark) -1500f else -200f
    val lightRadius = if (dark) 12000f else 2000f
    val colorAlpha = (if (dark) 150f else 48f) / 255f
    var centerY by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    return onGloballyPositioned { centerY = it.positionInWindow().y + it.size.height / 2f }
        .dropShadow(shadowShape) {
            radius = (e / 2f).dp.toPx()
            color = Color.Black.copy(alpha = colorAlpha * .039f / (1f + e / 128f) * alpha())
        }.dropShadow(shadowShape) {
            radius = (lightRadius * e / (10000f - e) / 1.5f).dp.toPx()
            offset = Offset(0f, (e * (centerY / density - lightY) / (10000f - e)).dp.toPx())
            color = Color.Black.copy(alpha = colorAlpha * .19f * alpha())
        }
}

private fun Modifier.cascadeBand(geometry: PanelGeometry, progress: () -> Float) = layout { child, constraints ->
    val g = geometry.submenu
    val p = progress()
    val top = g?.bandTop(p)?.toInt() ?: 0
    val height = g?.bandHeight(p, constraints.maxHeight.toFloat())?.toInt() ?: 0
    val panel = child.measure(Constraints.fixed(constraints.maxWidth, height))
    layout(constraints.maxWidth, constraints.maxHeight) { panel.place(0, top) }
}

private fun Modifier.cascadeClip(geometry: PanelGeometry, progress: () -> Float, squircleEnabled: Boolean) = drawWithCache {
    val path = Path()
    val corner = ColorOsPopupCorner.toPx()
    onDrawWithContent {
        val g = geometry.submenu ?: return@onDrawWithContent
        val p = progress()
        val height = g.bandHeight(p, size.height)
        if (height <= 0f) return@onDrawWithContent
        path.rewind()
        path.addSquircleRect(size.width, height, corner, ColorOsPopupWeight, squircleEnabled)
        path.translate(Offset(0f, g.bandTop(p)))
        clipPath(path) { this@onDrawWithContent.drawContent() }
    }
}
