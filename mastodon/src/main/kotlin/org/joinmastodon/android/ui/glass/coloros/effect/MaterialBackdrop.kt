// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android counterpart of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-ui/effect/MaterialBackdrop.kt.

package org.joinmastodon.android.ui.glass.coloros.effect

import org.joinmastodon.android.ui.glass.coloros.blur.MaterialBlendMode
import org.joinmastodon.android.ui.glass.coloros.blur.MaterialBlurStyle
import org.joinmastodon.android.ui.glass.coloros.blur.ViewBlurStyle

// There is no UI-module ↔ blur-module boundary in this application; keep one spec definition.
typealias MaterialBackdropSpec = ViewBlurStyle
typealias MaterialBlurSpec = MaterialBlurStyle
typealias MaterialBlurBlendMode = MaterialBlendMode
