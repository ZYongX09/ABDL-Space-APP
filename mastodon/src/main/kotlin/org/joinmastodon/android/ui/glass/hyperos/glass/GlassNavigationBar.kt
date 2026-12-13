// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

@file:OptIn(InternalGraphicsResourceApi::class)

package org.joinmastodon.android.ui.glass.hyperos.glass

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.util.fastRoundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.joinmastodon.android.ui.glass.hyperos.blur.Backdrop
import org.joinmastodon.android.ui.glass.hyperos.material.EdgeStroke
import org.joinmastodon.android.ui.glass.hyperos.material.GlassDefaults
import org.joinmastodon.android.ui.glass.hyperos.material.GlassEdgeStrokes
import org.joinmastodon.android.ui.glass.hyperos.material.GlassMaterial
import org.joinmastodon.android.ui.glass.hyperos.material.GlassMaterials
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShadow
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShadows
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShape
import org.joinmastodon.android.ui.glass.hyperos.material.GlassStyle
import org.joinmastodon.android.ui.glass.hyperos.material.internal.InternalGraphicsResourceApi
import org.joinmastodon.android.ui.glass.hyperos.material.internal.rememberGraphicsResourceGeneration
import org.joinmastodon.android.ui.glass.hyperos.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.basic.BadgedBox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

/**
 * One destination in a [GlassNavigationBar]. [iconContent] can render a custom/animated icon
 * instead of [icon] and receives the animated tint. It should not handle tab input itself.
 */
@Stable
data class GlassNavigationItem(
    val icon: ImageVector? = null,
    val label: String? = null,
    val contentDescription: String? = null,
    val badge: (@Composable () -> Unit)? = null,
    val iconContent: (@Composable (Color) -> Unit)? = null,
)

/** Same floating margin when an AppKit host consumes the insets before Compose sees them. */
internal fun glassNavigationBottomPadding(systemBottom: Dp): Dp = when {
    systemBottom <= 16.dp -> 20.dp
    systemBottom >= 28.dp -> systemBottom
    else -> 12.dp + systemBottom
}

/** Default values for [GlassNavigationBar]. */
object GlassNavigationBarDefaults {

    /** Minimum height; wrapped captions can make the bar taller. */
    val Height: Dp = 54.dp

    /** Space between the glass capsule and an optional trailing action. */
    val ActionSpacing: Dp = 12.dp

    val IconSize: Dp = 25.dp
    val LabelSize: Dp = 11.dp
    val LargeLabelSize: Dp = 16.dp
    val ContentPaddingVertical: Dp = 6.dp
    val LabelSpacing: Dp = 0.dp
    val IndicatorPaddingVertical: Dp = 3.dp
    val ContentPaddingHorizontal: Dp = 8.dp
    val IndicatorOverhang: Dp = 5.dp
    val PressedAlpha: Float = 0.6f

    /** The rim traced around the bar. */
    @Composable
    @ReadOnlyComposable
    fun stroke(): EdgeStroke = GlassEdgeStrokes.forTheme(
        isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f,
    )

    /** The bar's own body. */
    @Composable
    fun material(): GlassMaterial = dynamicGlassMaterial(
        GlassMaterials.puredThinGlass(
            isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f,
        ),
    )

    /** Resting indicator fill. */
    @Composable
    @ReadOnlyComposable
    fun indicatorColor(): Color = indicatorTint().copy(
        alpha = if (MiuixTheme.colorScheme.background.luminance() < 0.5f) 0.12f else 0.06f,
    )

    /** Pressed indicator fill, using the same theme tint at a higher opacity. */
    @Composable
    @ReadOnlyComposable
    fun indicatorPressedColor(): Color = indicatorTint().copy(
        alpha = if (MiuixTheme.colorScheme.background.luminance() < 0.5f) 0.26f else 0.16f,
    )

    @Composable
    @ReadOnlyComposable
    private fun indicatorTint(): Color = when {
        MiuixTheme.isDynamicColor -> MiuixTheme.colorScheme.primary
        MiuixTheme.colorScheme.background.luminance() < 0.5f -> Color.White
        else -> Color.Black
    }
}

/**
 * A floating bottom bar on glass. The indicator follows the pointer while dragging and settles
 * from its current position and velocity on release. A cancelled gesture does not select a tab.
 *
 * @param onSelect Called once with the final index on pointer release or keyboard/accessibility activation.
 * @param backdrop The scene to sample; `null` uses the theme's surfaceContainer fill.
 * @param defaultWindowInsetsPadding Disable when the caller supplies the floating margin and insets.
 * @param onItemLongClick Return true to consume the gesture without selecting on release.
 * @param trailingAction Optional independent action, sharing the bar's show/hide transition.
 */
