package app.painter.studio

import app.painter.core.stroke.BrushResources

/** Caller synchronizes access; weights include a minimum entry cost to bound empty resources too. */
internal class ResourceLru<K, V>(private val budget: Long, private val weigh: (V) -> Long) {
    private class Entry<V>(val value: V, val bytes: Long)
    private val entries = LinkedHashMap<K, Entry<V>>(16, 0.75f, true)
    internal var bytes = 0L
        private set
    internal val size: Int get() = entries.size

    init { require(budget >= 0L) }

    operator fun get(key: K): V? = entries[key]?.value

    fun getOrPut(key: K, load: () -> V): V {
        entries[key]?.let { return it.value }
        return load().also { put(key, it) }
    }

    fun put(key: K, value: V) {
        val weight = weigh(value).coerceAtLeast(1024L)
        entries.remove(key)?.let { bytes -= it.bytes }
        // A single large image must never evict the entire useful working set.
        if (weight > budget) return
        val oldest = entries.entries.iterator()
        while (bytes > budget - weight && oldest.hasNext()) {
            bytes -= oldest.next().value.bytes
            oldest.remove()
        }
        entries[key] = Entry(value, weight)
        bytes += weight
    }

    fun clear() {
        entries.clear()
        bytes = 0L
    }
}

/** Reserves room for lazy softness pyramids, not only the levels already built. */
internal fun resourceBytes(resources: BrushResources): Long {
    // Head: retained RGBA source, float mask+RGBA, eight softness pyramids and mips.
    // A mip chain may approach twice the base area for very narrow images. Include array overhead.
    fun head(width: Int, height: Int) = width.toLong() * height * 352L + 4096L
    val h = resources.head?.let { head(it.width, it.height) } ?: 0L
    val p = resources.particle?.let { head(it.width, it.height) } ?: 0L
    // Texture: retained RGBA source plus raw and softened float planes.
    val t = resources.texture?.let { it.width.toLong() * it.height * 12L + 4096L } ?: 0L
    return h + p + t + 1024L
}
