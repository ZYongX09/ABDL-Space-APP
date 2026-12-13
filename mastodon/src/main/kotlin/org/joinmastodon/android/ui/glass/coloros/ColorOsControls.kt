// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Adapted from COUI IconButton and FloatingNavigationBar (2a6ac5478295).
package org.joinmastodon.android.ui.glass.coloros

import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import org.joinmastodon.android.ui.glass.coloros.blur.Backdrop
import org.joinmastodon.android.ui.glass.coloros.blur.TopBarMaterialTier
import org.joinmastodon.android.ui.glass.coloros.blur.ViewBlurDefaults
import org.joinmastodon.android.ui.glass.coloros.blur.couiViewBlur
import org.joinmastodon.android.ui.glass.coloros.effect.SpotLightState
import org.joinmastodon.android.ui.glass.coloros.effect.bottomBarMaterialStroke
import org.joinmastodon.android.ui.glass.coloros.effect.bottomBarSpotLight
import org.joinmastodon.android.ui.glass.coloros.effect.colorOsTopBarEffects
import org.joinmastodon.android.ui.glass.coloros.shape.SquircleDefaults
import org.joinmastodon.android.ui.glass.coloros.shape.SquircleShape
import org.joinmastodon.android.ui.glass.coloros.shape.couiSquircleSurface

internal val ColorOsIconButtonSize = 40.dp
private val materialShadow = Shadow(radius = 16.dp, color = Color.Black, offset = DpOffset(0.dp, 3.2.dp), alpha = 30f / 255f)
private val bottomShadow = Shadow(radius = 24.dp, color = Color.Black, offset = DpOffset(0.dp, 4.8.dp), alpha = 45f / 255f)

@Composable
internal fun ColorOsIconButton(
    onClick: () -> Unit, isDark: Boolean, modifier: Modifier = Modifier,
    backdrop: Backdrop? = null, inPlace: Boolean = false, enabled: Boolean = true,
    width: Dp = ColorOsIconButtonSize, content: @Composable (Color) -> Unit,
) {
    val colors = colorOsColors(isDark)
    val source = remember { MutableInteractionSource() }
    val radius = ColorOsIconButtonSize / 2
    val round = remember(radius) { RoundedCornerShape(radius) }
    var capsule by remember { mutableStateOf(false) }
    val weight = if (capsule) SquircleDefaults.UnspecifiedWeight else 2f
    // Native home chrome uses the original in-place filter, over its already drawn glow. On
    // separate panes the page is delivered by an app-owned backdrop rather than the same canvas.
    val sample = backdrop.takeUnless { inPlace }
    val sampledFill = if (sample == null) Modifier else Modifier.couiViewBlur(sample,
        ViewBlurDefaults.topBar(TopBarMaterialTier.Default, isDark), round, fallbackColor = colors.bar)
    Box(
        modifier.height(ColorOsIconButtonSize).then(if (width == Dp.Unspecified) Modifier.defaultMinSize(minWidth = ColorOsIconButtonSize) else Modifier.width(width))
            .onSizeChanged { capsule = it.width != it.height }
            .couiTouchMotion(source, enabled)
            .dropShadow(round, materialShadow)
            .then(sampledFill)
            .colorOsTopBarEffects(isDark, source, radius, enabled, useInPlaceFill = sample == null)
            .couiSquircleSurface(Color.Unspecified, radius, weight)
            .hoverable(source, enabled)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content(if (enabled) colors.label else colors.disabled) }
}

internal fun Modifier.colorOsFloatingShadow(radius: Dp): Modifier = dropShadow(RoundedCornerShape(radius), bottomShadow)

/** The floating material is a sibling of navigation labels/icons, exactly as in the example. */
@Composable
internal fun Modifier.colorOsFloatingMaterial(
    backdrop: Backdrop?, isDark: Boolean, radius: Dp, spotLight: SpotLightState? = null,
): Modifier {
    val colors = colorOsColors(isDark)
    val weight = SquircleDefaults.UnspecifiedWeight
    val shape = remember(radius) { SquircleShape(radius, weight) }
    return couiSquircleSurface(if (backdrop == null) colors.bar else Color.Transparent, radius, weight)
        .then(if (backdrop == null) Modifier else Modifier.couiViewBlur(
            backdrop, ViewBlurDefaults.frameworkBottomBar(isDark), shape, fallbackColor = colors.bar,
        ))
        .then(if (spotLight == null) Modifier else Modifier.bottomBarSpotLight(spotLight, isDark))
        .bottomBarMaterialStroke(isDark)
}
