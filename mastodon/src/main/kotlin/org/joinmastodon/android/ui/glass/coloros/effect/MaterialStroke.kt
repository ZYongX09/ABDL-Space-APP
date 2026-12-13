// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android subset of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-ui/effect/MaterialStroke.kt,
// coui-ui/effect/COUIMaterialEffect.kt, and coui-ui/basic/FloatingNavigationBar.kt.

package org.joinmastodon.android.ui.glass.coloros.effect

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.joinmastodon.android.ui.glass.coloros.blur.TopBarMaterialTier
import org.joinmastodon.android.ui.glass.coloros.blur.isRuntimeShaderSupported
import org.joinmastodon.android.ui.glass.coloros.shader.Api33Shaders
import org.joinmastodon.android.ui.glass.coloros.shader.ShaderProgram
import org.joinmastodon.android.ui.glass.coloros.shader.canDrawRuntimeShaders

/** The COUI line and fade scalars layered over the edge and shadow presets. */
@Immutable
internal data class MaterialStrokeParams(
    val edge: GradientStrokeSpec,
    val shadow: InnerShadowSpec,
    val lineWidth: Dp,
    val lineAlpha: Float,
    val lineAngle: Float = 0f,
    val fadeWidthScale: Float = 1f,
    val fadeAlphaIn: Float,
    val fadeAlphaOut: Float = 0f,
)

internal object MaterialStrokePresets {
    val PopupCornerRadius = 28.dp
    const val PopupCornerWeight = 2.5f

    /** RoundFrameLayout.initMaterialEffects: EDGE_STYLE_2, SHADOW_STYLE_2. */
    val PopupLight = MaterialStrokeParams(
        edge = ShadowEdgePresets.PanelEdge,
        shadow = ShadowEdgePresets.PanelShadow,
        lineWidth = 4.dp,
        lineAlpha = 0.9f,
        lineAngle = 0f,
        fadeWidthScale = 1f,
        fadeAlphaIn = 0.9f,
        fadeAlphaOut = 0f,
    )

    val PopupDark = MaterialStrokeParams(
        edge = ShadowEdgePresets.PanelEdge,
        shadow = ShadowEdgePresets.PanelShadow,
        lineWidth = 2.dp,
        lineAlpha = 0.4f,
        lineAngle = 0f,
        fadeWidthScale = 1f,
        fadeAlphaIn = 0.1f,
        fadeAlphaOut = 0f,
    )

    fun popup(isDark: Boolean): MaterialStrokeParams = if (isDark) PopupDark else PopupLight

    private val BottomLight = ShadowEdgePresets.BottomBarLight.toMaterialStroke(isCapsule = true)
    private val BottomDark = ShadowEdgePresets.BottomBarDark.toMaterialStroke(isCapsule = true)
    fun bottomBar(isDark: Boolean): MaterialStrokeParams = if (isDark) BottomDark else BottomLight

    fun topBar(isDark: Boolean, isCapsule: Boolean, tier: TopBarMaterialTier, inBlurredWindow: Boolean): MaterialStrokeParams {
        val immersive = tier == TopBarMaterialTier.Immersive
        val stroke = when {
            inBlurredWindow && immersive -> if (isCapsule) ShadowEdgePresets.Capsule9 else ShadowEdgePresets.Circle5
            inBlurredWindow && isCapsule -> if (isDark) ShadowEdgePresets.Capsule8Dark else ShadowEdgePresets.Capsule8Light
            inBlurredWindow -> if (isDark) ShadowEdgePresets.Circle4Dark else ShadowEdgePresets.Circle4Light
            immersive -> if (isCapsule) ShadowEdgePresets.Capsule7 else ShadowEdgePresets.Circle3
            isCapsule -> if (isDark) ShadowEdgePresets.CapsuleDark else ShadowEdgePresets.CapsuleLight
            else -> if (isDark) ShadowEdgePresets.CircleDark else ShadowEdgePresets.CircleLight
        }
        // COUIMaterialEffect.materialPanel calibrates the default framework stroke against its
        // official toolbar screenshot; the in-window drawable and immersive use their own presets.
        return if (!inBlurredWindow && !immersive) {
            stroke.toMaterialStroke(isCapsule, edgeAlphaGain = 4f, edgeAngleOffset = 0.5f)
        } else {
            stroke.toMaterialStroke(isCapsule)
        }
    }

    private fun StrokeEffectParams.toMaterialStroke(isCapsule: Boolean, edgeAlphaGain: Float = 1f, edgeAngleOffset: Float = 0f) =
        MaterialStrokeParams(
            edge = if (isCapsule) ShadowEdgePresets.CapsuleEdge else ShadowEdgePresets.CircleEdge,
            shadow = if (isCapsule) ShadowEdgePresets.CapsuleShadow else ShadowEdgePresets.CircleShadow,
            lineWidth = edgeWidth.dp,
            lineAlpha = edgeAlpha * edgeAlphaGain,
            lineAngle = edgeAngle + edgeAngleOffset,
            fadeWidthScale = shadowFadeScale,
            fadeAlphaIn = shadowFadeIn,
            fadeAlphaOut = shadowFadeOut,
        )
}

