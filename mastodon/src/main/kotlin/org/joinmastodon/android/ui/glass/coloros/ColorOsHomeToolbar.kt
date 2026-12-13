package org.joinmastodon.android.ui.glass.coloros

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.joinmastodon.android.R
import org.joinmastodon.android.ui.compose.navigation.HomeToolbarResourceIcon
import org.joinmastodon.android.ui.compose.navigation.HomeToolbarMenuPage
import org.joinmastodon.android.ui.compose.navigation.HomeToolbarTimeline
import org.joinmastodon.android.ui.compose.ui.isInDarkTheme
import org.joinmastodon.android.ui.glass.coloros.blur.Backdrop
import org.joinmastodon.android.ui.glass.coloros.blur.TopAppBarGlow
import org.joinmastodon.android.ui.glass.coloros.blur.TopAppBarGlowDefaults
import org.joinmastodon.android.ui.glass.coloros.shader.ProvideColorOsShaderCache
import top.yukonga.miuix.kmp.basic.DropdownEntry

private val toolbarHeight = 52.dp
private val toolbarEdge = 16.dp
private val toolbarActionGap = 10.dp
private val toolbarGroupGap = 4.dp
private val actionIconSize = 24.dp
private val leadingPadding = 12.dp
private val leadingIconGap = 6.dp
private val leadingChevronGap = 4.dp
private val leadingChevronSize = 12.dp

