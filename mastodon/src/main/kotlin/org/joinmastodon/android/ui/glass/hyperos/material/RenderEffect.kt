// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android port of miuix d15a2e270566cab3c5348e2439f9404f3a00681a; merges common and Android declarations.

package org.joinmastodon.android.ui.glass.hyperos.material

import android.annotation.SuppressLint
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast

/** True if the current platform supports [androidx.compose.ui.graphics.RenderEffect]-based effects. */
@SuppressLint("ObsoleteSdkInt")
@ChecksSdkIntAtLeast(Build.VERSION_CODES.S)
fun isRenderEffectSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
