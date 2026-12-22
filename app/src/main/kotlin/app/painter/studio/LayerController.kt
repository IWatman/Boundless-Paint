package app.painter.studio

import app.painter.core.blend.BlendMode
import app.painter.core.blend.Compositor
import app.painter.core.doc.AdjustmentLayer
import app.painter.core.doc.ColorTag
import app.painter.core.doc.Document
import app.painter.core.doc.EditTarget
import app.painter.core.doc.FilterLayer
import app.painter.core.doc.GroupNode
import app.painter.core.doc.RasterLayer
import app.painter.core.history.AddLayer
import app.painter.core.history.AddMask
import app.painter.core.history.ApplyMask
import app.painter.core.history.ClearLayer
import app.painter.core.history.Command
import app.painter.core.history.DeleteMask
import app.painter.core.history.DeleteNode
import app.painter.core.history.DuplicateNode
import app.painter.core.history.GroupNodes
import app.painter.core.history.History
import app.painter.core.history.InvertMask
import app.painter.core.history.MaskInit
import app.painter.core.history.MergeDown
import app.painter.core.history.MoveNode
import app.painter.core.history.SetMaskProps
import app.painter.core.history.SetNodeProps
import app.painter.core.history.Ungroup
import app.painter.core.history.VectorOperationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Owns layer commands, mask targeting and the pending opacity gesture. */
internal class LayerController(
    private val document: () -> Document,
    private val history: History,
    private val scope: CoroutineScope,
    private val exec: (Command) -> Unit,
    private val limit: () -> Int,
    private val refreshLayers: () -> Unit,
    private val markDirty: () -> Unit,
    private val invalidate: () -> Unit,
    private val finishShape: () -> Unit,
    private val finishTools: () -> Unit,
    private val defaultLayerName: (Int) -> String,
    private val defaultVectorLayerName: (Int) -> String,
    private val groupName: (Int) -> String,
    private val unsupported: () -> Unit,
    private val isAnimationFrame: (String) -> Boolean,
    private val deleteFrame: (String) -> Unit,
    private val addFrame: (String?) -> Unit,
    private val selectAnimationFrame: (String) -> Unit,
) {
    private val doc get() = document()

    fun addLayer() {
        if (doc.layerCount() >= limit()) return
        val active = doc.activeNode
        val parent = active?.parent ?: doc.root
        val index = if (active != null) parent.indexOf(active) + 1 else parent.children.size
        val layer = doc.newRasterLayer(defaultLayerName(doc.layerCount() + 1))
        exec(AddLayer(layer, parent.id, index))
    }

    fun addVectorLayer() {
        if (doc.layerCount() >= limit()) return
        finishShape()
        val active = doc.activeNode
        val parent = active?.parent ?: doc.root
        val index = if (active != null) parent.indexOf(active) + 1 else parent.children.size
        val layer = doc.newVectorLayer(defaultVectorLayerName(doc.layerCount() + 1))
        exec(AddLayer(layer, parent.id, index))
    }

    fun deleteLayer(id: String) {
        if (isAnimationFrame(id)) {
            deleteFrame(id)
            return
        }
        if (doc.layerCount() <= 1) return
        exec(DeleteNode(id))
    }

    fun duplicateLayer(id: String) {
        if (isAnimationFrame(id)) {
            addFrame(id)
            return
        }
        if (doc.layerCount() >= limit()) return
        exec(DuplicateNode(id))
    }

    fun clearLayer(id: String) {
        if (doc.findNode(id) !is RasterLayer) return
        exec(ClearLayer(id))
    }

    fun mergeDown(id: String) {
        val node = doc.findNode(id) as? RasterLayer ?: return
        val parent = node.parent ?: return
        val below = parent.children.getOrNull(parent.indexOf(node) - 1)
        if (below !is RasterLayer) return
        try {
            exec(MergeDown(id, Compositor))
        } catch (_: VectorOperationException) {
            unsupported()
        }
    }

    fun selectLayer(id: String) {
        if (isAnimationFrame(id)) {
            selectAnimationFrame(id)
            return
        }
        finishTools()
        commitPendingOpacity()
        doc.activeId = id
        refreshLayers()
    }

    fun moveLayer(id: String, toDisplayIndex: Int) {
        val node = doc.findNode(id) ?: return
        val parent = node.parent ?: return
        val count = parent.children.size
        val target = (count - 1 - toDisplayIndex).coerceIn(0, count - 1)
        if (target == parent.indexOf(node)) return
        exec(MoveNode(id, parent.id, target))
    }

    fun setLayerVisible(id: String, visible: Boolean) {
        // Frames are a one-visible-at-a-time group: showing one selects it, hiding the active one is ignored.
        if (isAnimationFrame(id)) {
            if (visible) selectAnimationFrame(id)
            return
        }
        props(id, visible = visible)
    }
    fun setLayerBlend(id: String, mode: BlendMode) = props(id, blendMode = mode)
    fun setLayerClipped(id: String, clipped: Boolean) = props(id, clipped = clipped)
    fun setLayerAlphaLock(id: String, locked: Boolean) = props(id, alphaLock = locked)
    fun renameLayer(id: String, name: String) = props(id, newName = name)

    fun setLayerColorTag(id: String, tag: ColorTag) = exec(SetNodeProps(id, colorTag = tag))
    fun setLayerLocked(id: String, locked: Boolean) = exec(SetNodeProps(id, locked = locked))
    fun setLayerReference(id: String, reference: Boolean) =
        // Adjustment layers cannot be the document reference (core rejects it).
        if (reference && doc.findNode(id) is AdjustmentLayer) Unit
        else exec(SetNodeProps(id, reference = reference))

    fun toggleGroupExpanded(id: String) {
        val g = doc.findNode(id) as? GroupNode ?: return
        g.expanded = !g.expanded
        markDirty()
        refreshLayers()
    }

    fun groupLayer(id: String) {
        val n = doc.findNode(id) ?: return
        if (n is FilterLayer) return
        exec(GroupNodes(listOf(n.id), groupName(groupCount() + 1)))
    }

    private fun groupCount(): Int { var n = 0; doc.root.walk { if (it is GroupNode) n++ }; return n }

    fun ungroupLayer(id: String) {
        if (doc.findNode(id) is GroupNode) exec(Ungroup(id))
    }

    fun addMask(id: String, init: MaskInit) {
        if (doc.findNode(id)?.mask != null) return
        exec(AddMask(id, init, Compositor))
        selectEditTarget(id, EditTarget.MASK)
    }

    fun deleteMask(id: String) {
        if (doc.findNode(id)?.mask == null) return
        exec(DeleteMask(id))
        if (doc.activeId == id) doc.activeTarget = EditTarget.LAYER
        refreshLayers()
    }

    fun applyMask(id: String) {
        if (doc.findNode(id)?.mask == null) return
        exec(ApplyMask(id))
        if (doc.activeId == id) doc.activeTarget = EditTarget.LAYER
        refreshLayers()
    }

    fun setMaskEnabled(id: String, enabled: Boolean) = exec(SetMaskProps(id, enabled = enabled))
    fun invertMask(id: String) = exec(InvertMask(id))

    fun selectEditTarget(id: String, target: EditTarget) {
        val n = doc.findNode(id) ?: return
        doc.activeId = n.id
        doc.activeTarget = if (target == EditTarget.MASK && n.mask != null) EditTarget.MASK else EditTarget.LAYER
        refreshLayers()
    }

    /** Live drag: applied immediately, recorded as one undo step after the drag settles. */
    fun setLayerOpacity(id: String, opacity: Float) {
        val node = doc.findNode(id) ?: return
        if (pendingOpacityId != id) {
            commitPendingOpacity()
            pendingOpacityId = id
            pendingOpacityStart = node.opacity
        }
        node.opacity = opacity.coerceIn(0f, 1f)
        invalidate()
        refreshLayers()
        opacityJob?.cancel()
        opacityJob = scope.launch { delay(600); commitPendingOpacity() }
    }

    private var pendingOpacityId: String? = null
    private var pendingOpacityStart = 1f
    private var opacityJob: Job? = null

    fun commitPendingOpacity() {
        val id = pendingOpacityId ?: return
        pendingOpacityId = null
        opacityJob?.cancel()
        val node = doc.findNode(id) ?: return
        val final = node.opacity
        if (final == pendingOpacityStart) return
        node.opacity = pendingOpacityStart
        history.execute(doc, SetNodeProps(id, opacity = final))
    }

    private fun props(
        id: String,
        newName: String? = null,
        visible: Boolean? = null,
        blendMode: BlendMode? = null,
        clipped: Boolean? = null,
        alphaLock: Boolean? = null,
    ) = exec(SetNodeProps(id, newName, visible, null, blendMode, clipped, alphaLock))
}
