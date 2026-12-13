// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Adapted from COUI Dropdown and ListPopupColumn (2a6ac5478295); uses the app's actions and icons.
package org.joinmastodon.android.ui.glass.coloros

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.joinmastodon.android.ui.glass.coloros.shape.addSquircleRect
import org.joinmastodon.android.ui.glass.coloros.shape.isSquircleEnabled
import kotlin.math.pow
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.theme.LocalContentColor
import kotlin.math.abs

private val maskPress = popupSpring(.30f, 0f)
private val maskTravel = popupSpring(.15f, 0f)
private val maskInset = 8.dp
private val maskCorner = 28.dp

private class PopupRow(val item: DropdownItem, val enabled: Boolean, val header: Boolean = false) {
    var coordinates: LayoutCoordinates? = null
    var singleLine = item.summary == null
    val parent get() = !header && !item.children.isNullOrEmpty()
}

private class RowFrame(val bounds: Rect, val singleLine: Boolean)

private class MaskFrame(val bounds: Rect, val radius: Float, val weight: Float)

private fun popupMaskColor(end: androidx.compose.ui.graphics.Color, progress: Float): androidx.compose.ui.graphics.Color {
    val fraction = progress.coerceIn(0f, 1f)
    fun channel(value: Float) = (fraction * value.pow(2.2f)).pow(1f / 2.2f)
    return androidx.compose.ui.graphics.Color(channel(end.red), channel(end.green), channel(end.blue), fraction * end.alpha)
}

private class ListMask {
    val alpha = Animatable(0f)
    val travel = Animatable(1f)
    var from by mutableStateOf<MaskFrame?>(null)
    var to by mutableStateOf<MaskFrame?>(null)
    var target: PopupRow? = null
    var travelJob: Job? = null
    var alphaJob: Job? = null

    fun current(): MaskFrame? {
        val to = to ?: return null
        val from = from ?: return to
        val start = from.bounds
        val end = to.bounds
        val p = travel.value.coerceIn(0f, 1f)
        return MaskFrame(Rect(lerp(start.left, end.left, p), lerp(start.top, end.top, p),
            lerp(start.right, end.right, p), lerp(start.bottom, end.bottom, p)), lerp(from.radius, to.radius, p), lerp(from.weight, to.weight, p))
    }
}

