// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package org.joinmastodon.android.ui.glass.hyperos.glass

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.joinmastodon.android.ui.glass.hyperos.material.EdgeStroke
import org.joinmastodon.android.ui.glass.hyperos.material.GlassDefaults
import org.joinmastodon.android.ui.glass.hyperos.material.GlassEdgeStrokes
import org.joinmastodon.android.ui.glass.hyperos.material.GlassMaterial
import org.joinmastodon.android.ui.glass.hyperos.material.GlassMaterials
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShadow
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShadows
import org.joinmastodon.android.ui.glass.hyperos.material.GlassShape
import org.joinmastodon.android.ui.glass.hyperos.material.GlassStyle
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Shared appearance and dimensions for the Transform, Arc and secondary menus. */
object GlassPopupDefaults {
    val MinWidth: Dp = 200.dp
    val MaxWidth: Dp = 288.dp
    val MaxHeight: Dp = 416.dp
    val SafeMargin: Dp = 12.dp
    val ContentPaddingVertical: Dp = 8.dp
    val CornerRadius: Dp = 24.dp
    val DropdownCornerRadius: Dp = 24.dp
    val ItemMinHeight: Dp = 44.dp
    val ItemPaddingHorizontal: Dp = 20.dp
    val ItemPaddingVertical: Dp = 10.dp
    val ItemIconSize: Dp = 24.dp
    val ItemIconGap: Dp = 8.dp
    val DividerPaddingHorizontal: Dp = 20.dp
    val DividerPaddingVertical: Dp = 7.75.dp
    val DividerThickness: Dp = 0.5.dp
    val ItemTickSize: Dp = 16.dp
    val ItemArrowSize: Dp = 32.dp
    val ItemPressInset: Dp = 7.dp
    val ItemPressRadius: Dp = 15.dp

    @Composable
    @ReadOnlyComposable
    fun itemPressedColor(): Color = if (MiuixTheme.colorScheme.background.luminance() < 0.5f) {
        Color.White.copy(alpha = 0.1f)
    } else {
        Color.Black.copy(alpha = 0.1f)
    }

    @Composable
    @ReadOnlyComposable
    fun maskColor(): Color = if (MiuixTheme.colorScheme.background.luminance() < 0.5f) {
        Color.Black.copy(alpha = 0.4f)
    } else {
        Color.White.copy(alpha = 0.4f)
    }

    @Composable
    fun visuals(
        style: GlassStyle = GlassDefaults.Style,
        alpha: Float = 1f,
        stroke: EdgeStroke? = stroke(),
        shadow: GlassShadow? = GlassShadows.Regular,
        material: GlassMaterial? = material(),
        containerColor: Color = containerColor(),
    ): GlassPopupVisuals = remember(style, alpha, stroke, shadow, material, containerColor) {
        GlassPopupVisuals(style, alpha, stroke, shadow, material, containerColor)
    }

    @Composable
    fun shape(cornerRadius: Dp = CornerRadius): GlassShape = remember(cornerRadius) { GlassShape(cornerRadius) }

    @Composable
    fun material(): GlassMaterial = dynamicGlassMaterial(
        GlassMaterials.popupViewGlass(isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f),
        tint = MiuixTheme.colorScheme.surfaceContainer,
        alpha = 0.72f,
    )

    @Composable
    @ReadOnlyComposable
    fun stroke(): EdgeStroke = GlassEdgeStrokes.forTheme(
        isDark = MiuixTheme.colorScheme.background.luminance() < 0.5f,
        light = GlassEdgeStrokes.SmallLight,
        dark = GlassEdgeStrokes.SmallDark,
    )

    @Composable
    @ReadOnlyComposable
    fun containerColor(): Color = when {
        MiuixTheme.isDynamicColor -> MiuixTheme.colorScheme.surfaceContainer
        MiuixTheme.colorScheme.background.luminance() < 0.5f -> Color(0xFF2C2C2C)
        else -> Color.White
    }
}

/** Menu row with selection semantics, optional leading icon, summary, and submenu chevron. */
@Composable
fun GlassPopupItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    summary: String? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
    showArrow: Boolean = false,
    arrowRotation: () -> Float = { 0f },
    contentColor: Color = MiuixTheme.colorScheme.onSurfaceContainer,
    summaryColor: Color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
    selectedContentColor: Color = MiuixTheme.colorScheme.primary,
    pressedColor: Color = GlassPopupDefaults.itemPressedColor(),
    iconContent: (@Composable (Modifier) -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val itemShape = remember { RoundedCornerShape(GlassPopupDefaults.ItemPressRadius) }
    val itemIndication = remember(pressedColor) { GlassMenuIndication(pressedColor) }
    val color = when {
        !enabled -> contentColor.copy(alpha = 0.4f)
        selected -> selectedContentColor
        else -> contentColor
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = GlassPopupDefaults.ItemMinHeight)
            .padding(horizontal = GlassPopupDefaults.ItemPressInset)
            .clip(itemShape)
            .selectable(
                selected = selected,
                enabled = enabled,
                interactionSource = interactionSource,
                indication = itemIndication,
            ) { onClick() }
            .padding(
                horizontal = GlassPopupDefaults.ItemPaddingHorizontal - GlassPopupDefaults.ItemPressInset,
                vertical = GlassPopupDefaults.ItemPaddingVertical,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconContent != null) {
            Box(Modifier.padding(end = GlassPopupDefaults.ItemIconGap)) {
                iconContent(Modifier.size(GlassPopupDefaults.ItemIconSize))
            }
        } else if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.padding(end = GlassPopupDefaults.ItemIconGap).size(
                    width = maxOf(GlassPopupDefaults.ItemIconSize, icon.defaultWidth),
                    height = maxOf(GlassPopupDefaults.ItemIconSize, icon.defaultHeight),
                ),
                tint = color,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = text,
                fontSize = MiuixTheme.textStyles.body1.fontSize,
                fontWeight = FontWeight.Medium,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (summary != null) {
                Text(
                    text = summary,
                    style = MiuixTheme.textStyles.body2,
                    color = summaryColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // The spacer/tick always occupies the same width, including for unselected rows.
        Icon(
            imageVector = MiuixIcons.Basic.Check,
            contentDescription = null,
            modifier = Modifier.padding(start = GlassPopupDefaults.ItemIconGap).size(GlassPopupDefaults.ItemTickSize),
            tint = if (selected) selectedContentColor else Color.Transparent,
        )
        if (showArrow) {
            val direction = LocalLayoutDirection.current
            Icon(
                imageVector = MiuixIcons.Basic.ArrowRight,
                contentDescription = null,
                modifier = Modifier.padding(start = GlassPopupDefaults.ItemIconGap)
                    .size(width = GlassPopupDefaults.ItemTickSize, height = GlassPopupDefaults.ItemArrowSize)
                    .graphicsLayer { rotationZ = arrowRotation() + if (direction == LayoutDirection.Rtl) 180f else 0f },
                tint = summaryColor,
            )
        }
    }
}
