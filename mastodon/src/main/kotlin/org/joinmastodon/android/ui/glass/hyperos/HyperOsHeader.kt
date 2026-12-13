// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Adapted from miuix GlassTopAppBar.kt (d15a2e270566) for ABDL's fixed-height native toolbar.
package org.joinmastodon.android.ui.glass.hyperos

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.joinmastodon.android.ui.glass.hyperos.blur.Backdrop
import org.joinmastodon.android.ui.glass.hyperos.blur.LayerBackdrop
import org.joinmastodon.android.ui.glass.hyperos.blur.ProgressiveBlur
import org.joinmastodon.android.ui.glass.hyperos.blur.layerBackdrop
import org.joinmastodon.android.ui.glass.hyperos.blur.progressiveTextureBlur
import org.joinmastodon.android.ui.glass.hyperos.blur.rememberLayerBackdrop
import org.joinmastodon.android.ui.glass.hyperos.glass.GlassIconButtonDefaults
import org.joinmastodon.android.ui.glass.hyperos.glass.GlassMotion
import org.joinmastodon.android.ui.glass.hyperos.glass.internal.GlassHeaderContext
import org.joinmastodon.android.ui.glass.hyperos.glass.internal.LocalGlassHeaderContext
import org.joinmastodon.android.ui.glass.hyperos.material.GlassDefaults
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShadows
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShape
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val HyperOsHeaderHeight = 52.dp
internal val HyperOsHeaderButtonSize = 44.dp
internal val HyperOsHeaderEdge = 12.dp
internal val HyperOsActionSpacing = 8.dp

/** Record only the header band and actions here. The scene beneath them is one native display list. */
@Composable
internal fun BoxScope.HyperOsHeader(
    backdrop: Backdrop?,
    contentScrolled: Boolean,
    topInset: Dp,
    controls: @Composable BoxScope.() -> Unit,
    popups: @Composable BoxScope.(Backdrop?) -> Unit,
) {
    val transition = updateTransition(contentScrolled, label = "glassTopBarFloat")
    val mask = transition.animateFloat(
        transitionSpec = { tween(100, easing = LinearEasing) }, label = "glassTopBarMask",
    ) { if (it) 1f else 0f }
    val material = transition.animateFloat(
        transitionSpec = { GlassMotion.topBarButtonFloat() }, label = "glassTopBarMaterial",
    ) { if (it) 1f else 0f }
    val keepMaterial by remember(contentScrolled, material) {
        derivedStateOf(structuralEqualityPolicy()) { contentScrolled || material.value > 0f }
    }
    val bandActive by remember(mask) { derivedStateOf(structuralEqualityPolicy()) { mask.value > 0.001f } }
    val surface = MiuixTheme.colorScheme.surface
    val scrim = remember(surface) {
        Brush.verticalGradient(
            0f to surface.copy(alpha = 0.56f),
            0.25f to surface.copy(alpha = 0.48f),
            0.5f to surface.copy(alpha = 0.34f),
            0.75f to surface.copy(alpha = 0.16f),
            0.9f to surface.copy(alpha = 0.05f),
            1f to Color.Transparent,
        )
    }
    val gradient = remember { ProgressiveBlur.Top.copy(curve = 0.6f) }
    var bandCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val buttonBackdrop = if (backdrop != null) rememberLayerBackdrop(onDrawUnderlay = {
        with(backdrop) { drawBackdrop(this@rememberLayerBackdrop, bandCoordinates?.takeIf { it.isAttached }) }
    }) else null
    val headerBackdrop = if (backdrop != null) rememberLayerBackdrop() else null
    val scene = remember(backdrop, headerBackdrop) {
        if (backdrop != null && headerBackdrop != null) HeaderScene(backdrop, headerBackdrop) else backdrop
    }
    val style = GlassDefaults.Style
    val buttonMaterial = GlassIconButtonDefaults.buttonMaterial()
    val fill = GlassIconButtonDefaults.buttonFill()
    val stroke = GlassIconButtonDefaults.buttonStroke()
    val shape = remember { GlassShape(HyperOsHeaderButtonSize / 2) }
    val header = remember(backdrop, buttonBackdrop, buttonMaterial, contentScrolled, keepMaterial, fill, stroke, material) {
        GlassHeaderContext(
            backdrop = backdrop,
            buttonBackdrop = buttonBackdrop ?: backdrop,
            material = buttonMaterial,
            underlayMaterial = null,
            buttonUnderlayMaterial = null,
            floating = contentScrolled,
            alpha = 1f,
            materialProgress = material,
            keepMaterial = keepMaterial,
            style = style,
            size = HyperOsHeaderButtonSize,
            shape = shape,
            fill = fill,
            stroke = stroke,
            shadow = GlassShadows.Regular,
            onButtonBackdropConsumerChange = null,
        )
    }
    Box(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(topInset + HyperOsHeaderHeight + 10.dp)
            .then(if (headerBackdrop != null) Modifier.layerBackdrop(headerBackdrop) else Modifier),
    ) {
        Box(
            Modifier.matchParentSize()
                .then(if (buttonBackdrop != null && (keepMaterial || bandActive)) {
                    Modifier.onGloballyPositioned { bandCoordinates = it }.layerBackdrop(buttonBackdrop)
                } else Modifier)
                .graphicsLayer { alpha = mask.value }
                .then(if (backdrop != null) {
                    Modifier.progressiveTextureBlur(backdrop, RectangleShape, blurRadius = 32f, gradient = gradient, enabled = bandActive)
                } else Modifier)
                .drawWithContent {
                    drawContent()
                    if (bandActive) drawRect(scrim)
                },
        )
        CompositionLocalProvider(LocalGlassHeaderContext provides header) { controls() }
    }
    popups(scene)
}

/** The default popup samples the page plus its header, but never a popup or the bottom bar. */
private class HeaderScene(private val content: Backdrop, private val header: LayerBackdrop) : Backdrop {
    override val isCoordinatesDependent = true
    override val backdropBoundsInWindow get() = content.backdropBoundsInWindow
    override val backdropCoordinates get() = content.backdropCoordinates
    override val offsetResidualX get() = content.offsetResidualX
    override val offsetResidualY get() = content.offsetResidualY

    override fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBackdrop(
        density: androidx.compose.ui.unit.Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        with(content) { drawBackdrop(density, coordinates, layerBlock, downscaleFactor) }
        with(header) { drawBackdrop(density, coordinates, layerBlock, downscaleFactor) }
    }
}