/** One movable COUI mask per list. A short list drag chooses a row; a tall list drag scrolls. */
@Composable
internal fun ColorOsMenuRows(
    groups: List<DropdownEntry>, colors: ColorOsColors, modifier: Modifier = Modifier,
    inputEnabled: Boolean, canChoose: () -> Boolean, onExpand: (DropdownItem) -> Unit,
    onSelected: (DropdownItem) -> Unit, onRow: ((DropdownItem, LayoutCoordinates) -> Unit)? = null,
    header: DropdownItem? = null, onHeader: () -> Unit = {},
) {
    val rows = remember(groups) { groups.map { group -> group.items.map { PopupRow(it, group.enabled && it.enabled) } } }
    val headerRow = remember(header) { header?.let { PopupRow(it, it.enabled, true) } }
    val allRows = remember(rows, headerRow) { listOfNotNull(headerRow) + rows.flatten() }
    val minimumWidth = if (allRows.any { it.parent }) 196.dp else 168.dp
    val scopedMask = remember { ListMask() }
    val squircleEnabled = isSquircleEnabled()
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val haptics = LocalHapticFeedback.current
    val choose by rememberUpdatedState<(PopupRow) -> Unit> { row ->
        if (row.enabled && canChoose()) when {
            row.header -> onHeader()
            row.parent -> onExpand(row.item)
            else -> onSelected(row.item)
        }
    }
    val ready by rememberUpdatedState(canChoose)
    val viewport = remember { arrayOfNulls<LayoutCoordinates>(1) }
    fun rowFrame(row: PopupRow): RowFrame? {
        val host = viewport[0]?.takeIf { it.isAttached } ?: return null
        val child = row.coordinates?.takeIf { it.isAttached } ?: return null
        val p = host.localPositionOf(child, Offset.Zero)
        return RowFrame(Rect(p, Size(child.size.width.toFloat(), child.size.height.toFloat())), row.singleLine)
    }
    fun locate(p: Offset): PopupRow? = allRows.firstOrNull { row -> rowFrame(row)?.bounds?.contains(p) == true }
    fun attach(row: PopupRow, radius: Float, inset: Float) {
        if (scopedMask.target === row) return
        val rowFrame = rowFrame(row) ?: return
        val bounds = rowFrame.bounds
        val to = MaskFrame(Rect(bounds.left + inset, bounds.top, bounds.right - inset, bounds.bottom),
            if (rowFrame.singleLine) bounds.height / 2f else radius, if (rowFrame.singleLine) 1f else 3f)
        val from = scopedMask.current()
        scopedMask.target = row
        scopedMask.travelJob?.cancel()
        scopedMask.alphaJob?.cancel()
        scopedMask.travelJob = scope.launch {
            scopedMask.travel.snapTo(if (from == null || scopedMask.alpha.value <= 0f) 1f else 0f)
            scopedMask.from = from
            scopedMask.to = to
            if (scopedMask.travel.value < 1f) scopedMask.travel.animateTo(1f, maskTravel)
        }
        scopedMask.alphaJob = scope.launch { scopedMask.alpha.animateTo(1f, maskPress) }
    }
    fun release(flash: Boolean) {
        scopedMask.target = null
        scopedMask.alphaJob?.cancel()
        scopedMask.alphaJob = scope.launch {
            if (flash && scopedMask.alpha.value < .7f) scopedMask.alpha.animateTo(.7f, maskPress)
            scopedMask.alpha.animateTo(0f, maskPress)
            if (scopedMask.target == null) { scopedMask.from = null; scopedMask.to = null }
        }
    }
    LaunchedEffect(inputEnabled) { if (!inputEnabled) release(false) }
    val reserveIconSlot = allRows.any { it.item.icon != null }
    Column(
        modifier.widthIn(min = minimumWidth, max = 256.dp).width(IntrinsicSize.Max)
            .onGloballyPositioned { viewport[0] = it }
            .then(if (inputEnabled) Modifier.pointerInput(allRows) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (!ready()) {
                        // The outside scrim still blocks the host while the panel is invisible.
                        down.consume()
                        return@awaitEachGesture
                    }
                    val downRow = locate(down.position)
                    var target = downRow?.takeIf { it.enabled }
                    val canSlide = !scroll.canScrollForward && !scroll.canScrollBackward
                    var longPress: Job? = null
                    var expanded = false
                    fun hold(row: PopupRow?) {
                        longPress?.cancel()
                        if (row?.parent == true) longPress = scope.launch {
                            delay(650)
                            if (ready()) {
                                expanded = true
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                choose(row)
                            }
                        }
                    }
                    val radius = maskCorner.toPx()
                    val inset = maskInset.toPx()
                    target?.let { attach(it, radius, inset) }
                    hold(target)
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (event.changes.size > 1 || expanded || !ready()) break
                            if (change.changedToUpIgnoreConsumed()) {
                                val up = locate(change.position)
                                val chosen = if (canSlide) target?.takeIf { it === up } else target?.takeIf { it === downRow && it === up }
                                change.consume()
                                release(chosen != null)
                                if (chosen != null) choose(chosen)
                                return@awaitEachGesture
                            }
                            if (!canSlide && abs(change.position.y - down.position.y) > viewConfiguration.touchSlop) break
                            if (canSlide) {
                                val next = locate(change.position)?.takeIf { it.enabled }
                                if (next !== target) {
                                    target = next
                                    if (next != null) {
                                        attach(next, radius, inset)
                                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    } else release(false)
                                    hold(next)
                                }
                            }
                        }
                        release(false)
                    } finally { longPress?.cancel() }
                }
            } else Modifier)
            .drawWithCache {
                val path = Path()
                onDrawWithContent {
                    drawContent()
                    val frame = scopedMask.current() ?: return@onDrawWithContent
                    val tint = popupMaskColor(colors.hover, scopedMask.alpha.value)
                    if (frame.bounds.isEmpty || tint.alpha == 0f) return@onDrawWithContent
                    path.rewind()
                    path.addSquircleRect(frame.bounds, frame.radius, frame.weight, squircleEnabled)
                    drawPath(path, tint)
                }
            }
            .verticalScroll(scroll, enabled = inputEnabled).padding(vertical = 8.dp),
    ) {
        headerRow?.let { row ->
            ColorOsMenuRow(row, colors, inputEnabled, reserveIconSlot, { choose(row) }, { row.coordinates = it })
            ColorOsMenuDivider(colors)
        }
        rows.forEachIndexed { index, group ->
            group.forEach { row ->
                ColorOsMenuRow(row, colors, inputEnabled, reserveIconSlot, { choose(row) }, {
                    row.coordinates = it
                    onRow?.invoke(row.item, it)
                })
            }
            if (index < rows.lastIndex) ColorOsMenuDivider(colors)
        }
    }
}

