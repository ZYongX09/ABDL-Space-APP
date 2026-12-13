// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
// Android port of miuix d15a2e270566cab3c5348e2439f9404f3a00681a; merges common and Android declarations.

package org.joinmastodon.android.ui.glass.hyperos.material

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.referentialEqualityPolicy
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.internal.SynchronizedObject
import kotlinx.coroutines.internal.synchronized
import org.joinmastodon.android.ui.glass.hyperos.material.internal.InternalGraphicsResourceApi
import org.joinmastodon.android.ui.glass.hyperos.material.internal.graphicsResourceGeneration
import org.joinmastodon.android.ui.glass.hyperos.material.internal.graphicsResourcesResetOnResume
import java.lang.ref.WeakReference

/**
 * Cache for compiled [RuntimeShader] instances, avoiding recompilation each frame.
 */
interface RuntimeShaderCache {

    /**
     * Returns a cached [RuntimeShader] for the given [key], compiling from [string] if not yet cached.
     *
     * @param key The cache key identifying the compiled [RuntimeShader].
     * @param string The AGSL/SkSL shader source compiled on a cache miss.
     */
    fun obtainRuntimeShader(key: String, string: String): RuntimeShader
}

/**
 * CompositionLocal providing a shared [RuntimeShaderCache] within the composition tree.
 *
 * All backdrop effect scopes within the same composition share this cache,
 * avoiding redundant shader compilation while allowing the cache to be
 * garbage-collected when the composition is disposed.
 * After a graphics resource reset, backdrop effects and shader-backed squircles use a
 * Miuix-managed replacement for each custom cache previously used by them.
 */
val LocalRuntimeShaderCache = compositionLocalOf<RuntimeShaderCache>(referentialEqualityPolicy()) {
    DefaultRuntimeShaderCache()
}

/** Internal implementation shared by Miuix backdrop effects. */
@InternalGraphicsResourceApi
fun RuntimeShaderCache.forBackdropEffects(): RuntimeShaderCache = forGraphicsResources()

/** Uses the provided cache until its graphics resources become stale. */
@InternalGraphicsResourceApi
fun RuntimeShaderCache.forGraphicsResources(): RuntimeShaderCache = if (this is DefaultRuntimeShaderCache) this else graphicsResourceCacheFor(this)

@OptIn(InternalGraphicsResourceApi::class)
internal fun graphicsResourceCacheFor(cache: RuntimeShaderCache): RuntimeShaderCache = if (graphicsResourcesResetOnResume) {
    GraphicsResourceShaderCaches.cacheFor(cache)
} else {
    cache
}

@OptIn(InternalGraphicsResourceApi::class)
private object GraphicsResourceShaderCaches {
    private val entries = mutableListOf<Entry>()

    @Synchronized
    fun cacheFor(cache: RuntimeShaderCache): RuntimeShaderCache {
        var match: Entry? = null
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val original = entry.original.get()
            if (original == null) {
                iterator.remove()
            } else if (original === cache) {
                match = entry
            }
        }
        val entry = match ?: Entry(WeakReference(cache), graphicsResourceGeneration).also { entries.add(it) }
        return entry.boundCache?.get() ?: BoundCache(cache, entry.generation).also {
            entry.boundCache = WeakReference(it)
        }
    }

    private class Entry(val original: WeakReference<RuntimeShaderCache>, val generation: Long) {
        // Consumers own the wrapper and its replacement. The registry only remembers the original generation.
        var boundCache: WeakReference<BoundCache>? = null
    }

    private class BoundCache(val original: RuntimeShaderCache, val generation: Long) : RuntimeShaderCache {
        private val replacement by lazy { ReplacementCache() }

        override fun obtainRuntimeShader(key: String, string: String): RuntimeShader {
            val cache = if (generation == graphicsResourceGeneration) original else replacement
            return cache.obtainRuntimeShader(key, string)
        }
    }
}

@OptIn(InternalGraphicsResourceApi::class)
private class ReplacementCache : RuntimeShaderCache {
    private val shaders = mutableMapOf<String, MutableMap<String, RuntimeShader>>()
    private var generation = graphicsResourceGeneration

    @Synchronized
    override fun obtainRuntimeShader(key: String, string: String): RuntimeShader {
        val currentGeneration = graphicsResourceGeneration
        if (generation != currentGeneration) {
            shaders.clear()
            generation = currentGeneration
        }
        return shaders.getOrPut(key) { mutableMapOf() }.getOrPut(string) { RuntimeShader(string) }
    }
}

@OptIn(InternalCoroutinesApi::class, InternalGraphicsResourceApi::class)
class DefaultRuntimeShaderCache : RuntimeShaderCache {

    private val lock = SynchronizedObject()
    private val runtimeShaders = mutableMapOf<String, RuntimeShader>()
    private var resetGeneration = 0L

    override fun obtainRuntimeShader(key: String, string: String): RuntimeShader = synchronized(lock) {
        // The registry keeps advancing while the host lives, including gaps with no nodes.
        invalidate(graphicsResourceGeneration)
        runtimeShaders.getOrPut(key) { RuntimeShader(string) }
    }

    private fun invalidate(generation: Long) {
        if (resetGeneration != generation) {
            runtimeShaders.clear()
            resetGeneration = generation
        }
    }
}
