// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package org.joinmastodon.android.ui.glass.hyperos.glass

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.joinmastodon.android.ui.glass.hyperos.blur.Backdrop
import org.joinmastodon.android.ui.glass.hyperos.glass.internal.LocalGlassHeaderContext
import org.joinmastodon.android.ui.glass.hyperos.material.EdgeStroke
import org.joinmastodon.android.ui.glass.hyperos.material.GlassDefaults
import org.joinmastodon.android.ui.glass.hyperos.material.GlassEdgeStrokes
import org.joinmastodon.android.ui.glass.hyperos.material.GlassMaterial
import org.joinmastodon.android.ui.glass.hyperos.material.GlassMaterials
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShadow
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShadows
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShape
import org.joinmastodon.android.ui.glass.hyperos.material.GlassStyle
import org.joinmastodon.android.ui.glass.hyperos.material.drawEdgeStroke
import org.joinmastodon.android.ui.glass.hyperos.material.drawGlassMask
import org.joinmastodon.android.ui.glass.hyperos.material.isRuntimeShaderSupported
import org.joinmastodon.android.ui.glass.hyperos.material.withUnderlayBlur
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Upstream glass action-button defaults, isolated from the full top-bar component. */
object GlassIconButtonDefaults {
    val ButtonSize: Dp = 44.dp

    @Composable
    @ReadOnlyComposable
    fun buttonFill(): Color = when {
        MiuixTheme.isDynamicColor -> MiuixTheme.colorScheme.surfaceContainerHigh
        isDark() -> Color(0xFF2C2C2C)
        else -> Color.White
    }

    @Composable
    fun buttonMaterial(): GlassMaterial = dynamicGlassMaterial(GlassMaterials.puredThinGlass(isDark()))

    @Composable
    @ReadOnlyComposable
    fun buttonStroke(): EdgeStroke = GlassEdgeStrokes.forTheme(
        isDark = isDark(), light = GlassEdgeStrokes.SmallLight, dark = GlassEdgeStrokes.SmallDark,
    )

    @Composable
    @ReadOnlyComposable
    internal fun buttonPressedOverlay(): Color = if (isDark()) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.10f)

    @Composable
    @ReadOnlyComposable
    private fun isDark(): Boolean = MiuixTheme.colorScheme.background.luminance() < 0.5f
}

/**
 * Glass icon button or pill anchor. Use [width] = [Dp.Unspecified] for content-sized width (at
 * least [size]); [size] remains the height. Mark the button with [glassPopupAnchor] to share its
 * resolved material and motion with a Transform popup.
 */
@Composable
fun GlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    inheritTopBarMaterial: Boolean = true,
    backdrop: Backdrop? = null,
    surfaceAlpha: Float = 1f,
    style: GlassStyle = LocalGlassHeaderContext.current?.style ?: GlassDefaults.Style,
    material: GlassMaterial? = null,
    size: Dp = LocalGlassHeaderContext.current?.size ?: GlassIconButtonDefaults.ButtonSize,
    shape: GlassShape = LocalGlassHeaderContext.current?.shape ?: remember(size) { GlassShape(size / 2) },
    fill: Color = LocalGlassHeaderContext.current?.fill ?: GlassIconButtonDefaults.buttonFill(),
    stroke: EdgeStroke? = LocalGlassHeaderContext.current.let { if (it != null) it.stroke else GlassIconButtonDefaults.buttonStroke() },
    shadow: GlassShadow? = LocalGlassHeaderContext.current.let { if (it != null) it.shadow else GlassShadows.Regular },
    width: Dp = size,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val headerContext = LocalGlassHeaderContext.current
    val consumer = headerContext?.onButtonBackdropConsumerChange.takeIf { inheritTopBarMaterial || backdrop == null }
    DisposableEffect(consumer) {
        consumer?.invoke(1)
        onDispose { consumer?.invoke(-1) }
    }
    val materialContext = headerContext.takeIf { inheritTopBarMaterial }
    val resolvedSurfaceAlpha = surfaceAlpha * (headerContext?.alpha ?: 1f)
    val headerProgress = headerContext?.materialProgress
    val shadowAlpha = remember(resolvedSurfaceAlpha, headerProgress) { { resolvedSurfaceAlpha * (headerProgress?.value ?: 1f) } }
    GlassButtonSurface(
        backdrop = materialContext?.buttonBackdrop ?: backdrop ?: headerContext?.buttonBackdrop,
        floating = headerContext?.floating ?: true,
        surfaceAlpha = resolvedSurfaceAlpha,
        shadowAlpha = shadowAlpha,
        style = style,
        material = remember(material, materialContext?.buttonUnderlayMaterial) {
            material?.withUnderlayBlur(materialContext?.buttonUnderlayMaterial)
        } ?: materialContext?.material ?: GlassIconButtonDefaults.buttonMaterial(),
        underlayMaterial = materialContext?.buttonUnderlayMaterial,
        shape = shape,
        size = size,
        width = width,
        fill = fill,
        stroke = stroke,
        shadow = shadow,
        sharedProgress = headerContext?.materialProgress,
        sharedKeepMaterial = headerContext?.keepMaterial,
        interactionSource = interactionSource,
        modifier = modifier.clickable(enabled = enabled, interactionSource = interactionSource, indication = null, role = Role.Button, onClick = onClick),
        content = content,
    )
}

