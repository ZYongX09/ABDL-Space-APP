// Copyright 2026, compose-coui-ui contributors
// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android subset of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-blur/BackdropEffectScope.kt.

package org.joinmastodon.android.ui.glass.coloros.blur

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density

/** Full-resolution consumer geometry, also passed to external backdrop adapters while recording. */
interface BackdropEffectScope : Density {
    val size: Size
}

internal class BackdropSampleScope : BackdropEffectScope {
    override var size = Size.Zero
    override var density = 1f
    override var fontScale = 1f
}
