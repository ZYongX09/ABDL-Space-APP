// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android subset of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-blur/ViewBlur.kt.

package org.joinmastodon.android.ui.glass.coloros.blur

import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import org.joinmastodon.android.ui.glass.coloros.blur.internal.BLUR_RADIUS_TO_SIGMA
import org.joinmastodon.android.ui.glass.coloros.blur.internal.kernelRadius

/** The COUI view blur: raw-pixel Gaussian, then two Android color filters in order. */
@Immutable
data class ViewBlurStyle(
    val blurRadiusPx: Float,
    val layer1: Color,
    val mode1: BlendMode,
    val layer2: Color,
    val mode2: BlendMode,
)

enum class TopBarMaterialTier { Default, Immersive, DefaultBlur }

object ViewBlurDefaults {
    fun topBar(tier: TopBarMaterialTier, isDark: Boolean): ViewBlurStyle = when (tier) {
        TopBarMaterialTier.Default -> if (isDark) TopBarDark else TopBarLight
        TopBarMaterialTier.Immersive -> TopBarImmersive
        TopBarMaterialTier.DefaultBlur -> if (isDark) TopBarBlurDark else TopBarBlurLight
    }

    fun frameworkBottomBar(isDark: Boolean): ViewBlurStyle = if (isDark) BottomBarDark else BottomBarLight

    private val TopBarLight = ViewBlurStyle(0f, Color(0x66333333), BlendMode.ColorDodge, Color(0x99F5F5F5), BlendMode.Luminosity)
    private val TopBarDark = ViewBlurStyle(0f, Color(0xCC262626), BlendMode.SrcOver, Color(0xB37F7F7F), BlendMode.Overlay)
    private val TopBarImmersive = ViewBlurStyle(25f, Color(0x1A6E6E6E), BlendMode.ColorDodge, Color(0x24F1F1F1), BlendMode.Luminosity)
    private val TopBarBlurLight = TopBarLight.copy(blurRadiusPx = 20f)
    private val TopBarBlurDark = TopBarDark.copy(blurRadiusPx = 20f)
    private val BottomBarLight = ViewBlurStyle(25f, Color(0xB3666666), BlendMode.ColorDodge, Color(0x99F5F5F5), BlendMode.Luminosity)
    private val BottomBarDark = ViewBlurStyle(25f, Color(0x80666666), BlendMode.Overlay, Color(0xB3262626), BlendMode.Luminosity)
}

/** HWUI radius→sigma mapped onto the separable COUI Gaussian's convention. */
fun couiViewBlurRadius(radiusPx: Float): Float =
    if (radiusPx <= 0f || !radiusPx.isFinite()) 0f else (0.57735f * radiusPx + 0.5f) / BLUR_RADIUS_TO_SIGMA

/** The sample is clipped to [shape]. A configured fallback is drawn only while blur is unavailable. */
fun Modifier.couiViewBlur(
    backdrop: Backdrop,
    style: ViewBlurStyle,
    shape: Shape,
    enabled: Boolean = true,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
    fallbackColor: Color = Color.Unspecified,
): Modifier {
    val hasEffect = style.blurRadiusPx > 0f || style.layer1.toArgb() != 0 || style.layer2.toArgb() != 0
    return drawBackdrop(
        backdrop = backdrop,
        shape = shape,
        effects = BackdropEffects(radiusX = kernelRadius(couiViewBlurRadius(style.blurRadiusPx)), view = style),
        enabled = enabled && hasEffect,
        layerBlock = layerBlock,
        fallbackColor = fallbackColor,
    )
}
