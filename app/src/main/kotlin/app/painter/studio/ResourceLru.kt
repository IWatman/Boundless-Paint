package app.painter.studio

import app.painter.core.stroke.BrushResources
import app.painter.core.stroke.Brush
import app.painter.core.stroke.ResourceRefs
import app.painter.core.stroke.Curve
import app.painter.core.stroke.HeadImage
import java.util.concurrent.FutureTask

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
    fun head(image: HeadImage): Long {
        var w = image.width
        var h = image.height
        var levels = 0L
        while (true) {
            levels += w.toLong() * h
            if (w == 1 && h == 1) break
            w = (w / 2).coerceAtLeast(1)
            h = (h / 2).coerceAtLeast(1)
        }
        // The sharp pyramid shares its base with the decoded image's float planes.
        val source = image.width.toLong() * image.height * (if (image.colored) 4 else 1)
        return source + levels * 8 * (if (image.colored) 20 else 4) + 16384L
    }
    val h = resources.head?.let(::head) ?: 0L
    val p = resources.particle?.let(::head) ?: 0L
    // Texture: retained RGBA source plus raw and softened float planes.
    val t = resources.texture?.let { it.width.toLong() * it.height * 12L + 4096L } ?: 0L
    return h + p + t + 1024L
}

/** Matches the exact inputs of BrushResources.load. Quick size and opacity edits reuse images. */
private data class DecodeKey(
    val refs: ResourceRefs,
    val curve: Curve?,
    val invert: Boolean,
    val invertTexture: Boolean,
    val softness: Float,
)

internal class DecodedBrushCache(private val budget: Long, private val decode: (Brush) -> BrushResources) {
    private val cache = ResourceLru<DecodeKey, BrushResources>(budget, ::resourceBytes)
    private val pending = mutableMapOf<DecodeKey, FutureTask<BrushResources>>()

    fun get(brush: Brush): BrushResources {
        val refs = brush.resources
        if (refs.head == null && refs.texture == null && refs.particle == null) return BrushResources.EMPTY
        val head = brush.params.head
        val texture = brush.params.texture
        val key = DecodeKey(refs, head.curve, head.invert, texture?.invert ?: false, texture?.softness ?: 0f)
        val task = synchronized(this) {
            cache[key]?.let { return it }
            pending.getOrPut(key) { FutureTask { decode(brush) } }
        }
        // A prefetch and the first dab can share one decode. Never lock out unrelated hits.
        try {
            task.run()
            val value = task.get()
            synchronized(this) {
                if (pending[key] === task) {
                    pending.remove(key)
                    if (value !== BrushResources.EMPTY) cache.put(key, value)
                }
            }
            return value
        } finally {
            synchronized(this) { if (pending[key] === task) pending.remove(key) }
        }
    }

    @Synchronized fun clear() {
        cache.clear()
        pending.clear() // In-flight decodes may finish, but cannot republish invalidated assets.
    }
}
