package app.painter.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream
import java.io.File

/** Cache values are borrowed by the UI and must never be recycled on eviction. */
internal class GalleryThumbnails {
    private val cache = ThumbnailReuse<ImageBitmap>(8L * 1024 * 1024, { bytes -> decode(bytes) }) {
        it.width.toLong() * it.height * 4L
    }

    fun get(file: File?): ImageBitmap? = file?.let { cache.get(it) }
    fun clear() = cache.clear()

    private fun decode(bytes: ByteArray): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w !in 1..16384 || h !in 1..16384) return null
        var sample = 1
        while ((w.toLong() + sample - 1) / sample > 512L ||
            (h.toLong() + sample - 1) / sample > 512L) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        if (bitmap.width > 512 || bitmap.height > 512) {
            bitmap.recycle()
            return null
        }
        return bitmap.asImageBitmap()
    }
}

/** Reads content on each request so same-path replacements with unchanged timestamps stay correct. */
internal class ThumbnailReuse<T : Any>(
    private val budget: Long,
    private val decode: (ByteArray) -> T?,
    private val weight: (T) -> Long,
) {
    private class Entry<T>(val bytes: ByteArray, val value: T, val weight: Long)
    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry<T>>(16, 0.75f, true)
    private var used = 0L
    private var generation = 0L

    fun get(file: File): T? {
        val epoch = synchronized(lock) { generation }
        val bytes = read(file) ?: return null
        val key = file.absolutePath
        synchronized(lock) {
            entries[key]?.let { if (it.bytes.contentEquals(bytes)) return it.value }
        }
        val value = decode(bytes) ?: return null
        val cost = bytes.size.toLong() + weight(value).coerceAtLeast(1024L)
        synchronized(lock) {
            // A trim while decoding must not refill the cache with that in-flight result.
            if (epoch != generation || cost > budget) return value
            entries.remove(key)?.let { used -= it.weight }
            val oldest = entries.entries.iterator()
            while ((used > budget - cost || entries.size >= 64) && oldest.hasNext()) {
                used -= oldest.next().value.weight
                oldest.remove()
            }
            entries[key] = Entry(bytes, value, cost)
            used += cost
        }
        return value
    }

    fun clear() = synchronized(lock) {
        generation++
        entries.clear()
        used = 0L
    }

    private fun read(file: File): ByteArray? = runCatching {
        if (!file.isFile || file.length() > MAX_COMPRESSED) return null
        file.inputStream().use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var count = 0
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                count += n
                if (count > MAX_COMPRESSED) return null
                output.write(buffer, 0, n)
            }
            output.toByteArray()
        }
    }.getOrNull()

    private companion object {
        const val MAX_COMPRESSED = 4 * 1024 * 1024
    }
}
