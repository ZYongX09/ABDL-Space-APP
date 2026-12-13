// Copyright 2026, compose-coui-ui contributors
// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android adaptation of COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-blur/LayerBackdropModifier.kt.

package org.joinmastodon.android.ui.glass.coloros.blur

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import org.joinmastodon.android.ui.glass.coloros.blur.internal.recordContentLayer
import org.joinmastodon.android.ui.glass.coloros.shader.canDrawRuntimeShaders

/** Captures the source on hardware only; neither software drawing nor old Android records it. */
fun Modifier.layerBackdrop(backdrop: LayerBackdrop): Modifier = this then LayerBackdropElement(backdrop)

private data class LayerBackdropElement(val backdrop: LayerBackdrop) : ModifierNodeElement<LayerBackdropNode>() {
    override fun create() = LayerBackdropNode(backdrop)
    override fun update(node: LayerBackdropNode) = node.updateBackdrop(backdrop)
    override fun InspectorInfo.inspectableProperties() { name = "colorOsLayerBackdrop" }
}

private class LayerBackdropNode(private var backdrop: LayerBackdrop) : Modifier.Node(),
    DrawModifierNode, GlobalPositionAwareModifierNode {
    private var coordinates: LayoutCoordinates? = null
    private val contentOnly: ContentDrawScope.() -> Unit = { drawContent() }
    private val sampleContent: ContentDrawScope.() -> Unit = { backdrop.onDraw(this) }

    fun updateBackdrop(newBackdrop: LayerBackdrop) {
        if (backdrop === newBackdrop) return
        clearBackdrop()
        backdrop = newBackdrop
        backdrop.layerCoordinates = coordinates
        invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        if (!canDrawRuntimeShaders() || size.width < 1f || size.height < 1f) {
            drawContent()
            return
        }
        val layer = backdrop.graphicsLayer
        if (backdrop.drawsUnmodifiedContent()) {
            recordContentLayer(layer, contentOnly)
            drawLayer(layer)
        } else {
            drawContent()
            recordContentLayer(layer, sampleContent)
        }
        backdrop.hasRecording = true
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
        backdrop.layerCoordinates = coordinates.takeIf { it.isAttached }
    }

    private fun clearBackdrop() {
        backdrop.hasRecording = false
        backdrop.layerCoordinates = null
    }

    override fun onDetach() {
        clearBackdrop()
        coordinates = null
    }
}
