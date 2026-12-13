// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Glass-only tokens from COUI Colors.kt (2a6ac5478295); does not retheme the host page.
package org.joinmastodon.android.ui.glass.coloros

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
internal class ColorOsColors(val isDark: Boolean) {
    val page = if (isDark) Color.Black else Color(0xFFF0F1F2)
    val bar = if (isDark) Color(0xFF1E1E1E) else Color(0xFFFAFAFA)
    val popup = if (isDark) Color(0xFF333333) else Color.White
    val label = if (isDark) Color(0xE6FFFFFF) else Color(0xE6000000)
    val labelVariant = label.copy(alpha = 184f / 255f)
    val secondary = label.copy(alpha = 138f / 255f)
    val disabled = label.copy(alpha = (if (isDark) 77f else 66f) / 255f)
    val hover = if (isDark) Color(0x26FFFFFF) else Color(0x14000000)
    val divider = if (isDark) Color(0x33FFFFFF) else Color(0x1F000000)
    val red = if (isDark) Color(0xFFEB493D) else Color(0xFFEB3B2F)
}

private val lightColors = ColorOsColors(false)
private val darkColors = ColorOsColors(true)
internal fun colorOsColors(isDark: Boolean) = if (isDark) darkColors else lightColors

fun colorOsGlassUnderlay(isDark: Boolean): Int = if (isDark) 0xFF000000.toInt() else 0xFFF0F1F2.toInt()
