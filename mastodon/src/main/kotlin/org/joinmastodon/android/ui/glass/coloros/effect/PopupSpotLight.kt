// Copyright 2026, compose-coui-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Touch animation from COUI 2a6ac5478295fee5f086f66da18f5ef770dd430f, coui-ui/basic/PopupMaterial.kt.

package org.joinmastodon.android.ui.glass.coloros.effect

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.channels.Channel
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One `COUISpringAnimation` value (`COUISpringForce`: damping ratio `1 - bounce`, natural frequency
 * `2π / response`), stepped with the exact damped-oscillator solution so a moving target can be
 * retargeted every event without restarting anything (`animateToFinalPosition`).
 */
private class PopupSpring(private val epsilon: Float) {
    var value = 0f
    var velocity = 0f
    var target = 0f
    private var omega = 0f
    private var zeta = 1f

    fun configure(response: Float, bounce: Float) {
        omega = 2f * PI.toFloat() / response
        zeta = (1f - bounce).coerceIn(0.01f, 1f)
    }

    fun snap(to: Float) {
        value = to
        target = to
        velocity = 0f
    }

    val isSettled: Boolean
        get() = abs(value - target) < epsilon && abs(velocity) < epsilon * 62.5f

    /** Advances by [dt] seconds; settles exactly on [target] once within [epsilon]. */
    fun step(dt: Float) {
        if (dt <= 0f) return
        val d0 = value - target
        val v0 = velocity
        if (zeta >= 1f) {
            val b = v0 + omega * d0
            val e = exp(-omega * dt)
            value = target + (d0 + b * dt) * e
            velocity = (b - omega * (d0 + b * dt)) * e
        } else {
            val wd = omega * sqrt(1f - zeta * zeta)
            val b = (v0 + zeta * omega * d0) / wd
            val e = exp(-zeta * omega * dt)
            val c = cos(wd * dt)
            val s = sin(wd * dt)
            value = target + e * (d0 * c + b * s)
            velocity = e * ((b * wd - zeta * omega * d0) * c - (d0 * wd + zeta * omega * b) * s)
        }
        if (isSettled) snap(target)
    }
}

/**
 * The touch spotlight of a COUI 17 popup panel, `COUISpotLightEffectDrawable` +
 * `COUISpotLightEffect` with `TYPE_TRANSLUCENT_LARGE_1`:
 * - **Glow** (DOWN): the progress springs to 1 on bounce 0 / response 0.15.
 * - **Follow** (MOVE): while lit, the light chases the finger on two bounce 0.15 / response 0.35
 *   springs (`mFollowHandX/YAnimation`, retargeted per event); while dark it jumps there.
 * - **Extinguish** (UP / CANCEL / `clearSpotLightState`): the progress springs to 0 on bounce 0 /
 *   response 0.4 while the radius spreads by `2 · endRadius · (1 - progress)`; reaching 0 snaps the
 *   follow springs to their target.
 *
 * The springs are stepped by one frame loop ([run]) that sleeps while everything is at rest, so an
 * event costs a few field writes and no coroutine or allocation. Positions are in the panel's own
 * pixels, as the drawable's bounds are the whole panel (`RoundFrameLayout.onSizeChanged`).
 */
@Stable
internal class PopupSpotLight {
    /** Glow progress, 0 (dark) → 1 (lit). */
    var progress: Float by mutableFloatStateOf(0f)
        private set
    var x: Float by mutableFloatStateOf(0f)
        private set
    var y: Float by mutableFloatStateOf(0f)
        private set

    /** Whether the light is going out (`mIsExtinguishAnimation`): the radius then spreads. */
    var extinguishing: Boolean = false
        private set

    private val glow = PopupSpring(epsilon = 1e-4f)
    private val followX = PopupSpring(epsilon = 0.05f).apply { configure(FOLLOW_RESPONSE, FOLLOW_BOUNCE) }
    private val followY = PopupSpring(epsilon = 0.05f).apply { configure(FOLLOW_RESPONSE, FOLLOW_BOUNCE) }
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private val isAnimating: Boolean
        get() = !glow.isSettled || !followX.isSettled || !followY.isSettled

    /** `onTouchEvent(ACTION_DOWN)`: jump (or follow) to [position], then glow. */
    fun onDown(position: Offset) {
        setPosition(position)
        extinguishing = false
        glow.configure(GLOW_RESPONSE, 0f)
        glow.target = 1f
        wake.trySend(Unit)
    }

    /** `onTouchEvent(ACTION_MOVE)`. */
    fun onMove(position: Offset) = setPosition(position)

    /** `onTouchEvent(ACTION_UP)`: the light moves to the lift point, then goes out. */
    fun onUp(position: Offset) {
        setPosition(position)
        extinguish()
    }

    /** `extinguish()` / `clearSpotLightState()`. */
    fun extinguish() {
        if (glow.target == 0f && glow.value == 0f) return
        extinguishing = true
        glow.configure(EXTINGUISH_RESPONSE, 0f)
        glow.target = 0f
        wake.trySend(Unit)
    }

    /** `cancel()`: drops the light at once, e.g. when the panel leaves. */
    fun cancel() {
        glow.snap(0f)
        followX.snap(followX.target)
        followY.snap(followY.target)
        extinguishing = false
        progress = 0f
        x = followX.value
        y = followY.value
    }

    /** `COUISpotLightEffect.setLightPosition`: animated while lit, immediate while dark. */
    private fun setPosition(position: Offset) {
        if (glow.value != 0f) {
            followX.target = position.x
            followY.target = position.y
            wake.trySend(Unit)
        } else {
            followX.snap(position.x)
            followY.snap(position.y)
            x = position.x
            y = position.y
        }
    }

    /** The frame loop; runs for the lifetime of the panel. */
    suspend fun run() {
        while (true) {
            wake.receive()
            var last = -1L
            while (isAnimating) {
                withFrameNanos { now ->
                    val dt = if (last < 0L) 0f else (now - last) / 1_000_000_000f
                    last = now
                    glow.step(dt)
                    followX.step(dt)
                    followY.step(dt)
                    if (glow.value <= 0f && glow.target == 0f) {
                        // setProgress(0): the follow springs skip to their end.
                        glow.snap(0f)
                        followX.snap(followX.target)
                        followY.snap(followY.target)
                        extinguishing = false
                    }
                    progress = glow.value.coerceIn(0f, 1f)
                    x = followX.value
                    y = followY.value
                }
            }
        }
    }

    private companion object {
        const val GLOW_RESPONSE = 0.15f
        const val EXTINGUISH_RESPONSE = 0.4f
        const val FOLLOW_RESPONSE = 0.35f
        const val FOLLOW_BOUNCE = 0.15f
    }
}
