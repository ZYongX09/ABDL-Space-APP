// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android adaptation of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-ui/basic/PopupMaterial.kt,
// coui-ui/effect/COUIMaterialEffect.kt and coui-ui/basic/FloatingNavigationBar.kt.

package org.joinmastodon.android.ui.glass.coloros.effect

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangedIgnoreConsumed
import kotlinx.coroutines.launch
import org.joinmastodon.android.ui.glass.coloros.shader.Api33Shaders
import org.joinmastodon.android.ui.glass.coloros.shader.ShaderProgram

@Composable
internal fun rememberPopupPanelLight(): PopupSpotLight {
    val light = remember { PopupSpotLight() }
    if (modifierHasMaterialLighting(true)) LaunchedEffect(light) {
        try {
            light.run()
        } finally {
            light.cancel()
        }
    }
    return light
}

/** Observe in Initial, consume nothing, and hand off to the next pointer if needed. */
@Composable
internal fun Modifier.popupPanelLightInput(
    spotLight: PopupSpotLight,
    enabled: Boolean = true,
    suppressed: () -> Boolean = { false },
): Modifier {
    if (!modifierHasMaterialLighting(enabled)) return this
    val currentSuppressed by rememberUpdatedState(suppressed)
    return pointerInput(spotLight) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!currentSuppressed()) spotLight.onDown(down.position)
            var active = down.id
            var lifted = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == active } ?: break
                    if (!change.pressed) {
                        val next = event.changes.firstOrNull { it.pressed && it.id != active }
                        if (next != null) {
                            active = next.id
                            if (!currentSuppressed()) spotLight.onMove(next.position)
                            continue
                        }
                        if (!currentSuppressed()) spotLight.onUp(change.position)
                        lifted = true
                        break
                    }
                    if (!currentSuppressed()) spotLight.onMove(change.position)
                }
            } finally {
                if (!lifted && !currentSuppressed()) spotLight.extinguish()
            }
        }
    }
}

/** Stroke and spotlight sit above the popup's blurred surface and under rows. */
@Composable
internal fun Modifier.popupMaterialEffect(
    isDark: Boolean,
    enabled: Boolean,
    spotLight: PopupSpotLight,
    trackTouches: Boolean = true,
    spotLightSuppressed: () -> Boolean = { false },
    spotLightOffset: (() -> Offset)? = null,
): Modifier {
    if (!modifierHasMaterialLighting(enabled)) return this
    val type = SpotLightType.TranslucentLarge1
    return materialStroke(MaterialStrokePresets.popup(isDark), topCornerRadius = MaterialStrokePresets.PopupCornerRadius)
        .popupPanelLightInput(spotLight, enabled = trackTouches, suppressed = spotLightSuppressed)
        .drawSpotLight({ spotLight.progress }, PopupSpotLightCanvasBlend) { shader, glow ->
            // COUI draws Overlay into a transparent popup canvas before the compositor adds the
            // backdrop. Once we draw directly over the app's fill/blur the equivalent is SrcOver.
            val offset = spotLightOffset?.invoke() ?: Offset.Zero
            SpotLightShader.setUniforms(
                shader, spotLight.x - offset.x, spotLight.y - offset.y,
                SpotLightShader.radius(glow, spotLight.extinguishing, type.endRadius),
                type.endIntensity(isDark) * glow,
            )
        }
}

internal val PopupSpotLightCanvasBlend = BlendMode.SrcOver

@Composable
internal fun Modifier.topBarSpotLight(
    isDark: Boolean,
    enabled: Boolean = true,
    suppressed: () -> Boolean = { false },
): Modifier {
    if (!modifierHasMaterialLighting(enabled)) return this
    val spot = remember { SpotLightState() }
    return topBarSpotLightInput(spot, enabled, suppressed).drawFrameworkSpotLight(spot, SpotLightType.OpaqueSmall2, isDark)
}

