// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Adapted from COUI FloatingNavigationBar / FloatingNavigationBarItem (2a6ac5478295).
package org.joinmastodon.android.ui.glass.coloros

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangedIgnoreConsumed
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import org.joinmastodon.android.ui.glass.coloros.blur.Backdrop
import org.joinmastodon.android.ui.glass.coloros.effect.modifierHasMaterialLighting
import org.joinmastodon.android.ui.glass.coloros.effect.rememberBottomBarSpotLight

internal val ColorOsNavigationHeight = 56.dp
internal val ColorOsNavigationItemHeight = 48.dp
internal val ColorOsNavigationOuterPadding = 16.dp
internal val ColorOsNavigationItemMax = 70.dp
internal val ColorOsNavigationIconSize = 24.dp
private val itemSpacing = 8.dp
private val innerPadding = 12.dp
private val capsuleRadius = 72.dp // COUIRoundCorner.Full; clamped by the actual surface height.

internal data class ColorOsNavigationItem(
    val label: String,
    val icon: @Composable (Color) -> Unit,
    val badge: (@Composable () -> Unit)? = null,
)

internal fun colorOsNavItemWidth(count: Int, maxWidth: Int, maxItem: Int, padding: Int, spacing: Int): Int {
    if (count <= 0) return 0
    return ((maxWidth - padding * 2 - (count - 1) * spacing) / count).coerceIn(0, maxItem)
}

private class NavigationGeometry {
    var width = 0
    var itemWidth = 0
    var itemHeight = 0
    var itemTop = 0
    var padding = 0
    var gap = 0
    var rtl = false
    var count = 0
    fun itemAt(p: Offset): Int {
        if (itemWidth <= 0 || p.x < 0 || p.x > width || p.y < itemTop || p.y > itemTop + itemHeight) return -1
        val x = if (rtl) width - p.x else p.x
        val slot = itemWidth + gap
        return (0 until count).firstOrNull { x >= padding + it * slot && x <= padding + it * slot + itemWidth } ?: -1
    }
}

