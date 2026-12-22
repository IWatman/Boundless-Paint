package app.painter.studio

import app.painter.core.raster.MaskGrid
import app.painter.core.raster.MaskTile
import app.painter.core.raster.TileKey
import app.painter.core.select.MaskOps
import app.painter.ui.studio.RectUi
import app.painter.ui.studio.StudioUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Call on Main, which owns the mutable selection mask. */
internal class SelectionPresenter(
    private val _state: MutableStateFlow<StudioUiState>,
    private val viewModelScope: CoroutineScope,
) {
    private var contourJob: Job? = null
    private var contourRev = 0L
    private var contourSig: Signature? = null
    private data class TileStamp(val key: TileKey, val version: Long, val tile: MaskTile)
    private data class Signature(val width: Int, val height: Int, val default: Byte, val tiles: List<TileStamp>)

    fun refresh(coverage: MaskGrid?) {
        val sig = coverage?.let(::selectionFingerprint)
        if (sig == contourSig && _state.value.hasSelection == (coverage != null)) return
        contourSig = sig
        val revision = ++contourRev
        contourJob?.cancel()
        contourJob = null
        val bounds = coverage?.bounds()
        _state.update {
            it.copy(
                hasSelection = coverage != null,
                selectionBounds = bounds?.let { r ->
                    RectUi(r.x0.toFloat(), r.y0.toFloat(), r.x1.toFloat(), r.y1.toFloat())
                },
                selectionContour = null,
            )
        }
        if (coverage == null || sig == null) return
        contourJob = viewModelScope.launch {
            val parts = ArrayList<FloatArray>()
            val keys = sig.tiles.map { it.key }.filter { coverage.isInBounds(it.tx, it.ty) }
            for (batch in keys.chunked(8)) {
                if (!isActive || revision != contourRev) return@launch
                // Selection strokes can mutate existing tiles. Snapshot a bounded batch on Main,
                // including the right and bottom neighbours sampled by marching squares.
                val snapshot = MaskGrid(sig.width, sig.height, sig.default)
                for (key in batch) {
                    for (dy in 0..1) for (dx in 0..1) {
                        val k = TileKey(key.tx + dx, key.ty + dy)
                        if (snapshot.get(k) == null) coverage.get(k)?.let { snapshot.put(k, it.copy()) }
                    }
                }
                withContext(Dispatchers.Default) {
                    for (key in batch) {
                        if (!isActive) break
                        val part = MaskOps.contour(snapshot, key)
                        if (part.isNotEmpty()) parts.add(part)
                    }
                }
            }
            val contours = withContext(Dispatchers.Default) {
                val flat = FloatArray(parts.sumOf { it.size })
                var at = 0
                for (part in parts) { part.copyInto(flat, at); at += part.size }
                chainSegments(flat)
            }
            if (revision != contourRev || selectionFingerprint(coverage) != sig) return@launch
            _state.update { it.copy(selectionContour = contours.takeIf { c -> c.isNotEmpty() }) }
        }
    }

    private fun selectionFingerprint(mask: MaskGrid): Signature = Signature(
        mask.width, mask.height, mask.defaultValue,
        mask.keys().sortedBy { it.packed }.mapNotNull { key ->
            mask.get(key)?.let { TileStamp(key, it.version, it) }
        },
    )

    private fun chainSegments(flat: FloatArray): List<FloatArray> {
        val n = flat.size / 4
        if (n == 0) return emptyList()
        val ids = HashMap<Long, Int>(n * 2)
        val xs = ArrayList<Float>(n * 2)
        val ys = ArrayList<Float>(n * 2)
        fun pointId(x: Float, y: Float): Int {
            val key = (x.toRawBits().toLong() shl 32) or (y.toRawBits().toLong() and 0xFFFF_FFFFL)
            ids[key]?.let { return it }
            xs.add(x)
            ys.add(y)
            val id = xs.size - 1
            ids[key] = id
            return id
        }
        val a = IntArray(n)
        val b = IntArray(n)
        val adj = HashMap<Int, MutableList<Int>>(n * 2)
        for (i in 0 until n) {
            a[i] = pointId(flat[i * 4], flat[i * 4 + 1])
            b[i] = pointId(flat[i * 4 + 2], flat[i * 4 + 3])
            adj.getOrPut(a[i]) { ArrayList(2) }.add(i)
            if (b[i] != a[i]) adj.getOrPut(b[i]) { ArrayList(2) }.add(i)
        }
        val used = BooleanArray(n)
        val out = ArrayList<FloatArray>()
        for (s in 0 until n) {
            if (used[s]) continue
            used[s] = true
            val fwd = ArrayList<Int>()
            fwd.add(a[s])
            fwd.add(b[s])
            while (true) {
                val tail = fwd[fwd.size - 1]
                val next = adj[tail].orEmpty().firstOrNull { !used[it] } ?: break
                used[next] = true
                fwd.add(if (a[next] == tail) b[next] else a[next])
            }
            val back = ArrayList<Int>()
            while (true) {
                val head = if (back.isEmpty()) fwd[0] else back[back.size - 1]
                val next = adj[head].orEmpty().firstOrNull { !used[it] } ?: break
                used[next] = true
                back.add(if (a[next] == head) b[next] else a[next])
            }
            val poly = FloatArray((fwd.size + back.size) * 2)
            var at = 0
            for (i in back.indices.reversed()) {
                poly[at++] = xs[back[i]]
                poly[at++] = ys[back[i]]
            }
            for (p in fwd) {
                poly[at++] = xs[p]
                poly[at++] = ys[p]
            }
            out.add(poly)
        }
        return out
    }
}