@Composable
internal fun Modifier.topBarSpotLightInput(
    spot: SpotLightState,
    enabled: Boolean,
    suppressed: () -> Boolean = { false },
): Modifier {
    if (!modifierHasMaterialLighting(enabled)) return this
    val scope = rememberCoroutineScope()
    val currentSuppressed by rememberUpdatedState(suppressed)
    return pointerInput(spot) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // Like materialPanel: the coroutine checks suppression after the other handlers run.
            scope.launch { if (!currentSuppressed()) spot.glow(down.position) }
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (change.changedToUp() || !change.pressed) break
                    scope.launch { if (!currentSuppressed()) spot.follow(change.position) }
                }
            } finally {
                scope.launch { spot.extinguish() }
            }
        }
    }
}

/** Share the light between the Layout gesture scope and the capsule sibling's drawing scope. */
@Composable
internal fun rememberBottomBarSpotLight(): SpotLightState = remember { SpotLightState() }

/** Draw only. Call this on the capsule, with the light driven by its ancestor Layout. */
internal fun Modifier.bottomBarSpotLight(spot: SpotLightState, isDark: Boolean, enabled: Boolean = true): Modifier =
    if (modifierHasMaterialLighting(enabled)) drawFrameworkSpotLight(spot, SpotLightType.OpaqueMedium2, isDark) else this

@Composable
internal fun Modifier.bottomBarSpotLight(isDark: Boolean, enabled: Boolean = true): Modifier {
    if (!modifierHasMaterialLighting(enabled)) return this
    val spot = rememberBottomBarSpotLight()
    return bottomBarSpotLightInput(spot, enabled).bottomBarSpotLight(spot, isDark, enabled)
}

/** For callers with no navigation gesture loop of their own; does not consume pointer changes. */
@Composable
internal fun Modifier.bottomBarSpotLightInput(spot: SpotLightState, enabled: Boolean = true): Modifier {
    if (!modifierHasMaterialLighting(enabled)) return this
    val scope = rememberCoroutineScope()
    return pointerInput(spot) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            scope.launch { spot.glow(down.position) }
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    val moved = change.positionChangedIgnoreConsumed()
                    if ((change.isConsumed && moved) || !change.pressed) break
                    if (moved) scope.launch { spot.follow(change.position) }
                }
            } finally {
                scope.launch { spot.extinguish() }
            }
        }
    }
}

private fun Modifier.drawFrameworkSpotLight(spot: SpotLightState, type: SpotLightType, isDark: Boolean): Modifier = drawWithCache {
    val painter = FrameworkSpotLightPainter(spot, type, isDark)
    onDrawBehind { painter.draw(this) }
}

internal class FrameworkSpotLightPainter(
    private val spot: SpotLightState,
    private val type: SpotLightType,
    isDark: Boolean,
) {
    private val intensity = type.endIntensity(isDark)
    private val blendMode = type.blendMode(isDark)
    private var program: ShaderProgram? = null

    fun draw(scope: DrawScope) = with(scope) {
        val glow = spot.progress.value
        if (glow <= 0f || !canDrawMaterialLighting()) return@with
        val shader = program ?: Api33Shaders.program(SpotLightShader.Source).also { program = it }
        val center = spot.position.value
        SpotLightShader.setUniforms(shader, center.x, center.y, SpotLightShader.radius(glow, spot.extinguishing, type.endRadius), intensity * glow)
        drawRect(shader.brush, blendMode = blendMode)
    }
}

private fun Modifier.drawSpotLight(
    progress: () -> Float,
    blendMode: BlendMode,
    configure: DrawScope.(ShaderProgram, Float) -> Unit,
): Modifier = drawWithCache {
    // A live painter needs its own uniforms, not a program shared with other draw sites.
    var program: ShaderProgram? = null
    onDrawBehind {
        val glow = progress()
        if (glow <= 0f || !canDrawMaterialLighting()) return@onDrawBehind
        val shader = program ?: Api33Shaders.program(SpotLightShader.Source).also { program = it }
        configure(shader, glow)
        drawRect(shader.brush, blendMode = blendMode)
    }
}