/** Drawable stroke: one SrcOver pass with both layers enabled; the source has its own shape mask. */
internal fun Modifier.materialStroke(
    params: MaterialStrokeParams,
    topCornerRadius: Dp,
    bottomCornerRadius: Dp = topCornerRadius,
    weight: Float = MaterialStrokePresets.PopupCornerWeight,
    enabled: Boolean = true,
): Modifier = stroke(params, topCornerRadius, bottomCornerRadius, weight, framework = false, enabled = enabled)

internal fun Modifier.topBarMaterialStroke(
    isDark: Boolean,
    isCapsule: Boolean,
    tier: TopBarMaterialTier = TopBarMaterialTier.Default,
    inBlurredWindow: Boolean = false,
    enabled: Boolean = true,
): Modifier = stroke(
    MaterialStrokePresets.topBar(isDark, isCapsule, tier, inBlurredWindow), Dp.Unspecified, Dp.Unspecified,
    weight = if (isCapsule) 1f else 2f, framework = !inBlurredWindow, enabled = enabled,
)

internal fun Modifier.bottomBarMaterialStroke(isDark: Boolean, enabled: Boolean = true): Modifier = stroke(
    MaterialStrokePresets.bottomBar(isDark), Dp.Unspecified, Dp.Unspecified, weight = 1f, framework = true, enabled = enabled,
)

internal fun modifierHasMaterialLighting(enabled: Boolean): Boolean = enabled && isRuntimeShaderSupported() && Build.FINGERPRINT != "robolectric"

// Robolectric may emulate a hardware canvas, but it is not the Android AGSL runtime.
@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
internal fun DrawScope.canDrawMaterialLighting(): Boolean = canDrawRuntimeShaders() && Build.FINGERPRINT != "robolectric"

private fun Modifier.stroke(params: MaterialStrokeParams, top: Dp, bottom: Dp, weight: Float, framework: Boolean, enabled: Boolean): Modifier {
    if (!modifierHasMaterialLighting(enabled)) return this
    return drawWithCache {
        val radiusCap = minOf(size.width, size.height) / 2f
        val radiusTop = if (top == Dp.Unspecified) radiusCap else top.toPx().coerceAtMost(radiusCap)
        val radiusBottom = if (bottom == Dp.Unspecified) radiusCap else bottom.toPx().coerceAtMost(radiusCap)
        val painter = MaterialStrokePainter(params, size.width, size.height, radiusTop, radiusBottom, weight, params.lineWidth.toPx(), density, framework)
        onDrawBehind { painter.draw(this) }
    }
}

/** One size-specific stroke. Constructing it in a Compose draw cache never compiles a shader. */
internal class MaterialStrokePainter(
    private val params: MaterialStrokeParams,
    private val width: Float,
    private val height: Float,
    private val radiusTop: Float,
    private val radiusBottom: Float,
    private val weight: Float,
    private val lineWidthPx: Float,
    private val density: Float,
    private val framework: Boolean,
) {
    private var passes: StrokePasses? = null

    fun draw(scope: DrawScope) = with(scope) {
        if (width <= 0f || height <= 0f || !canDrawMaterialLighting()) return@with
        val ready = passes ?: run {
            // Only use the API 33 shim after checking this draw's actual canvas.
            val common = ShadowEdgeShader.commonArray(width, height, radiusTop, radiusBottom, weight)
            val shadow = ShadowEdgeShader.shadowArray(params.shadow, width, height, params.fadeWidthScale, params.fadeAlphaIn, params.fadeAlphaOut, density)
            val edge = ShadowEdgeShader.edgeArray(params.edge, width, height, lineWidthPx, params.lineAlpha, params.lineAngle, density)
            val base = Api33Shaders.program(ShadowEdgeShader.Source).apply { configureStroke(common, shadow, edge) }
            val edgePass = if (framework) Api33Shaders.program(ShadowEdgeShader.Source).apply {
                configureStroke(common, shadow, edge)
                splitFrameworkStroke(base, this)
            } else null
            StrokePasses(base, edgePass).also { passes = it }
        }
        drawRect(ready.base.brush, blendMode = BlendMode.SrcOver)
        ready.edge?.let { drawRect(it.brush, blendMode = FrameworkEdgeBlendMode) }
        Unit
    }

    private class StrokePasses(val base: ShaderProgram, val edge: ShaderProgram?)
}

internal fun ShaderProgram.configureStroke(common: FloatArray, shadow: FloatArray, edge: FloatArray) {
    set("u_commonArray", common)
    set("u_shadow", 1f)
    set("u_shadowArray", shadow)
    set("u_edge", 1f)
    set("u_edgeArray", edge)
}