@Composable
internal fun ColorOsHomeToolbar(
    source: Backdrop?, scrollPx: Float, insetPx: Int,
    timeline: HomeToolbarTimeline?, newPosts: Boolean, moreBadged: Boolean,
    active: HomeToolbarMenuPage, timelines: List<DropdownEntry>, composeActions: List<DropdownEntry>, moreActions: List<DropdownEntry>,
    onMenu: (HomeToolbarMenuPage) -> Unit, onNewPosts: () -> Unit, onDismiss: () -> Unit,
    onAnchor: (Int, LayoutCoordinates) -> Unit, backHandle: ColorOsMenuBackHandle,
) = ProvideColorOsShaderCache {
    val dark = isInDarkTheme()
    val colors = colorOsColors(dark)
    val density = LocalDensity.current
    val topInset = with(density) { insetPx.toDp() }
    val actionsTop = topInset + (toolbarHeight - ColorOsIconButtonSize) / 2
    val title = if (newPosts) stringResource(R.string.see_new_posts) else timeline?.title.orEmpty()
    val titleStyle = TextStyle(color = colors.label, fontSize = with(density) { 14.dp.toSp() }, fontWeight = FontWeight.Medium)
    val more = stringResource(R.string.more_options)
    val compose = stringResource(R.string.new_post)
    var timelineBounds by remember { mutableStateOf(Rect.Zero) }
    var composeBounds by remember { mutableStateOf(Rect.Zero) }
    var moreBounds by remember { mutableStateOf(Rect.Zero) }
    // Like AppPage's popup provider, sample the page recording, not the popup or its chrome.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val measurer = rememberTextMeasurer()
        val titleWidth = remember(title, titleStyle, measurer) { measurer.measure(title, style = titleStyle, maxLines = 1, softWrap = false).size.width }
        val leftWidth = with(density) {
            // Round each fixed slot the same way as Row and padding do, at any density.
            val trailingWidth = 2 * ColorOsIconButtonSize.roundToPx() + toolbarActionGap.roundToPx()
            val max = constraints.maxWidth - 2 * toolbarEdge.roundToPx() - trailingWidth - toolbarGroupGap.roundToPx()
            val fixedWidth = 2 * leadingPadding.roundToPx() + actionIconSize.roundToPx() + leadingIconGap.roundToPx() +
                if (newPosts) 0 else leadingChevronGap.roundToPx() + leadingChevronSize.roundToPx()
            (titleWidth + fixedWidth).coerceAtLeast(60.dp.roundToPx()).coerceAtMost(max.coerceAtLeast(1)).toDp()
        }
        // Keep the 24dp glow tail out of the native list's measured toolbar clearance.
        Box(Modifier.fillMaxWidth().height(topInset + toolbarHeight + TopAppBarGlowDefaults.ExtraHeight)) {
            if (source != null) TopAppBarGlow(source, scrollPx, dark, colors.page, enabled = true)
            ColorOsIconButton(
                onClick = { if (newPosts) onNewPosts() else onMenu(HomeToolbarMenuPage.TIMELINES) }, isDark = dark,
                modifier = Modifier.align(Alignment.TopStart).padding(start = toolbarEdge, top = actionsTop)
                    .testTag("home-liquid-leading").onGloballyPositioned { timelineBounds = it.boundsInWindow(); onAnchor(0, it) },
                inPlace = true, width = leftWidth, enabled = newPosts || timelines.any { it.items.isNotEmpty() },
            ) { tint ->
                Row(Modifier.padding(horizontal = leadingPadding), verticalAlignment = Alignment.CenterVertically) {
                    val leadIcon = if (newPosts) R.drawable.ic_fluent_arrow_up_16_filled else timeline?.iconRes ?: R.drawable.ic_fluent_home_24_regular
                    HomeToolbarResourceIcon(leadIcon, actionIconSize, tint, fitCenter = true)
                    Spacer(Modifier.width(leadingIconGap))
                    BasicText(title, Modifier.weight(1f, fill = false).testTag("home-liquid-leading-title"), style = titleStyle.copy(color = tint),
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    if (!newPosts) {
                        Spacer(Modifier.width(leadingChevronGap))
                        HomeToolbarResourceIcon(R.drawable.ic_fluent_chevron_down_16_filled, leadingChevronSize, tint, fitCenter = true)
                    }
                }
            }
            Row(Modifier.align(Alignment.TopEnd).padding(top = actionsTop, end = toolbarEdge)) {
                ColorOsIconButton(onClick = { onMenu(HomeToolbarMenuPage.COMPOSE) }, isDark = dark, inPlace = true,
                    modifier = Modifier.semantics { contentDescription = compose }.onGloballyPositioned { composeBounds = it.boundsInWindow(); onAnchor(2, it) },
                    enabled = composeActions.any { it.items.isNotEmpty() }) { tint ->
                    HomeToolbarResourceIcon(R.drawable.ic_fluent_edit_24_regular, actionIconSize, tint, fitCenter = true)
                }
                Spacer(Modifier.width(toolbarActionGap))
                ColorOsIconButton(onClick = { onMenu(HomeToolbarMenuPage.ROOT) }, isDark = dark, inPlace = true,
                    modifier = Modifier.semantics { contentDescription = more }.onGloballyPositioned { moreBounds = it.boundsInWindow(); onAnchor(1, it) },
                    enabled = moreActions.any { it.items.isNotEmpty() }) { tint ->
                    Box {
                        HomeToolbarResourceIcon(R.drawable.ic_fluent_more_vertical_24_regular, actionIconSize, tint, fitCenter = true)
                        if (moreBadged) Box(Modifier.align(Alignment.TopEnd).size(6.dp).background(colors.red, CircleShape))
                    }
                }
            }
        }
        // Stable slots let the previous surface finish leaving while a different anchor opens.
        ColorOsMenu(active == HomeToolbarMenuPage.TIMELINES, onDismiss, timelineBounds, source, timelines, handleBack = false, backHandle = backHandle)
        ColorOsMenu(active == HomeToolbarMenuPage.COMPOSE, onDismiss, composeBounds, source, composeActions, handleBack = false, backHandle = backHandle)
        ColorOsMenu(active == HomeToolbarMenuPage.ROOT, onDismiss, moreBounds, source, moreActions, handleBack = false, backHandle = backHandle)
    }
}
