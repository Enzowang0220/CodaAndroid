// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import java.util.WeakHashMap

/**
 * Pure-JVM, lock-light LRU cache safe in both Android runtime and unmocked JVM unit tests
 * (unlike android.util.LruCache, which throws NotMocked in unit tests).
 */
internal class FastLruCache<K : Any, V : Any>(private val maxEntries: Int, clearOnLowMemory: Boolean = false) {
    private val map = object : LinkedHashMap<K, V>(minOf(maxEntries, 64), 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > maxEntries
    }

    init {
        if (clearOnLowMemory) synchronized(reclaimable) { reclaimable[this] = Unit }
    }

    companion object {
        // Register only memoized values that are safe to recompute. A trim must
        // neither initialize unused caches nor extend a screen's lifetime.
        private val reclaimable = WeakHashMap<FastLruCache<*, *>, Unit>()

        fun clearRecomputable() {
            val caches = synchronized(reclaimable) { reclaimable.keys.toTypedArray() }
            for (cache in caches) cache.clear()
        }
    }

    @Synchronized
    operator fun get(key: K): V? = map[key]

    @Synchronized
    fun put(key: K, value: V) {
        map[key] = value
    }

    operator fun set(key: K, value: V) = put(key, value)

    inline fun getOrPut(key: K, compute: () -> V): V {
        get(key)?.let { return it }
        val computed = compute()
        put(key, computed)
        return computed
    }

    @Synchronized
    fun remove(key: K): V? = map.remove(key)

    @Synchronized
    fun clear() = map.clear()
}
