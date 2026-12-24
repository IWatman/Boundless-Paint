package app.painter.render

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView
import android.view.KeyEvent
import android.view.MotionEvent
import app.painter.core.blend.BlendMode
import app.painter.core.doc.Document
import app.painter.core.raster.Tile
import app.painter.core.raster.TileGrid
import app.painter.core.raster.TileKey
import app.painter.core.stroke.StrokeEngine
import app.painter.studio.StylusSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * OpenGL ES 3 canvas: displays a [Document] with pan/zoom/rotate navigation and routes touch
 * input to [inputListener] in document pixel coordinates.
 *
 * All methods must be called on the main thread. The view never reads live tiles from the GL
 * thread: [invalidate] and [invalidateStroke] copy the affected tiles before returning.
 */
class CanvasView(context: Context) : GLSurfaceView(context) {

    /** Receives strokes and canvas gestures. */
    var inputListener: CanvasInputListener? = null

    /**
     * Stylus settings of the session (spec/tools/m2-brush.md §4.3): pen button assignments, the finger rule
     * and the palm mode. Set by the studio from its own settings flow; the router applies them per event.
     */
    var stylusSettings: StylusSettings
        get() = router.stylusSettings
        set(value) {
            router.stylusSettings = value
        }

    /** True when a finger double tap fits the canvas (view settings, spec/tools/m0-m1-tools.md T1). */
    var doubleTapFits: Boolean
        get() = router.doubleTapFits
        set(value) {
            router.doubleTapFits = value
        }

    private val _viewState = MutableStateFlow(ViewState(1f, 0f))

    /** Current zoom and rotation. */
    val viewState: StateFlow<ViewState> = _viewState.asStateFlow()

    private val transform = ViewTransform()
    private val pool = StagingPool()
    private val sync = DocumentSync(pool)

    internal fun previewFilter(layerId: String?, params: app.painter.core.filter.FilterParams?) {
        renderer.post { it.setFilterPreview(layerId, params) }
        requestRender()
    }

    internal fun releaseFreeBuffers() = pool.clearFree()

    private val renderer: CanvasRenderer
    private val router: GestureRouter
    private var fitPending = false

    private var previewLayerId: String? = null
    private var previewBuffer: TileGrid? = null
    // A worker can now own the old buffer. GL keeps the last immutable upload until publication.
    private var lastTipVisible = false
    private var wetEngine: StrokeEngine? = null

    fun freezePreview() {
        clearPreviewState()
        renderer.post { it.freezeWet() }
        requestRender()
    }

    /** Replace the held preview with the committed pixels in a single GL operation. */
    fun publishDryPreview(patch: app.painter.core.raster.TilePatch?) {
        val batch = patch?.let { sync.collect(it.layerId, it.after.keys) }
        renderer.post {
            it.releaseWet()
            if (batch != null) it.applyBatch(batch)
        }
        requestRender()
    }

    fun enableWetWorker(engine: StrokeEngine, executor: java.util.concurrent.Executor, kernel: app.painter.core.stroke.WetKernel) {
        engine.enableWetWorker(executor, pool::obtainWet, pool::release, kernel)
    }

    private var lastWetPack = -1L

    fun showWatercolor(engine: StrokeEngine, full: Boolean = false, eventMs: Long = -1L): Boolean {
        val id = previewLayerId ?: return false
        wetEngine = engine
        val uploads = ArrayList<TileUpload>()
        if (engine.hasWetWorker) {
            val now = android.os.SystemClock.uptimeMillis()
            // Keep the tip at display cadence when the simulation falls behind.
            val defer = !full && engine.pendingWetBatches > 3 && now - lastWetPack in 0..31
            val more = if (defer) true else {
                lastWetPack = now
                engine.pollWetFrame(full, now) { key, data ->
                    previewSent.add(key)
                    uploads.add(TileUpload(id, key.tx, key.ty, data))
                }
            }
            if (engine.hasWetWorker) {
                val trail = engine.wetTrail(now)
                if (uploads.isNotEmpty() || trail.isNotEmpty() || lastTipVisible) {
                    lastTipVisible = trail.isNotEmpty()
                    renderer.postPreview(id, uploads, wet = true, trail = trail, eventMs = eventMs)
                    requestRender()
                }
                return more || engine.needsWetAnimation
            }
            // closeWetInput packed the final deposits. A restored surface still needs all tiles.
            if (!full) {
                if (uploads.isNotEmpty() || lastTipVisible) {
                    lastTipVisible = false
                    renderer.postPreview(id, uploads, wet = true)
                    requestRender()
                }
                return false
            }
        }
        val more = engine.snapshotWatercolor(full) { k ->
            previewSent.add(k)
            pool.obtainWet().also { uploads.add(TileUpload(id, k.tx, k.ty, it)) }
        }
        val tip = engine.takeWetTip()
        if (uploads.isNotEmpty() || tip != null || lastTipVisible) {
            lastTipVisible = tip != null
            renderer.postPreview(id, uploads, wet = true, tip = tip, eventMs = eventMs)
            requestRender()
        }
        return more || engine.tipNeedsRefresh
    }

