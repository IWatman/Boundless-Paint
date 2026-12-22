package app.painter.studio

import app.painter.core.doc.Document
import app.painter.core.geom.Vec2
import app.painter.core.guide.DocRect
import app.painter.core.guide.EllipseConfig
import app.painter.core.guide.GuideJson
import app.painter.core.guide.GuideState
import app.painter.core.guide.LazyConfig
import app.painter.core.guide.LinesConfig
import app.painter.core.perspective.PerspectiveConfig
import app.painter.core.perspective.PerspectiveOverlay
import app.painter.core.perspective.PerspectiveType
import app.painter.core.symmetry.MirrorAxes
import app.painter.core.symmetry.SymmetryConfig
import app.painter.core.symmetry.SymmetryType
import app.painter.ui.studio.EllipseUi
import app.painter.ui.studio.LazyUi
import app.painter.ui.studio.OverlayLineUi
import app.painter.ui.studio.PerspectiveUi
import app.painter.ui.studio.PointUi
import app.painter.ui.studio.RulerUi
import app.painter.ui.studio.StudioUiState
import app.painter.ui.studio.SymmetryUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject

/** Owns per-document guides and publishes their overlay state on the studio thread. */
internal class GuideController(
    private val document: () -> Document,
    private val _state: MutableStateFlow<StudioUiState>,
    private val markDirty: () -> Unit,
    private val zoom: () -> Float,
) {
    private val doc: Document get() = document()

    var guides: GuideState = GuideState()
        private set

    /** Reload before publishing a new document's UI. Loading itself does not dirty the document. */
    fun load(document: Document = doc) {
        guides = GuideJson.fromElement(document.guides)
        // A manifest without a centre (a new document) gets the symmetry centre of the canvas.
        if (guides.symmetry.center.x == 0f && guides.symmetry.center.y == 0f) {
            guides = guides.copy(
                symmetry = guides.symmetry.copy(center = SymmetryConfig.centred(document.width, document.height).center),
            )
        }
    }

    private fun clampX(x: Float) = x.coerceIn(0f, doc.width.toFloat())
    private fun clampY(y: Float) = y.coerceIn(0f, doc.height.toFloat())

    // ---- guides ----

    /** Symmetry published to the overlay, null while it is off. */
    fun symmetryUi(): SymmetryUi? = guides.symmetry.toUi()

    /** View state of a symmetry config; null when the symmetry is off. */
    private fun SymmetryConfig.toUi(): SymmetryUi? =
        if (!on) null else SymmetryUi(type, axes, center.x, center.y, angleDeg, effectivePlanes, crop, locked)

    /** Ruler published to the overlay, null while it is off. */
    fun rulerUi(): RulerUi? = guides.lines.toUi()

    /** View state of a ruler config; null when the ruler is off. */
    private fun LinesConfig.toUi(): RulerUi? =
        if (!on) null else RulerUi(a.x, a.y, b.x, b.y, perpendicular, magnet, locked)

    /** Ellipse published to the overlay, null while it is off. */
    fun ellipseUi(): EllipseUi? = guides.ellipse.toUi()

    /** View state of an ellipse config; null when the ellipse is off. */
    private fun EllipseConfig.toUi(): EllipseUi? =
        if (!on) null else EllipseUi(c.x, c.y, rx, rx * ratio, angleDeg, magnet, locked)

    /** Lazy rope published to the bar, null while it is off. */
    fun lazyUi(): LazyUi? = guides.lazy.toUi()

    /** View state of a lazy rope config; null when the lazy rope is off. */
    private fun LazyConfig.toUi(): LazyUi? = if (!on) null else LazyUi(radius)

    /** Perspective grid published to the overlay, null while it is off. */
    fun perspectiveUi(): PerspectiveUi? = guides.perspective.toUi()

    /**
     * View state of a perspective config; null when the grid is off. The overlay [PerspectiveUi.lines] are
     * generated for the canvas at the current zoom, so long line families are thinned like on screen.
     */
    private fun PerspectiveConfig.toUi(): PerspectiveUi? = if (!on) null else PerspectiveUi(
        type = type,
        vp = vp.map { PointUi(it.x, it.y) },
        snap = snap,
        visible = visible,
        locked = locked,
        lines = PerspectiveOverlay.lines(
            cfg = this,
            view = DocRect(0f, 0f, doc.width.toFloat(), doc.height.toFloat()),
            screenToDoc = 1f / zoom(),
        ).map { OverlayLineUi(it.a.x, it.a.y, it.b.x, it.b.y, it.role) },
    )

    /**
     * Applies [newGuides] as view state: guides are not undoable, so they go straight into [guides], the
     * manifest block of [doc] and the published state.
     */
    private fun applyGuides(newGuides: GuideState) {
        guides = newGuides
        doc.guides = GuideJson.toElement(guides) as JsonObject
        markDirty()
        _state.update {
            it.copy(
                symmetry = symmetryUi(),
                ruler = rulerUi(),
                ellipse = ellipseUi(),
                lazy = lazyUi(),
                perspective = perspectiveUi(),
            )
        }
    }

    fun setSymmetry(type: SymmetryType?, axes: MirrorAxes) {
        val current = guides.symmetry
        applyGuides(guides.copy(symmetry = current.copy(on = type != null, type = type ?: current.type, axes = axes)))
    }

    fun setSymmetryPlanes(n: Int) {
        val current = guides.symmetry
        if (current.type == SymmetryType.MIRROR) return
        val clamped = current.copy(planes = n.coerceIn(2, SymmetryConfig.MAX_COPIES))
        applyGuides(guides.copy(symmetry = clamped.copy(planes = clamped.effectivePlanes)))
    }

    fun setSymmetryLocked(locked: Boolean) =
        applyGuides(guides.copy(symmetry = guides.symmetry.copy(locked = locked)))

    fun setSymmetryCrop(crop: Boolean) = applyGuides(guides.copy(symmetry = guides.symmetry.copy(crop = crop)))

    fun moveSymmetryCenter(x: Float, y: Float) {
        if (!guides.symmetry.on) return
        applyGuides(guides.copy(symmetry = guides.symmetry.copy(center = Vec2(clampX(x), clampY(y)))))
    }

    fun setSymmetryAngle(deg: Float) {
        if (!guides.symmetry.on) return
        applyGuides(guides.copy(symmetry = guides.symmetry.copy(angleDeg = snapAngle(deg))))
    }

    /** Normalizes [deg] to 0–360 and snaps it to a multiple of 45° when it is within 3° of one. */
    private fun snapAngle(deg: Float): Float {
        val norm = ((deg % 360f) + 360f) % 360f
        val snapped = Math.round(norm / 45f) * 45f
        return if (kotlin.math.abs(snapped - norm) <= 3f) snapped % 360f else norm
    }

    // ---- ruler and lazy rope ----

    fun setLazy(on: Boolean) = applyGuides(guides.copy(lazy = guides.lazy.copy(on = on)))

    fun setLazyRadius(radius: Float) =
        applyGuides(guides.copy(lazy = guides.lazy.copy(radius = radius.coerceIn(0f, MAX_LAZY_RADIUS))))

    fun setRuler(on: Boolean) {
        var lines = guides.lines
        // A ruler that was never placed starts as a horizontal segment across the canvas (spec G2.1).
        if (on && lines.a == LinesConfig().a && lines.b == LinesConfig().b) {
            lines = LinesConfig.defaultFor(DocRect(0f, 0f, doc.width.toFloat(), doc.height.toFloat()))
        }
        applyGuides(guides.copy(lines = lines.copy(on = on)))
    }

    fun moveRulerEnd(end: Int, x: Float, y: Float) {
        val lines = guides.lines
        if (!lines.on) return
        val p = Vec2(clampX(x), clampY(y))
        applyGuides(guides.copy(lines = if (end == 0) lines.copy(a = p) else lines.copy(b = p)))
    }

    fun moveRuler(dx: Float, dy: Float) {
        val lines = guides.lines
        if (!lines.on) return
        val moved = lines.copy(a = Vec2(lines.a.x + dx, lines.a.y + dy), b = Vec2(lines.b.x + dx, lines.b.y + dy))
        applyGuides(guides.copy(lines = moved))
    }

    fun setRulerPerpendicular(on: Boolean) =
        applyGuides(guides.copy(lines = guides.lines.copy(perpendicular = on)))

    fun setRulerMagnet(on: Boolean) = applyGuides(guides.copy(lines = guides.lines.copy(magnet = on)))

    fun setRulerLocked(on: Boolean) = applyGuides(guides.copy(lines = guides.lines.copy(locked = on)))

    fun setEllipseGuide(on: Boolean) {
        var ellipse = guides.ellipse
        // An ellipse that was never placed starts as a circle in the middle of the canvas (spec G2.2).
        if (on && ellipse.c == EllipseConfig().c && ellipse.rx == EllipseConfig().rx) {
            ellipse = EllipseConfig.defaultFor(DocRect(0f, 0f, doc.width.toFloat(), doc.height.toFloat()))
        }
        applyGuides(guides.copy(ellipse = ellipse.copy(on = on)))
    }

    fun moveEllipse(dx: Float, dy: Float) {
        val ellipse = guides.ellipse
        if (!ellipse.on) return
        applyGuides(guides.copy(ellipse = ellipse.copy(c = Vec2(ellipse.c.x + dx, ellipse.c.y + dy))))
    }

    fun setEllipseRadii(rx: Float, ry: Float) {
        val ellipse = guides.ellipse
        if (!ellipse.on) return
        val r = maxOf(rx, 4f)
        // Kept above MIN_RATIO so the minor axis never collapses on the major one (spec G2.2).
        val ratio = (ry / r).coerceAtLeast(EllipseConfig.MIN_RATIO)
        applyGuides(guides.copy(ellipse = ellipse.copy(rx = r, ratio = ratio)))
    }

    fun setEllipseAngle(deg: Float) {
        if (!guides.ellipse.on) return
        applyGuides(guides.copy(ellipse = guides.ellipse.copy(angleDeg = snapAngle(deg))))
    }

    fun setEllipseMagnet(on: Boolean) = applyGuides(guides.copy(ellipse = guides.ellipse.copy(magnet = on)))

    fun setEllipseLocked(on: Boolean) = applyGuides(guides.copy(ellipse = guides.ellipse.copy(locked = on)))

    // ---- perspective ----

    fun setPerspective(type: PerspectiveType?) {
        if (type == null) {
            applyGuides(guides.copy(perspective = guides.perspective.copy(on = false)))
            return
        }
        // A grid is always placed from the defaults of the canvas (spec G5): the previous points are dropped.
        applyGuides(guides.copy(perspective = PerspectiveConfig.defaults(type, doc.width, doc.height)))
    }

    fun moveVanishingPoint(index: Int, x: Float, y: Float) {
        val cfg = guides.perspective
        if (!cfg.on || index !in cfg.vp.indices) return
        // Vanishing points are not clamped: they may be dragged outside the canvas.
        val vp = cfg.vp.toMutableList()
        vp[index] = Vec2(x, y)
        applyGuides(guides.copy(perspective = cfg.copy(vp = vp)))
    }

    fun setPerspectiveSnap(on: Boolean) =
        applyGuides(guides.copy(perspective = guides.perspective.copy(snap = on)))

    fun setPerspectiveVisible(on: Boolean) =
        applyGuides(guides.copy(perspective = guides.perspective.copy(visible = on)))

    fun setPerspectiveLocked(on: Boolean) =
        applyGuides(guides.copy(perspective = guides.perspective.copy(locked = on)))

    private companion object {
        const val MAX_LAZY_RADIUS = 200f
    }
}