@Composable
private fun ColorOsMenuRow(row: PopupRow, colors: ColorOsColors, inputEnabled: Boolean, reserveIcon: Boolean,
    click: () -> Unit, coordinates: (LayoutCoordinates) -> Unit,
) {
    val item = row.item
    val enabled = inputEnabled && row.enabled
    val labelColor = if (row.enabled) colors.label else colors.disabled
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp).onGloballyPositioned(coordinates)
            .onKeyEvent {
                if (enabled && it.type == KeyEventType.KeyUp && (it.key == Key.Enter || it.key == Key.NumPadEnter || it.key == Key.Spacebar)) {
                    click(); true
                } else false
            }.focusable(enabled)
            .semantics(mergeDescendants = true) {
                role = if (row.parent || row.header) Role.Button else Role.RadioButton
                selected = item.selected
                if (!inputEnabled) hideFromAccessibility()
                if (enabled) onClick { click(); true } else disabled()
            }.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides labelColor) {
            if (item.icon != null) Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { item.icon?.invoke(Modifier.size(20.dp)) }
            else if (reserveIcon) Spacer(Modifier.size(20.dp))
        }
        if (item.icon != null || reserveIcon) Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            BasicText(item.text, style = TextStyle(color = labelColor, fontSize = 15.sp,
                fontWeight = if (row.header) FontWeight.Medium else FontWeight.Normal),
                maxLines = if (item.summary == null) 3 else 2, overflow = TextOverflow.Ellipsis,
                onTextLayout = { row.singleLine = it.lineCount == 1 && item.summary == null })
            item.summary?.let { BasicText(it, style = TextStyle(color = colors.secondary, fontSize = 12.sp), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        if (row.parent || row.header || item.selected) {
            Spacer(Modifier.width(8.dp))
            Canvas(Modifier.size(24.dp)) {
                val stroke = 1.6.dp.toPx()
                val w = size.width
                val h = size.height
                if (row.parent || row.header) {
                    val forward = (layoutDirection == LayoutDirection.Ltr) != row.header
                    val end = if (forward) .61f else .39f
                    val start = 1f - end
                    val tint = if (row.header) colors.label else colors.disabled
                    drawLine(tint, Offset(w * start, h * .33f), Offset(w * end, h * .5f), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(tint, Offset(w * end, h * .5f), Offset(w * start, h * .67f), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                } else {
                    drawLine(labelColor, Offset(w * .24f, h * .50f), Offset(w * .44f, h * .69f), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                    drawLine(labelColor, Offset(w * .44f, h * .69f), Offset(w * .78f, h * .33f), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
        }
    }
}

@Composable
private fun ColorOsMenuDivider(colors: ColorOsColors) {
    Canvas(Modifier.fillMaxWidth().height(12.dp)) {
        val inset = 20.dp.toPx()
        if (size.width > 2 * inset) drawLine(colors.divider, Offset(inset, center.y), Offset(size.width - inset, center.y), .5.dp.toPx())
    }
}