    private var previewSource: ((TileKey) -> Tile?)? = null
    private var previewErase = false
    private var previewOpacity = 1f
    private var previewBlend = BlendMode.NORMAL
    private var previewBlendStrength = 0f
    private val previewSent = HashSet<TileKey>()

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        preserveEGLContextOnPause = true
        renderer = CanvasRenderer(pool, object : CanvasRenderer.Callbacks {
            override fun onContextLost() { post { resyncAll() } }
            override fun requestRender() = this@CanvasView.requestRender()
        })
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        router = GestureRouter(this, object : GestureRouter.Host {
            override val listener: CanvasInputListener? get() = inputListener
            override val transform: ViewTransform get() = this@CanvasView.transform
            override fun onTransformChanged() = publishTransform()
            override fun requestFit() = fitToScreen()
        })
    }

    /** Shows [doc]; resets the preview and fits it to the view. */
    fun setDocument(doc: Document) {
        router.reset()
        sync.reset(doc)
        clearPreviewState()
        val w = doc.width
        val h = doc.height
        renderer.post { it.resetDocument(w, h) }
        postBatch(sync.collect(null, null))
        fitToScreen()
    }

    /**
     * Re-reads tiles of layer [layerId] (null = all layers) at [keys] (null = all tiles) and
     * node properties/structure. Changed tiles are copied immediately.
     */
    fun invalidate(layerId: String?, keys: Collection<TileKey>?) {
        postBatch(sync.collect(layerId, keys))
    }

    /**
     * Displays [buffer] (premultiplied stroke buffer) over layer [layerId] at [opacity], or as
     * an eraser mask when [erase]. [blend] with [blendStrength] is the brush blend mode of the buffered
     * stroke (spec/tools/m2-brush.md §1.7), so the preview matches the composite on pen-up. Pass
     * `buffer = null` to remove the preview.
     *
     * [tileSource] returns the pixels of one uploaded buffer tile: the engine's processed preview
     * ([StrokeEngine.previewTile], §1.7 wet edges and adhesion), so the rim and the build-up show live. It is
     * called on the main thread for every tile that is read, like the raw path; null uploads [buffer] as is.
     */
    fun setStrokePreview(
        layerId: String,
        buffer: TileGrid?,
        erase: Boolean,
        opacity: Float,
        blend: BlendMode = BlendMode.NORMAL,
        blendStrength: Float = 0f,
        tileSource: ((TileKey) -> Tile?)? = null,
    ) {
        if (buffer == null) {
            if (previewLayerId != null) {
                val dirty = keysToLongs(previewSent)
                clearPreviewState()
                renderer.post { it.applyPreview(null, false, 1f, true, emptyList(), dirty) }
                requestRender()
            }
            return
        }
        val replace = buffer !== previewBuffer || layerId != previewLayerId || tileSource !== previewSource
        previewLayerId = layerId
        previewErase = erase
        previewOpacity = opacity
        previewBlend = blend
        previewBlendStrength = blendStrength
        previewSource = tileSource
        val uploads = ArrayList<TileUpload>()
        val dirty: LongArray
        if (replace) {
            wetEngine = null
            lastWetPack = -1L
            val old = keysToLongs(previewSent)
            previewSent.clear()
            previewBuffer = buffer
            for ((k, t) in buffer.entries()) {
                if (!buffer.isInBounds(k.tx, k.ty)) continue
                uploads.add(previewUpload(layerId, k, tileSource?.invoke(k) ?: t, false))
                previewSent.add(k)
            }
            dirty = old + keysToLongs(previewSent)
        } else {
            dirty = keysToLongs(previewSent)
        }
        renderer.post { it.applyPreview(layerId, erase, opacity, replace, uploads, dirty, blend, blendStrength) }
        requestRender()
    }

    /**
     * Re-reads stroke-buffer tiles at [keys] after the stroke engine changed them. With a [previewSource] the
     * processed tiles are uploaded (§1.7 wet edges/adhesion) together with the eight neighbours of every key,
     * because the wet edge blur of a tile reads the buffer ring around it.
     */
    fun invalidateStroke(
        keys: Collection<TileKey>, eventMs: Long = -1L, reduced: Boolean = false,
        forecast: app.painter.core.stroke.WetTip? = null,
    ) {
        val buffer = previewBuffer ?: return
        val id = previewLayerId ?: return
        val source = previewSource
        val pending = if (source == null) keys else withNeighbours(buffer, keys)
        val uploads = ArrayList<TileUpload>(pending.size)
        for (k in pending) {
            if (!buffer.isInBounds(k.tx, k.ty)) continue
            val t = if (source == null) buffer.get(k) else source.invoke(k)
            if (t != null) {
                uploads.add(previewUpload(id, k, t, reduced))
                previewSent.add(k)
            } else if (previewSent.remove(k)) {
                uploads.add(TileUpload(id, k.tx, k.ty, null))
            }
        }
        if (uploads.isEmpty() && forecast == null && !forecastVisible) return
        if (forecastVisible) removeCallbacks(expireForecast)
        forecastVisible = forecast != null
        renderer.postPreview(id, uploads, tip = forecast, eventMs = eventMs)
        if (forecastVisible) postDelayed(expireForecast, 24L)
        requestRender()
    }

    /** Display-only input received since the last exact batch. Never read a worker-owned tile here. */
    internal fun showRasterTrail(trail: List<app.painter.core.stroke.WetTip>, eventMs: Long) {
        val id = previewLayerId ?: return
        if (trail.isEmpty() && !forecastVisible) return
        removeCallbacks(expireForecast)
        forecastVisible = trail.isNotEmpty()
        renderer.postPreview(id, emptyList(), trail = trail, eventMs = eventMs)
        requestRender()
    }

    private var forecastVisible = false
    private val expireForecast = Runnable {
        forecastVisible = false
        val id = previewLayerId ?: return@Runnable
        renderer.postPreview(id, emptyList())
        requestRender()
    }

    private fun previewUpload(id: String, key: TileKey, tile: Tile, reduced: Boolean): TileUpload {
        if (reduced) {
            val data = pool.obtainHalf().also { halfPreview(tile, it) }
            return TileUpload(id, key.tx, key.ty, data)
        }
        val data = pool.obtain()
        return TileUpload(id, key.tx, key.ty, data, tile.copyOccupiedRowsTo(data))
    }

    /** Fits the document into the view (rotation reset to 0). */
    fun fitToScreen() {
        val d = sync.doc ?: return
        if (width == 0 || height == 0) {
            fitPending = true
            return
        }
        fitPending = false
        transform.fit(d.width, d.height, width, height)
        publishTransform()
    }

    /** Studio backdrop around the canvas: light #D0D0D0 or dark #2B2B2B (spec/tools/m0-m1-tools.md T1). */
    fun setLightBackground(light: Boolean) {
        renderer.post { it.lightBackground = light }
        requestRender()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = router.onTouchEvent(event)

    /** Cancels any gesture still in progress when the studio releases this view. */
    fun cancelInput() = router.reset()

    internal fun onPenKey(event: KeyEvent): Boolean = router.onPenKey(event)

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) router.clearPenButtons()
    }

    /**
     * Pen-in-the-air events (hover and pen buttons) taken from the activity before Compose dispatches them:
     * Compose hands an embedded view only some hover events, and Android 14 drops the hover
     * ACTION_BUTTON_PRESS of a touchscreen pen, so the hover events are the only carrier of a click in hover.
     */
    fun onPenInAir(event: MotionEvent) {
        if (event.actionMasked in GestureRouter.HOVER_OR_BUTTON) router.onTouchEvent(event)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        active = this
    }

    override fun onDetachedFromWindow() {
        router.reset()
        if (active === this) active = null
        super.onDetachedFromWindow()
    }

    companion object {
        /** The canvas on screen, for [onPenInAir] from the activity; null when no studio is shown. */
        var active: CanvasView? = null
            private set
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (fitPending || oldw == 0 || oldh == 0) {
            fitToScreen()
        } else {
            transform.panBy((w - oldw) / 2f, (h - oldh) / 2f)
            publishTransform()
        }
    }

    private fun publishTransform() {
        renderer.setView(transform)
        _viewState.value = transform.state
        requestRender()
    }

    private fun postBatch(b: RenderBatch?) {
        if (b == null) return
        renderer.postBatch(b)
        requestRender()
    }

    internal var beforePreviewRestore: (() -> Unit)? = null

    private fun resyncAll() {
        beforePreviewRestore?.invoke()
        val d = sync.doc ?: return
        sync.forgetSent()
        renderer.post { it.resetDocument(d.width, d.height) }
        postBatch(sync.collect(null, null))
        val id = previewLayerId
        val buf = previewBuffer
        if (id != null && buf != null) {
            val wet = wetEngine
            previewBuffer = null
            setStrokePreview(id, buf, previewErase, previewOpacity, previewBlend, previewBlendStrength, previewSource)
            if (wet != null) showWatercolor(wet, full = true)
        }
        renderer.setView(transform)
        requestRender()
    }

    private fun clearPreviewState() {
        removeCallbacks(expireForecast)
        forecastVisible = false
        lastTipVisible = false
        wetEngine = null
        previewLayerId = null
        previewBuffer = null
        previewSource = null
        previewSent.clear()
    }

    private fun keysToLongs(keys: Collection<TileKey>): LongArray {
        val out = LongArray(keys.size)
        var i = 0
        for (k in keys) out[i++] = k.packed
        return out
    }

    /**
     * [keys] plus the neighbours of every key that exist in [buffer]: the wet edge blur (§1.7) of a tile reads the
     * ring of buffer tiles around it, so a changed tile also changes the processed preview of its eight neighbours.
     */
    private fun withNeighbours(buffer: TileGrid, keys: Collection<TileKey>): Collection<TileKey> {
        val out = LinkedHashSet<TileKey>(keys.size * 4)
        for (k in keys) {
            out.add(k)
            for (dy in -1..1) {
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    if (buffer.get(k.tx + dx, k.ty + dy) != null) out.add(TileKey(k.tx + dx, k.ty + dy))
                }
            }
        }
        return out
    }
}