@Composable
internal fun GlassButtonSurface(
    backdrop: Backdrop?,
    floating: Boolean,
    surfaceAlpha: Float,
    shadowAlpha: () -> Float,
    style: GlassStyle,
    material: GlassMaterial,
    underlayMaterial: GlassMaterial?,
    fill: Color,
    shape: GlassShape,
    size: Dp,
    stroke: EdgeStroke?,
    shadow: GlassShadow?,
    modifier: Modifier = Modifier,
    interactionSource: InteractionSource? = null,
    sharedProgress: State<Float>? = null,
    sharedKeepMaterial: Boolean? = null,
    width: Dp = size,
    content: @Composable () -> Unit,
) {
    val popupAnchor = modifier.foldIn<GlassPopupAnchor?>(null) { found, element ->
        if (element is GlassPopupAnchorElement) element.anchor else found
    }
    DisposableEffect(popupAnchor) {
        onDispose {
            popupAnchor?.surface = null
            popupAnchor?.surfaceProgress = null
        }
    }
    val progress = sharedProgress ?: run {
        val transition = updateTransition(targetState = floating, label = "glassTopBarButtonFloat")
        transition.animateFloat(
            transitionSpec = { GlassMotion.topBarButtonFloat() },
            label = "glassTopBarButtonMaterial",
        ) { if (it) 1f else 0f }
    }
    val keepMaterial = sharedKeepMaterial ?: remember(floating, progress) {
        derivedStateOf(structuralEqualityPolicy()) { floating || progress.value > 0f }
    }.value
    val opacity = surfaceAlpha.coerceIn(0f, 1f)
    val shaderSupported = isRuntimeShaderSupported()
    val effectiveBackdrop = backdrop?.takeIf { shaderSupported }
    val anchorSurface = if (popupAnchor != null) {
        remember(effectiveBackdrop, style, material, underlayMaterial, stroke, fill, shadow) {
            GlassAnchorSurface(effectiveBackdrop, style, material, underlayMaterial, stroke, fill, shadow)
        }
    } else {
        null
    }
    SideEffect {
        if (popupAnchor != null) {
            popupAnchor.surface = anchorSurface
            popupAnchor.surfaceProgress = progress
            popupAnchor.surfaceMaterialAlpha = opacity
            popupAnchor.surfaceFloating = floating
        }
    }
    val pressedOverlay = GlassIconButtonDefaults.buttonPressedOverlay()
    Box(
        modifier = modifier.height(size)
            .then(if (width == Dp.Unspecified) Modifier.widthIn(min = size) else Modifier.width(width))
            .glassShadow(shape, shadow, shadowAlpha),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier.matchParentSize()
                .graphicsLayer { alpha = progress.value }
                .then(
                    if (effectiveBackdrop != null && underlayMaterial != null) {
                        Modifier.glassOnActionBar(
                            backdrop = effectiveBackdrop, shape = shape, style = style, alpha = opacity,
                            material = material, underlayMaterial = underlayMaterial,
                            stroke = stroke.takeIf { keepMaterial }, enabled = keepMaterial,
                        )
                    } else if (effectiveBackdrop != null) {
                        Modifier.glass(
                            backdrop = effectiveBackdrop, shape = shape, style = style, alpha = opacity,
                            material = material, stroke = stroke.takeIf { keepMaterial }, enabled = keepMaterial, shading = false,
                        )
                    } else {
                        (if (shaderSupported) Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen } else Modifier.clip(shape))
                            .background(fill.copy(alpha = fill.alpha * opacity))
                            .drawWithContent {
                                drawContent()
                                if (stroke != null && keepMaterial) drawEdgeStroke(shape, stroke, opacity)
                                if (shaderSupported) drawGlassMask(shape)
                            }
                    },
                ),
        )
        if (interactionSource != null) {
            val indication = remember(pressedOverlay) { GlassMenuIndication(pressedOverlay, hoverAlpha = 0f) }
            Box(Modifier.matchParentSize().clip(shape).indication(interactionSource, indication))
        }
        content()
    }
}
