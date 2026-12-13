// Copyright 2026, compose-coui-ui contributors
// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android subset of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-blur/DrawBackdropModifier.kt.

package org.joinmastodon.android.ui.glass.coloros.blur

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.joinmastodon.android.ui.glass.coloros.blur.internal.BLUR_KERNEL_REACH
import org.joinmastodon.android.ui.glass.coloros.blur.internal.BLUR_RADIUS_TO_SIGMA
import org.joinmastodon.android.ui.glass.coloros.blur.internal.BlurScratch
import org.joinmastodon.android.ui.glass.coloros.blur.internal.InverseLayerScope
import org.joinmastodon.android.ui.glass.coloros.blur.internal.backdropTextureSize
import org.joinmastodon.android.ui.glass.coloros.blur.internal.computeDownScaleBlend
import org.joinmastodon.android.ui.glass.coloros.blur.internal.followedBy
import org.joinmastodon.android.ui.glass.coloros.blur.internal.progressiveBand
import org.joinmastodon.android.ui.glass.coloros.blur.internal.progressiveScale
import org.joinmastodon.android.ui.glass.coloros.blur.internal.progressiveSharpEffect
import org.joinmastodon.android.ui.glass.coloros.blur.internal.progressiveStack
import org.joinmastodon.android.ui.glass.coloros.blur.internal.recordLayer
import org.joinmastodon.android.ui.glass.coloros.blur.internal.sharpBandBounds
import org.joinmastodon.android.ui.glass.coloros.blur.internal.sharpLoopRadius
import org.joinmastodon.android.ui.glass.coloros.shader.ColorOsShaderCache
import org.joinmastodon.android.ui.glass.coloros.shader.DOWNSAMPLE_2X_SHADER
import org.joinmastodon.android.ui.glass.coloros.shader.DOWNSAMPLE_4X_SHADER
import org.joinmastodon.android.ui.glass.coloros.shader.LocalColorOsShaderCache
import org.joinmastodon.android.ui.glass.coloros.shader.NOISE_DITHER_SHADER
import org.joinmastodon.android.ui.glass.coloros.shader.canDrawRuntimeShaders
import org.joinmastodon.android.ui.glass.coloros.shader.progressiveLoopTapBound
import kotlin.math.ceil
import kotlin.math.floor

/** SDK check for callers deciding whether to supply a source. Draw still gates on its actual canvas. */
@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
fun isRuntimeShaderSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

internal fun Modifier.drawBackdrop(
    backdrop: Backdrop,
    shape: Shape,
    effects: BackdropEffects,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
    enabled: Boolean = true,
    fallbackColor: Color = Color.Unspecified,
    onDrawFallback: (DrawScope.() -> Unit)? = null,
    onDrawSurface: (DrawScope.() -> Unit)? = null,
    surfaceAlpha: (DrawScope.() -> Float)? = null,
    fadeContent: Boolean = false,
): Modifier = this
    .then(if (layerBlock == null) Modifier else Modifier.graphicsLayer(layerBlock))
    .then(DrawBackdropElement(backdrop, shape, effects, layerBlock, enabled, fallbackColor, onDrawFallback, onDrawSurface, surfaceAlpha, fadeContent))

private data class DrawBackdropElement(
    val backdrop: Backdrop,
    val shape: Shape,
    val effects: BackdropEffects,
    val layerBlock: (GraphicsLayerScope.() -> Unit)?,
    val enabled: Boolean,
    val fallbackColor: Color,
    val onDrawFallback: (DrawScope.() -> Unit)?,
    val onDrawSurface: (DrawScope.() -> Unit)?,
    val surfaceAlpha: (DrawScope.() -> Float)?,
    val fadeContent: Boolean,
) : ModifierNodeElement<DrawBackdropNode>() {
    override fun create() = DrawBackdropNode(this)
    override fun update(node: DrawBackdropNode) = node.update(this)
    override fun InspectorInfo.inspectableProperties() {
        name = "colorOsDrawBackdrop"
        properties["enabled"] = enabled
        properties["shape"] = shape
    }
}

