// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Default phone glass palette inputs from miuix d15a2e270566. Scoped to glass chrome.
package org.joinmastodon.android.ui.glass.hyperos

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import org.joinmastodon.android.ui.compose.ui.LocalColorMode
import org.joinmastodon.android.ui.utils.UiUtils
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

fun hyperOsGlassUnderlay(isDark: Boolean): Int = if (isDark) 0xFF000000.toInt() else 0xFFF7F7F7.toInt()

/** Only chrome uses the example's fixed palette. The timeline/editor and iOS style keep App colors. */
@Composable
internal fun HyperOsGlassTheme(isDark: Boolean = UiUtils.isDarkTheme(), content: @Composable () -> Unit) {
    val textStyles = MiuixTheme.textStyles
    val controller = remember(isDark) {
        val light = lightColorScheme(
            primary = Color(0xFF3482FF), background = Color.White, onBackground = Color.Black,
            surface = Color(hyperOsGlassUnderlay(false)), onSurface = Color.Black,
            surfaceContainer = Color.White, onSurfaceContainer = Color.Black,
            onSurfaceContainerVariant = Color(0xFF959595), surfaceContainerHigh = Color(0xFFE8E8E8),
            dividerLine = Color(0xFFE0E0E0),
        )
        val dark = darkColorScheme(
            primary = Color(0xFF277AF7), background = Color(0xFF242424), onBackground = Color(0xE6FFFFFF),
            surface = Color(hyperOsGlassUnderlay(true)), onSurface = Color(0xFFF2F2F2),
            surfaceContainer = Color(0xFF242424), onSurfaceContainer = Color(0xE6FFFFFF),
            onSurfaceContainerVariant = Color(0xFF737373), surfaceContainerHigh = Color(0xFF242424),
            dividerLine = Color(0xFF393939),
        )
        ThemeController(if (isDark) ColorSchemeMode.Dark else ColorSchemeMode.Light, lightColors = light, darkColors = dark)
    }
    CompositionLocalProvider(LocalColorMode provides if (isDark) 2 else 1) {
        MiuixTheme(controller = controller, textStyles = textStyles, content = content)
    }
}