@Composable
fun GlassNavigationBar(
    items: List<GlassNavigationItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    defaultWindowInsetsPadding: Boolean = true,
    style: GlassStyle = GlassDefaults.Style,
    shape: GlassShape = GlassShape(CornerSize(50), CornerSize(50), CornerSize(50), CornerSize(50)),
    alpha: Float = 1f,
    visible: Boolean = true,
    stroke: EdgeStroke? = GlassNavigationBarDefaults.stroke(),
    shadow: GlassShadow? = GlassShadows.Float,
    height: Dp = GlassNavigationBarDefaults.Height,
    material: GlassMaterial? = GlassNavigationBarDefaults.material(),
    indicatorColor: Color = GlassNavigationBarDefaults.indicatorColor(),
    indicatorPressedColor: Color = GlassNavigationBarDefaults.indicatorPressedColor(),
    selectedColor: Color = if (MiuixTheme.isDynamicColor) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onBackground,
    unselectedColor: Color = MiuixTheme.colorScheme.onBackground,
    onItemLongClick: ((Int) -> Boolean)? = null,
    trailingAction: (@Composable () -> Unit)? = null,
) {
    if (items.isEmpty()) return
    val index = selectedIndex.coerceIn(0, items.lastIndex)
    val iconGeneration = rememberGraphicsResourceGeneration()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val labelSize = with(density) {
        if (fontScale >= 1.6f) GlassNavigationBarDefaults.LargeLabelSize.toSp() else GlassNavigationBarDefaults.LabelSize.toSp()
    }
    val contentStart = with(density) { GlassNavigationBarDefaults.ContentPaddingHorizontal.toPx() }
    val contentInset = with(density) { GlassNavigationBarDefaults.ContentPaddingHorizontal.toPx() }
    val overhang = with(density) { GlassNavigationBarDefaults.IndicatorOverhang.toPx() }

    val barWidthState = remember { mutableIntStateOf(0) }
    val pressedIndexState = remember { mutableIntStateOf(-1) }
    val dragging = remember { mutableStateOf(false) }
    var settleGeneration by remember { mutableIntStateOf(0) }

    val showScale = remember { Animatable(if (visible) 1f else GlassMotion.NAV_HIDE_SCALE) }
    var interactionEnabled by remember { mutableStateOf(visible) }
    LaunchedEffect(visible) {
        if (visible) {
            interactionEnabled = true
            delay(GlassMotion.NAV_SHOW_DELAY_MS.milliseconds)
            showScale.animateTo(1f, GlassMotion.navShowHide())
        } else {
            showScale.animateTo(GlassMotion.NAV_HIDE_SCALE, GlassMotion.navShowHide())
            interactionEnabled = false
        }
    }

    val scope = rememberCoroutineScope()
    val left = remember { Animatable(0f) }
    val right = remember { Animatable(0f) }
    fun animateIndicator(
        newLeft: Float,
        newRight: Float,
        leftSpring: SpringSpec<Float> = GlassMotion.edgeSpring(newLeft <= left.value),
        rightSpring: SpringSpec<Float> = GlassMotion.edgeSpring(newLeft > left.value),
    ) {
        if (left.targetValue == newLeft && right.targetValue == newRight) return
        // Shared springs preserve velocity when the target changes.
        scope.launch { left.animateTo(newLeft, leftSpring) }
        scope.launch { right.animateTo(newRight, rightSpring) }
    }

    // Settle after composition commits the selection returned by onSelect. The even split waits
    // for the bar's size, so its first "no slot yet" result is revisited once it is known.
    LaunchedEffect(index, settleGeneration, items.size, contentStart, contentInset, overhang) {
        snapshotFlow { barWidthState.intValue }.collectLatest { currentBarWidth ->
            if (dragging.value || currentBarWidth <= contentStart + contentInset) return@collectLatest
            val slotWidth = ((currentBarWidth - contentStart - contentInset) / items.size).coerceAtLeast(0f)
            val targetLeft = contentStart - overhang + index * slotWidth
            val targetRight = contentStart + overhang + (index + 1) * slotWidth
            if (right.value <= left.value) {
                left.snapTo(targetLeft)
                right.snapTo(targetRight)
            } else {
                animateIndicator(targetLeft, targetRight)
            }
        }
    }
    val chipPressed by remember { derivedStateOf(structuralEqualityPolicy()) { pressedIndexState.intValue >= 0 } }

    val onSelectState by rememberUpdatedState(onSelect)
    val onLongClickState by rememberUpdatedState(onItemLongClick)
    val bottomPaddingProvider: (() -> Dp)? = if (defaultWindowInsetsPadding) {
        val navigationBarBottom = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
        val captionBarBottom = with(density) { WindowInsets.captionBar.getBottom(this).toDp() }
        val animatedCaptionBarHeight = animateDpAsState(
            targetValue = captionBarBottom.coerceAtLeast(0.dp),
            animationSpec = tween(durationMillis = 300),
            label = "glassNavigationCaptionBarHeight",
        )
        remember(navigationBarBottom, animatedCaptionBarHeight) {
            {
                glassNavigationBottomPadding(maxOf(navigationBarBottom, animatedCaptionBarHeight.value))
            }
        }
    } else {
        null
    }
    val horizontalInsetsModifier = if (defaultWindowInsetsPadding) {
        val cutout = WindowInsets.displayCutout
        val navBars = WindowInsets.navigationBars
        val horizontalInsets = remember(cutout, navBars) {
            cutout.union(navBars).only(WindowInsetsSides.Horizontal)
        }
        Modifier.windowInsetsPadding(horizontalInsets)
    } else {
        Modifier
    }
    val wrappedTrailingAction: (@Composable () -> Unit)? = remember(trailingAction, interactionEnabled) {
        trailingAction?.let { action ->
            {
                Box(
                    modifier = Modifier
                        .then(if (interactionEnabled) Modifier else Modifier.clearAndSetSemantics { })
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, placeable.height) {
                                if (interactionEnabled) placeable.placeRelative(0, 0)
                            }
                        },
                ) { action() }
            }
        }
    }
    GlassNavigationBarLayout(
        modifier = Modifier
            .then(horizontalInsetsModifier)
            .then(modifier)
            .fillMaxWidth()
            .then(
                if (bottomPaddingProvider != null) {
                    Modifier.layout { measurable, constraints ->
                        val bottomPx = bottomPaddingProvider().roundToPx().coerceAtLeast(0)
                        val placeable = measurable.measure(constraints.offset(vertical = -bottomPx))
                        layout(
                            constraints.constrainWidth(placeable.width),
                            constraints.constrainHeight(placeable.height + bottomPx),
                        ) {
                            placeable.placeRelative(0, 0)
                        }
                    }
                } else {
                    Modifier
                },
            )
            .graphicsLayer {
                val show = showScale.value
                val visibility = ((show - GlassMotion.NAV_HIDE_SCALE) / (1f - GlassMotion.NAV_HIDE_SCALE))
                    .coerceIn(0f, 1f)
                scaleX = show
                scaleY = show
                this.alpha = visibility
                val blurPx = ((1f - visibility) * GlassMotion.NAV_HIDE_BLUR_DP).dp.toPx()
                renderEffect = if (blurPx > 0.5f) BlurEffect(blurPx, blurPx, TileMode.Decal) else null
            },
        trailingAction = wrappedTrailingAction,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = height)
                .glassPanel(
                    backdrop = backdrop,
                    shape = shape,
                    style = style,
                    alpha = alpha,
                    material = material,
                    stroke = stroke,
                    shadow = shadow,
                    shading = false,
                    fallback = if (backdrop == null || !isRuntimeShaderSupported()) {
                        Modifier.clip(shape).background(MiuixTheme.colorScheme.surfaceContainer)
                    } else {
                        null
                    },
                )
                .onSizeChanged { barWidthState.intValue = it.width }
                .then(
                    if (interactionEnabled) {
                        Modifier.pointerInput(items.size, contentStart, contentInset, overhang, layoutDirection) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val selectionWidth = size.width.toFloat()
                                if (selectionWidth <= contentStart + contentInset) return@awaitEachGesture
                                // Freeze hit regions until release; only the indicator previews selection.
                                val selectionSlotWidth = (selectionWidth - contentStart - contentInset) / items.size
                                fun logicalX(x: Float) = if (layoutDirection == LayoutDirection.Rtl) size.width - x else x
                                fun indexAt(x: Float): Int = ((x - contentStart) / selectionSlotWidth)
                                    .toInt()
                                    .coerceIn(0, items.lastIndex)

                                val minLeft = contentStart - overhang
                                val downX = logicalX(down.position.x)
                                var selectionX = downX
                                var current = indexAt(downX)
                                val downIndex = current
                                pressedIndexState.intValue = current
                                dragging.value = true
                                val pressedLeft = minLeft + current * selectionSlotWidth
                                animateIndicator(pressedLeft, pressedLeft + selectionSlotWidth + overhang * 2f)
                                var grabOffset = Float.NaN
                                var longPressPending = onLongClickState != null
                                var longPressHandled = false
                                var lastEventTime = down.uptimeMillis
                                var movement = Offset.Zero
                                try {
                                    while (true) {
                                        // Share the drag detector's pointer stream. A second detector could
                                        // take the release away from selection or restart it on a resize.
                                        val event = if (longPressPending) {
                                            val remaining = viewConfiguration.longPressTimeoutMillis - (lastEventTime - down.uptimeMillis)
                                            withTimeoutOrNull(remaining.coerceAtLeast(1L)) { awaitPointerEvent() }
                                        } else {
                                            awaitPointerEvent()
                                        }
                                        if (event == null) {
                                            longPressPending = false
                                            longPressHandled = onLongClickState?.invoke(downIndex) == true
                                            continue
                                        }
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (longPressHandled) {
                                            change.consume()
                                            if (!change.pressed) break
                                            continue
                                        }
                                        if (change.isConsumed) break
                                        if (!change.pressed) {
                                            if (change.changedToUp()) {
                                                val releaseDelta = change.position.x - change.previousPosition.x
                                                selectionX += if (layoutDirection == LayoutDirection.Rtl) -releaseDelta else releaseDelta
                                                onSelectState(indexAt(selectionX))
                                                change.consume()
                                            }
                                            break
                                        }
                                        val pointerMovement = change.position - change.previousPosition
                                        if (longPressPending) {
                                            lastEventTime = change.uptimeMillis
                                            movement += pointerMovement
                                            if (movement.getDistance() >= viewConfiguration.touchSlop ||
                                                change.isOutOfBounds(size, extendedTouchPadding) || event.changes.any { it.pressed && it.id != down.id }
                                            ) {
                                                longPressPending = false
                                            }
                                        }
                                        // The layout can still resize externally while a pointer is held.
                                        val width = size.width.toFloat()
                                        val chipW = ((width - contentStart - contentInset) / items.size)
                                            .coerceAtLeast(0f) + overhang * 2f
                                        // Overshoot the destinations slightly so the rendered edge squeezes.
                                        val travelStart = contentStart - contentInset
                                        val maxLeft = (width - chipW).coerceAtLeast(travelStart)
                                        val x = logicalX(change.position.x)
                                        // The two positions use the current local coordinates, so their
                                        // delta excludes movement caused by the capsule's placement.
                                        val delta = if (layoutDirection == LayoutDirection.Rtl) -pointerMovement.x else pointerMovement.x
                                        selectionX += delta
                                        if (grabOffset.isNaN()) {
                                            if (abs(selectionX - downX) < viewConfiguration.touchSlop) {
                                                pressedIndexState.intValue = indexAt(selectionX)
                                                continue
                                            }
                                            longPressPending = false
                                            // Preserve the press anchor, not the unfinished animation's lag.
                                            grabOffset = downX - pressedLeft
                                        }
                                        val chipLeft = (x - grabOffset).coerceIn(travelStart, maxLeft)
                                        val next = indexAt(selectionX)
                                        val target = navigationDragTarget(chipLeft, chipW, travelStart, width, delta, next != current)
                                        animateIndicator(target.left, target.right, target.leftSpring, target.rightSpring)
                                        current = next
                                        pressedIndexState.intValue = next
                                        change.consume()
                                    }
                                } finally {
                                    pressedIndexState.intValue = -1
                                    dragging.value = false
                                    settleGeneration++
                                }
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            GlassNavigationIndicator(
                pressed = chipPressed,
                height = height - GlassNavigationBarDefaults.IndicatorPaddingVertical * 2,
                color = indicatorColor,
                pressedColor = indicatorPressedColor,
                modifier = Modifier
                    .matchParentSize()
                    .padding(vertical = GlassNavigationBarDefaults.IndicatorPaddingVertical)
                    .layout { measurable, constraints ->
                        // Clamp rendered edges every frame; let the underlying springs rebound.
                        val bounds = if (right.value <= left.value && constraints.maxWidth > contentStart + contentInset) {
                            val slotWidth = ((constraints.maxWidth - contentStart - contentInset) / items.size).coerceAtLeast(0f)
                            val targetLeft = contentStart - overhang + index * slotWidth
                            val targetRight = contentStart + overhang + (index + 1) * slotWidth
                            navigationIndicatorBounds(
                                targetLeft,
                                targetRight,
                                constraints.maxWidth.toFloat(),
                                contentStart - overhang,
                                contentInset - overhang,
                            )
                        } else {
                            navigationIndicatorBounds(
                                left.value,
                                right.value,
                                constraints.maxWidth.toFloat(),
                                contentStart - overhang,
                                contentInset - overhang,
                            )
                        }
                        val start = bounds.x.fastRoundToInt()
                        val width = (bounds.y.fastRoundToInt() - start).coerceAtLeast(0)
                        val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                        layout(constraints.maxWidth, placeable.height) {
                            placeable.placeRelative(IntOffset(start, 0))
                        }
                    },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .padding(horizontal = GlassNavigationBarDefaults.ContentPaddingHorizontal),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val pressedIndexProvider = remember { { pressedIndexState.intValue } }
                items.forEachIndexed { position, item ->
                    // Updates to iconContent (e.g. an animation token) must not replace its AndroidView.
                    key(item.icon, item.label, item.contentDescription) {
                        GlassNavigationBarItemContent(
                            item = item,
                            position = position,
                            selected = position == index,
                            pressedIndexProvider = pressedIndexProvider,
                            selectedColor = selectedColor,
                            unselectedColor = unselectedColor,
                            labelSize = labelSize,
                            height = height,
                            interactionEnabled = interactionEnabled,
                            onSelect = onSelectState,
                            onItemLongClick = onItemLongClick,
                            iconGeneration = iconGeneration,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.GlassNavigationBarItemContent(
    item: GlassNavigationItem,
    position: Int,
    selected: Boolean,
    pressedIndexProvider: () -> Int,
    selectedColor: Color,
    unselectedColor: Color,
    labelSize: TextUnit,
    height: Dp,
    interactionEnabled: Boolean,
    onSelect: (Int) -> Unit,
    onItemLongClick: ((Int) -> Boolean)?,
    iconGeneration: Any?,
) {
    val tintState = animateColorAsState(
        targetValue = if (selected) selectedColor else unselectedColor,
        animationSpec = GlassMotion.navContent(),
        label = "glassNavigationTint",
    )
    val tintProducer = remember { ColorProducer { tintState.value } }
    val isPressed by remember(position, pressedIndexProvider) {
        derivedStateOf(structuralEqualityPolicy()) { pressedIndexProvider() == position }
    }
    val pressAlpha = animateFloatAsState(
        targetValue = if (isPressed) GlassNavigationBarDefaults.PressedAlpha else 1f,
        animationSpec = GlassMotion.navContentFloat(),
        label = "glassNavigationPress",
    )
    Box(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = height)
            .graphicsLayer { this.alpha = pressAlpha.value }
            .padding(
                horizontal = GlassNavigationBarDefaults.IndicatorOverhang,
                vertical = GlassNavigationBarDefaults.ContentPaddingVertical,
            )
            .then(
                if (interactionEnabled) {
                    Modifier
                        .semantics(mergeDescendants = true) {
                            this.role = Role.Tab
                            this.selected = selected
                            (item.contentDescription ?: item.label)?.let { this.contentDescription = it }
                            onClick {
                                onSelect(position)
                                true
                            }
                            if (onItemLongClick != null) onLongClick { onItemLongClick(position) }
                        }
                        .onKeyEvent { event ->
                            val activationKey = event.key == Key.Enter || event.key == Key.NumPadEnter || event.key == Key.Spacebar
                            if (activationKey) {
                                if (event.type == KeyEventType.KeyUp) onSelect(position)
                                true
                            } else {
                                false
                            }
                        }
                        .focusable()
                } else {
                    Modifier.clearAndSetSemantics { }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(GlassNavigationBarDefaults.LabelSpacing),
        ) {
            BadgedBox(badge = { item.badge?.invoke() }) {
                if (item.iconContent != null) {
                    item.iconContent.invoke(tintState.value)
                } else if (item.icon != null) {
                    // Recreate the vector draw cache and tint layer after resume.
                    key(iconGeneration) {
                        Icon(
                            painter = rememberVectorPainter(item.icon),
                            tint = tintProducer,
                            contentDescription = null,
                            modifier = Modifier.size(GlassNavigationBarDefaults.IconSize),
                        )
                    }
                }
            }
            if (item.label != null) {
                val baseLabelStyle = MiuixTheme.textStyles.footnote2
                val labelTextStyle = remember(baseLabelStyle, labelSize) { baseLabelStyle.copy(fontSize = labelSize) }
                Text(
                    text = item.label,
                    color = tintProducer,
                    style = labelTextStyle,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
