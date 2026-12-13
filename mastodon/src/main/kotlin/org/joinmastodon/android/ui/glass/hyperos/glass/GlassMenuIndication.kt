// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0

package org.joinmastodon.android.ui.glass.hyperos.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The upstream Miuix press overlay with explicit alpha (not supported by Miuix 0.9.3). */
internal data class GlassMenuIndication(
    private val pressedColor: Color,
    private val hoverAlpha: Float = 0.08f,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Node(interactionSource, pressedColor, hoverAlpha)

    private class Node(
        private val interactionSource: InteractionSource,
        pressedColor: Color,
        private val hoverAlpha: Float,
    ) : Modifier.Node(), DrawModifierNode {
        private val color = pressedColor.copy(alpha = 1f)
        private val pressAlpha = pressedColor.alpha
        private val animatedAlpha = Animatable(0f)
        private var pressed = false
        private var hovered = false
        private var focused = false
        private var animationJob: Job? = null
        private var releaseJob: Job? = null

        override fun onAttach() {
            coroutineScope.launch {
                animatedAlpha.snapTo(0f)
                interactionSource.interactions.collect { interaction ->
                    val spring: SpringSpec<Float> = when (interaction) {
                        is PressInteraction.Press -> {
                            releaseJob?.cancel()
                            pressed = true
                            GlassMotion.pressDown()
                        }
                        is PressInteraction.Release -> {
                            if (pressed) {
                                releaseJob?.cancel()
                                releaseJob = launch {
                                    delay(200L)
                                    pressed = false
                                    animateOverlay(GlassMotion.pressUp())
                                }
                            }
                            return@collect
                        }
                        is PressInteraction.Cancel -> {
                            releaseJob?.cancel()
                            pressed = false
                            GlassMotion.pressUp()
                        }
                        is HoverInteraction.Enter -> {
                            hovered = true
                            GlassMotion.springOf(1f, 0.6f)
                        }
                        is HoverInteraction.Exit -> {
                            hovered = false
                            GlassMotion.springOf(0.96f, 0.2f)
                        }
                        is FocusInteraction.Focus -> {
                            focused = true
                            GlassMotion.springOf(1f, 0.6f)
                        }
                        is FocusInteraction.Unfocus -> {
                            focused = false
                            GlassMotion.springOf(0.96f, 0.2f)
                        }
                        else -> return@collect
                    }
                    animateOverlay(spring)
                }
            }
        }

        override fun onDetach() {
            releaseJob?.cancel()
            animationJob?.cancel()
            pressed = false
            hovered = false
            focused = false
        }

        private fun animateOverlay(spring: SpringSpec<Float>) {
            val alpha = (if (pressed) pressAlpha else 0f) +
                (if (hovered) hoverAlpha else 0f) + (if (focused) 0.08f else 0f)
            animationJob?.cancel()
            animationJob = coroutineScope.launch { animatedAlpha.animateTo(alpha.coerceIn(0f, 1f), spring) }
        }

        override fun ContentDrawScope.draw() {
            val alpha = animatedAlpha.value.coerceIn(0f, 1f)
            if (alpha > 0f) drawRect(color, alpha = alpha)
            drawContent()
        }
    }
}