@Composable
internal fun ColorOsFloatingNavigation(
    items: List<ColorOsNavigationItem>, selectedIndex: Int, onSelect: (Int) -> Unit,
    backdrop: Backdrop?, isDark: Boolean, modifier: Modifier = Modifier, bottomInset: Dp = 0.dp,
    onItemLongClick: ((Int) -> Boolean)? = null,
) {
    val colors = colorOsColors(isDark)
    val light = rememberBottomBarSpotLight()
    val geometry = remember { NavigationGeometry() }
    var slide by remember { mutableIntStateOf(-1) }
    val currentSelect by rememberUpdatedState(onSelect)
    val currentSelected by rememberUpdatedState(selectedIndex)
    val currentLongClick by rememberUpdatedState(onItemLongClick)
    val scope = rememberCoroutineScope()
    Box(modifier.fillMaxWidth().padding(start = ColorOsNavigationOuterPadding, end = ColorOsNavigationOuterPadding,
        top = ColorOsNavigationOuterPadding, bottom = ColorOsNavigationOuterPadding + bottomInset), contentAlignment = Alignment.Center) {
        Layout(
            modifier = Modifier.selectableGroup().couiTouchMotion(interactionSource = null)
                .colorOsFloatingShadow(capsuleRadius)
                .pointerInput(geometry, light) {
                    val spotlight = modifierHasMaterialLighting(true)
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (spotlight) scope.launch { light.glow(down.position) }
                        val started = geometry.itemAt(down.position)
                        var drag = -1
                        var end = -1
                        var handledLongPress = false
                        var cancelled = false
                        var longPress: Job? = null
                        if (started >= 0 && currentLongClick != null) longPress = scope.launch {
                            delay(viewConfiguration.longPressTimeoutMillis)
                            handledLongPress = currentLongClick?.invoke(started) == true
                        }
                        try {
                            while (true) {
                                val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id } ?: break
                                if (handledLongPress) break
                                if (change.isConsumed && change.positionChangedIgnoreConsumed()) {
                                    cancelled = true
                                    break
                                }
                                if (!change.pressed) {
                                    end = geometry.itemAt(change.position)
                                    change.consume()
                                    break
                                }
                                if (change.positionChangedIgnoreConsumed()) {
                                    if (spotlight) scope.launch { light.follow(change.position) }
                                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) longPress?.cancel()
                                    val next = geometry.itemAt(change.position)
                                    if (next >= 0 && next != (if (slide >= 0) slide else currentSelected)) {
                                        slide = next
                                        drag = next
                                    }
                                }
                            }
                            val target = if (drag >= 0) drag else end.takeIf { it == started && !cancelled } ?: -1
                            if (!handledLongPress && target >= 0) currentSelect(target)
                        } finally {
                            longPress?.cancel()
                            if (spotlight) scope.launch { light.extinguish() }
                            slide = -1
                        }
                    }
                },
            content = {
                Box(Modifier.colorOsFloatingMaterial(backdrop, isDark, capsuleRadius, light))
                val textSize = with(LocalDensity.current) { 10.dp.toSp() }
                items.forEachIndexed { index, item ->
                    val selected = (if (slide >= 0) slide else selectedIndex) == index
                    val tint = if (selected) colors.label else colors.labelVariant
                    val interaction = remember { MutableInteractionSource() }
                    val hover by interaction.collectIsHoveredAsState()
                    val focus by interaction.collectIsFocusedAsState()
                    Box(Modifier.drawBehind {
                        if (hover || focus) {
                            val extra = 8.dp.toPx()
                            drawRoundRect(colors.hover, Offset(-extra, 0f), Size(size.width + 2 * extra, size.height), CornerRadius(size.height / 2))
                        }
                    }.hoverable(interaction).onKeyEvent { event ->
                        if (event.type == KeyEventType.KeyUp && (event.key == Key.Enter || event.key == Key.Spacebar || event.key == Key.NumPadEnter)) {
                            currentSelect(index)
                            true
                        } else false
                    }.focusable(interactionSource = interaction).semantics(mergeDescendants = true) {
                        role = Role.Tab
                        contentDescription = item.label
                        this.selected = selected
                        if (!selected) onClick { currentSelect(index); true }
                        if (onItemLongClick != null) onLongClick { currentLongClick?.invoke(index) == true }
                    }) {
                        Box(Modifier.align(Alignment.TopCenter).padding(top = 4.dp).size(ColorOsNavigationIconSize), contentAlignment = Alignment.Center) {
                            item.icon(tint)
                            item.badge?.let { badge -> Box(Modifier.align(Alignment.TopEnd)) { badge() } }
                        }
                        BasicText(item.label, Modifier.align(Alignment.TopCenter).padding(top = (30f + 10f * (2163f - 1900f) / 2048f).dp),
                            style = TextStyle(color = tint, fontSize = textSize, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                                lineHeight = 1.1719f.em, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Proportional, LineHeightStyle.Trim.None)),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            },
        ) { measurables, constraints ->
            val maximum = ColorOsNavigationItemMax.roundToPx()
            val padding = innerPadding.roundToPx()
            val gap = itemSpacing.roundToPx()
            val count = measurables.size - 1
            val width = colorOsNavItemWidth(count, constraints.maxWidth, maximum, padding, gap)
            val capsuleWidth = (width * count + padding * 2 + (count - 1).coerceAtLeast(0) * gap).coerceAtMost(constraints.maxWidth)
            val height = ColorOsNavigationHeight.roundToPx().coerceAtMost(constraints.maxHeight)
            val itemHeight = ColorOsNavigationItemHeight.roundToPx().coerceAtMost(height)
            val top = (height - itemHeight) / 2
            val panel = measurables[0].measure(Constraints.fixed(capsuleWidth, height))
            val children = measurables.drop(1).map { it.measure(Constraints.fixed(width, itemHeight)) }
            geometry.width = capsuleWidth
            geometry.itemWidth = width
            geometry.itemHeight = itemHeight
            geometry.itemTop = top
            geometry.padding = padding
            geometry.gap = gap
            geometry.count = count
            geometry.rtl = layoutDirection == LayoutDirection.Rtl
            layout(capsuleWidth, height) {
                panel.place(0, 0)
                children.forEachIndexed { index, child -> child.placeRelative(padding + index * (width + gap), top) }
            }
        }
    }
}