private class DrawBackdropNode(private var options: DrawBackdropElement) : Modifier.Node(), DrawModifierNode,
    GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode {
    private var coordinates: LayoutCoordinates? = null
    private val drawScope = BackdropSampleScope()
    private var primary: Level? = null
    private var secondary: Level? = null
    private var crossfade: GraphicsLayer? = null
    private var sharpLayer: GraphicsLayer? = null
    private var sharpPlan: SharpPlan? = null
    private var localShaderCache: ColorOsShaderCache? = null
    private var scratch: BlurScratch? = null
    private val finish = BackdropFinish()
    private var inverseCapture: InverseLayerScope? = null
    private var outline: Outline? = null
    private var outlineSize = Size.Unspecified
    private var outlineDensity = 0f
    private var outlineDirection = LayoutDirection.Ltr
    private var surfaceBounds = Rect.Zero
    private var alphaPaint: Paint? = null

    fun update(element: DrawBackdropElement) {
        if (options.shape != element.shape) outline = null
        options = element
        if (!element.enabled) releaseResources()
        invalidateDraw()
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
        if (options.backdrop.isCoordinatesDependent) invalidateDraw()
    }

    override fun onDetach() {
        releaseResources()
        coordinates = null
        outline = null
    }

    override fun ContentDrawScope.draw() {
        val ready = options.enabled && options.backdrop.isReady &&
            (!options.backdrop.isCoordinatesDependent || coordinates?.isAttached == true)
        if (!canDrawRuntimeShaders() || !ready || size.width < 1f || size.height < 1f ||
            size.width > MAX_LAYER_EDGE || size.height > MAX_LAYER_EDGE
        ) {
            if (primary != null) releaseResources()
            if (options.fallbackColor.isSpecified || options.onDrawFallback != null) {
                withSurfaceClip {
                    if (options.fallbackColor.isSpecified) drawRect(options.fallbackColor)
                    options.onDrawFallback?.invoke(this)
                }
            }
            drawContent()
            return
        }

        val alpha = options.surfaceAlpha?.invoke(this)?.coerceIn(0f, 1f) ?: 1f
        if (alpha <= 0f) {
            if (primary != null) releaseResources()
            if (!options.fadeContent) drawContent()
            return
        }
        drawScope.size = size
        drawScope.density = density
        drawScope.fontScale = fontScale
        val shaders = currentValueOf(LocalColorOsShaderCache)
            ?: localShaderCache ?: ColorOsShaderCache().also { localShaderCache = it }
        val passedLayerBlock = consumerLayerBlock()
        withSurfaceClip {
            val canvas = drawContext.canvas
            if (alpha < 1f) {
                val paint = alphaPaint ?: Paint().also { alphaPaint = it }
                paint.alpha = alpha
                canvas.saveLayer(surfaceBounds, paint)
            }
            try {
                drawEffects(shaders, passedLayerBlock)
                options.onDrawSurface?.invoke(this)
                if (options.fadeContent) drawContent()
            } finally {
                if (alpha < 1f) canvas.restore()
            }
        }
        if (!options.fadeContent) drawContent()
    }

    private inline fun DrawScope.withSurfaceClip(draw: () -> Unit) {
        if (outline == null || outlineSize != size || outlineDensity != density || outlineDirection != layoutDirection) {
            outline = options.shape.createOutline(size, layoutDirection, this)
            outlineSize = size
            outlineDensity = density
            outlineDirection = layoutDirection
            surfaceBounds = Rect(Offset.Zero, size)
        }
        val canvas = drawContext.canvas
        canvas.save()
        try {
            when (val current = outline) {
                is Outline.Rectangle -> canvas.clipRect(current.rect)
                is Outline.Rounded -> clipRoundRect(current)
                is Outline.Generic -> canvas.clipPath(current.path)
                null -> Unit
            }
            draw()
        } finally {
            canvas.restore()
        }
    }

    private var clippedRoundOutline: Outline.Rounded? = null
    private var roundedPath: androidx.compose.ui.graphics.Path? = null
    private fun DrawScope.clipRoundRect(outline: Outline.Rounded) {
        val path = roundedPath ?: androidx.compose.ui.graphics.Path().also { roundedPath = it }
        if (clippedRoundOutline !== outline) {
            path.reset()
            path.addRoundRect(outline.roundRect)
            clippedRoundOutline = outline
        }
        drawContext.canvas.clipPath(path)
    }

    // A transformed consumer cancels scale at display resolution, rather than resampling its
    // half-size source every animation tick. Rotation keeps the reference record-space inverse.
    private fun consumerLayerBlock(): InverseLayerScope? {
        val block = options.layerBlock ?: return null
        val inverse = inverseCapture ?: InverseLayerScope().also { inverseCapture = it }
        inverse.reset()
        inverse.size = drawScope.size
        inverse.density = drawScope.density
        inverse.fontScale = drawScope.fontScale
        inverse.block()
        return inverse
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun DrawScope.drawEffects(shaders: ColorOsShaderCache, consumer: InverseLayerScope?) {
        val fx = options.effects
        val sigmaX = fx.radiusX * BLUR_RADIUS_TO_SIGMA
        val sigmaY = fx.radiusY * BLUR_RADIUS_TO_SIGMA
        val gradient = fx.gradient?.takeIf { sigmaX > 0f || sigmaY > 0f }
        val sigma = maxOf(sigmaX, sigmaY)
        val primary = primary ?: Level().also { primary = it }
        if (gradient != null) {
            releaseSecondary()
            val factor = progressiveScale(sigma)
            val displayScale = compensateScale(factor, consumer)
            val pad = padding(factor, true, allowBoundsClamp = false)
            renderLevel(primary, shaders, factor, pad, sigmaX, sigmaY, gradient, displayScale)
            if (factor > 1) drawSharp(shaders, gradient, sigmaX, sigmaY, factor) else releaseSharp()
            return
        }
        releaseSharp()
        val bracket = computeDownScaleBlend(sigma)
        val mainFactor = 1 shl bracket.expLo
        val mainCompensate = compensateScale(mainFactor, consumer)
        val padded = sigma > 0f
        renderLevel(primary, shaders, mainFactor, padding(mainFactor, padded, allowBoundsClamp = true), sigmaX, sigmaY, null, mainCompensate)
        if (bracket.expLo == bracket.expHi || bracket.blend <= 0.001f) {
            releaseSecondary()
            return
        }
        val secondary = secondary ?: Level().also { secondary = it }
        val factor = 1 shl bracket.expHi
        val pad = padding(factor, padded, allowBoundsClamp = true)
        val blend = crossfade ?: requireGraphicsContext().createGraphicsLayer().also { crossfade = it }
        val comp = compensateScale(factor, consumer)
        recordLayer(requireDensity(), blend, componentExtent()) {
            renderLevel(secondary, shaders, factor, pad, sigmaX, sigmaY, null, comp)
        }
        blend.alpha = bracket.blend
        drawLayer(blend)
    }

    private fun compensateScale(factor: Int, consumer: InverseLayerScope?): Boolean = factor > 1 && consumer != null &&
        consumer.rotationZ == 0f && consumer.rotationX == 0f && consumer.rotationY == 0f &&
        consumer.scaleX.isFinite() && consumer.scaleY.isFinite() && consumer.scaleX != 0f && consumer.scaleY != 0f &&
        (consumer.scaleX != 1f || consumer.scaleY != 1f)

    private fun DrawScope.padding(factor: Int, padded: Boolean, allowBoundsClamp: Boolean): SamplePadding {
        if (!padded) return SamplePadding.Zero
        val reach = BLUR_KERNEL_REACH * factor
        if (!allowBoundsClamp || options.layerBlock != null) return SamplePadding.uniform(reach)
        val bounds = options.backdrop.backdropBoundsInWindow ?: return SamplePadding.uniform(reach)
        val coordinates = coordinates?.takeIf { it.isAttached } ?: return SamplePadding.uniform(reach)
        val consumer = coordinates.positionInWindow()
        if (!consumer.isSpecified || !consumer.x.isFinite() || !consumer.y.isFinite()) return SamplePadding.uniform(reach)
        if (consumer.x - bounds.left >= reach && consumer.y - bounds.top >= reach &&
            bounds.right - consumer.x - drawScope.size.width >= reach && bounds.bottom - consumer.y - drawScope.size.height >= reach
        ) return SamplePadding.uniform(reach)
        // Ancestor motion can apply a transform without this node's own layerBlock (popup/menu
        // placement). Do not clamp the source window margin using untransformed local dimensions.
        val farCorner = coordinates.localToWindow(Offset(drawScope.size.width, drawScope.size.height))
        if (!farCorner.isSpecified || kotlin.math.abs(farCorner.x - consumer.x - drawScope.size.width) >= 0.5f ||
            kotlin.math.abs(farCorner.y - consumer.y - drawScope.size.height) >= 0.5f
        ) return SamplePadding.uniform(reach)
        return boundedPadding(bounds, consumer, drawScope.size, factor)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun DrawScope.renderLevel(
        level: Level,
        shaders: ColorOsShaderCache,
        factor: Int,
        pad: SamplePadding,
        sigmaX: Float,
        sigmaY: Float,
        gradient: ProgressiveBlur?,
        compensate: Boolean,
    ) {
        val component = componentExtent()
        val full = paddedBackdropExtent(component, pad, factor)
        val texture = backdropTextureSize(full.width, full.height, factor)
        val fx = options.effects
        val filtered = level.main ?: requireGraphicsContext().createGraphicsLayer().also { level.main = it }
        if (level.effects != fx || level.factor != factor || level.component != component || level.padding != pad) {
            val blur = if (gradient == null) {
                val work = scratch ?: BlurScratch().also { scratch = it }
                work.effect(shaders, sigmaX, sigmaY, factor, texture)
            } else {
                val band = progressiveBand(gradient, component.width.toFloat(), component.height.toFloat())
                    .localTo(-pad.left.toFloat(), -pad.top.toFloat(), factor)
                progressiveStack(shaders, sigmaX, sigmaY, factor, band)
            }
            filtered.renderEffect = blur.followedBy(finish.effect(fx, shaders))
                .followedBy(if (factor == 1) level.noiseEffect(shaders, fx.dither) else null)
            level.effects = fx
            level.factor = factor
            level.component = component
            level.padding = pad
        }
        val sampleFactor = if (factor == 1) 1 else 2
        val recordSize = backdropTextureSize(full.width, full.height, sampleFactor)
        val source = if (factor > 2) level.cascade(0) else filtered
        val layerBlock = options.layerBlock.takeUnless { compensate }
        recordLayer(requireDensity(), source, recordSize) {
            translate(pad.left.toFloat() / sampleFactor, pad.top.toFloat() / sampleFactor) {
                with(options.backdrop) { drawBackdrop(drawScope, coordinates, layerBlock, sampleFactor) }
            }
        }
        val residualX = if (factor == 1) 0f else options.backdrop.offsetResidualX
        val residualY = if (factor == 1) 0f else options.backdrop.offsetResidualY
        if (factor > 2) {
            val intermediate = if (factor == 16) level.cascade(1) else filtered
            val firstStep = if (factor == 4) 2 else 4
            val midSize = backdropTextureSize(recordSize.width, recordSize.height, firstStep)
            downsample(level, 0, source, recordSize, intermediate, midSize, firstStep, shaders)
            if (factor == 16) downsample(level, 1, intermediate, midSize, filtered, texture, 2, shaders)
        }
        level.trimCascades(if (factor == 16) 2 else if (factor > 2) 1 else 0)

        val consumer = inverseCapture
        val invX = if (compensate && consumer != null) 1f / consumer.scaleX else 1f
        val invY = if (compensate && consumer != null) 1f / consumer.scaleY else 1f
        if (factor > 1 && fx.dither > 0f) {
            val noise = level.noiseLayer ?: requireGraphicsContext().createGraphicsLayer().also { level.noiseLayer = it }
            // Only the visible component needs the full-res pass (never its kernel padding).
            // Draw the compensation into it, so the noise isn't block-sized after scaling.
            recordLayer(requireDensity(), noise, component) {
                drawFiltered(filtered, pad, residualX, residualY, factor, invX, invY)
            }
            noise.renderEffect = level.noiseEffect(shaders, fx.dither)
            drawLayer(noise)
        } else {
            level.releaseNoiseLayer()
            drawFiltered(filtered, pad, residualX, residualY, factor, invX, invY)
        }
    }

    private fun DrawScope.drawFiltered(layer: GraphicsLayer, pad: SamplePadding, rx: Float, ry: Float, factor: Int, invX: Float, invY: Float) {
        withTransform({
            if (invX != 1f || invY != 1f) scale(invX, invY, Offset.Zero)
            translate(-pad.left - rx, -pad.top - ry)
            if (factor > 1) scale(factor.toFloat(), factor.toFloat(), Offset.Zero)
        }) { drawLayer(layer) }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun DrawScope.downsample(
        level: Level, index: Int, source: GraphicsLayer, sourceExtent: IntSize, target: GraphicsLayer,
        targetExtent: IntSize, factor: Int, shaders: ColorOsShaderCache,
    ) {
        val slot = level.boxFilters[index]
        if (slot.size != sourceExtent || slot.factor != factor || slot.effect == null) {
            slot.size = sourceExtent
            slot.factor = factor
            slot.effect = shaders.effect(if (factor == 2) DOWNSAMPLE_2X_SHADER else DOWNSAMPLE_4X_SHADER) {
                set("maxCoord", sourceExtent.width - 0.5f, sourceExtent.height - 0.5f)
            }
        }
        // The target's display list refers to this layer by reference, not by snapshot. Keep the
        // box effect attached; clearing it after recording silently disables the cascade on HWUI.
        source.renderEffect = slot.effect
        recordLayer(requireDensity(), target, targetExtent) {
            scale(1f / factor, 1f / factor, Offset.Zero) { drawLayer(source) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun DrawScope.drawSharp(shaders: ColorOsShaderCache, ramp: ProgressiveBlur, sigmaX: Float, sigmaY: Float, factor: Int) {
        val key = SharpKey(ramp, drawScope.size, sigmaX, sigmaY, factor)
        var plan = sharpPlan
        if (plan?.key != key) {
            val xRadius = sharpLoopRadius(sigmaX, factor)
            val yRadius = sharpLoopRadius(sigmaY, factor)
            val band = progressiveBand(ramp, drawScope.size.width, drawScope.size.height)
            val bounds = sharpBandBounds(band, drawScope.size.width, drawScope.size.height,
                margin = (progressiveLoopTapBound(maxOf(xRadius, yRadius)) + 1).toFloat())
            plan = if (bounds == null || bounds.width < 1f || bounds.height < 1f) {
                SharpPlan(key, 0f, 0f, IntSize.Zero, null)
            } else {
                val left = floor(bounds.left)
                val top = floor(bounds.top)
                val extent = IntSize((ceil(bounds.right) - left).toInt(), (ceil(bounds.bottom) - top).toInt())
                SharpPlan(key, left, top, extent, progressiveSharpEffect(shaders, xRadius, yRadius, band.localTo(left, top, 1), extent))
            }
            sharpPlan = plan
        }
        val effect = plan.effect ?: return
        val layer = sharpLayer ?: requireGraphicsContext().createGraphicsLayer().also { sharpLayer = it }
        recordLayer(requireDensity(), layer, plan.extent) {
            translate(-plan.left, -plan.top) {
                with(options.backdrop) { drawBackdrop(drawScope, coordinates, options.layerBlock, 1) }
            }
        }
        layer.renderEffect = effect
        translate(plan.left, plan.top) { drawLayer(layer) }
    }

    private fun componentExtent() = IntSize(drawScope.size.width.toInt(), drawScope.size.height.toInt())

    private fun release(layer: GraphicsLayer?) {
        if (layer != null) requireGraphicsContext().releaseGraphicsLayer(layer)
    }

    private fun releaseSecondary() {
        secondary?.releaseAll()
        secondary = null
        release(crossfade)
        crossfade = null
    }

    private fun releaseSharp() {
        release(sharpLayer)
        sharpLayer = null
        sharpPlan = null
    }

    private fun releaseResources() {
        primary?.releaseAll()
        primary = null
        releaseSecondary()
        releaseSharp()
        finish.clear()
        scratch = null
        localShaderCache = null
    }

    private class BoxFilter {
        var size = IntSize.Zero
        var factor = 0
        var effect: RenderEffect? = null
    }

    private inner class Level {
        var effects: BackdropEffects? = null
        var factor = 0
        var component = IntSize.Zero
        var padding = SamplePadding.Zero
        var main: GraphicsLayer? = null
        var noiseLayer: GraphicsLayer? = null
        private val cascades = arrayOfNulls<GraphicsLayer>(2)
        val boxFilters = Array(2) { BoxFilter() }
        private var noiseCoefficient = 0f
        private var noise: RenderEffect? = null

        fun cascade(index: Int) = cascades[index]
            ?: requireGraphicsContext().createGraphicsLayer().also { cascades[index] = it }

        fun trimCascades(keep: Int) {
            for (i in keep until cascades.size) {
                release(cascades[i])
                cascades[i] = null
                boxFilters[i].effect = null
            }
        }

        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        fun noiseEffect(shaders: ColorOsShaderCache, coefficient: Float): RenderEffect? {
            if (coefficient == noiseCoefficient) return noise
            noiseCoefficient = coefficient
            noise = if (coefficient > 0f) shaders.effect(NOISE_DITHER_SHADER) { set("noise_coeff", coefficient) } else null
            return noise
        }

        fun releaseNoiseLayer() {
            release(noiseLayer)
            noiseLayer = null
        }

        fun releaseAll() {
            release(main)
            trimCascades(0)
            releaseNoiseLayer()
        }
    }

    private data class SharpKey(val gradient: ProgressiveBlur, val size: Size, val sigmaX: Float, val sigmaY: Float, val factor: Int)
    private data class SharpPlan(val key: SharpKey, val left: Float, val top: Float, val extent: IntSize, val effect: RenderEffect?)

    private companion object {
        const val MAX_LAYER_EDGE = 8192f
    }
}

// A floor-rounded cascade otherwise loses the last partial texel at right/bottom when a
// consumer is flush with its bounded source. Round up only the extent, not the sample origin.
internal fun paddedBackdropExtent(size: IntSize, pad: SamplePadding, factor: Int): IntSize {
    fun up(px: Int) = (px + factor - 1) / factor * factor
    return IntSize(up(size.width + pad.left + pad.right), up(size.height + pad.top + pad.bottom))
}

internal data class SamplePadding(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    companion object {
        val Zero = uniform(0)
        fun uniform(px: Int) = SamplePadding(px, px, px, px)
    }
}

/** Round the source margins down to whole texels at the final scale (interior keeps the full kernel). */
internal fun boundedPadding(source: Rect, consumer: Offset, size: Size, factor: Int): SamplePadding {
    val cap = BLUR_KERNEL_REACH * factor
    val step = factor
    fun pad(distance: Float) = if (distance.isFinite()) distance.toInt().coerceIn(0, cap) / step * step else cap
    return SamplePadding(
        pad(consumer.x - source.left), pad(consumer.y - source.top),
        pad(source.right - consumer.x - size.width), pad(source.bottom - consumer.y - size.height),
    )
}
