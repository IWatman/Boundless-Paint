package app.painter.studio

import app.painter.core.adjust.AdjustKind
import app.painter.core.adjust.AdjustParams
import app.painter.core.doc.AdjustmentLayer
import app.painter.core.doc.Document
import app.painter.core.doc.EditTarget
import app.painter.core.history.AddAdjustmentLayer
import app.painter.core.history.Command
import app.painter.core.history.History
import app.painter.core.history.SetAdjustParams
import app.painter.ui.studio.AdjustEditorUi
import app.painter.ui.studio.StudioUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Live edits form one history command at each explicit commit. */
internal class AdjustmentController(
    private val document: () -> Document,
    private val history: History,
    private val _state: MutableStateFlow<StudioUiState>,
    private val exec: (Command) -> Unit,
    private val refreshLayers: () -> Unit,
    private val commitPendingOpacity: () -> Unit,
    private val invalidate: () -> Unit,
    private val adjustTitle: (String) -> String,
) {
    private val doc get() = document()
    fun reset() { adjustSession = null }
    fun commitPending() { adjustSession?.let { commitAdjust(it.first) } }

    /** Adjustment node being edited and the parameters it had when the editor opened. */
    private var adjustSession: Pair<String, AdjustParams>? = null

    fun addAdjustmentLayer(kind: String) {
        val params = AdjustKind.defaults(kind) ?: return
        val active = doc.activeNode
        val parent = active?.parent ?: doc.root
        val index = if (active != null) parent.indexOf(active) + 1 else parent.children.size
        val created = AddAdjustmentLayer(params, parent.id, index, layerName = adjustTitle(kind))
        exec(created)
        editAdjustment(created.nodeId)
    }

    fun editAdjustment(id: String) {
        val node = doc.findNode(id) as? AdjustmentLayer ?: return
        commitPendingOpacity()
        adjustSession?.let { if (it.first != id) commitAdjust(it.first) }
        doc.activeId = node.id
        doc.activeTarget = EditTarget.LAYER
        adjustSession = id to node.params
        _state.update { it.copy(adjustmentEditor = AdjustEditorUi(id, node.params.kind, node.params)) }
        refreshLayers()
    }

    fun updateAdjustment(id: String, params: AdjustParams, commit: Boolean) {
        val node = doc.findNode(id) as? AdjustmentLayer ?: return
        if (commit) {
            // Record what the node holds (live edits already reached it); take the given value only when the
            // caller changed nothing live since the session started (e.g. Reset from a fresh editor).
            val start = adjustSession?.takeIf { it.first == id }?.second
            if (start != null && node.params == start) node.params = params
            commitAdjust(id)
            return
        }
        // Live preview: the node is the single source of truth, the canvas re-reads it on invalidate.
        node.params = params
        invalidate()
        _state.update { s ->
            val ed = s.adjustmentEditor
            if (ed == null || ed.nodeId != id) s
            else s.copy(adjustmentEditor = ed.copy(kind = params.kind, params = params))
        }
    }

    fun closeAdjustmentEditor() {
        adjustSession?.let { commitAdjust(it.first) }
        adjustSession = null
        _state.update { it.copy(adjustmentEditor = null) }
    }

    /**
     * Records the parameters currently on the node as one [SetAdjustParams] step from the value the node had
     * when the editor was opened (or since the last commit of this session).
     */
    private fun commitAdjust(id: String) {
        val session = adjustSession ?: return
        if (session.first != id) return
        val node = doc.findNode(id) as? AdjustmentLayer ?: return
        val before = session.second
        val after = node.params
        adjustSession = id to after
        if (after == before) return
        commitPendingOpacity()
        node.params = before
        history.execute(doc, SetAdjustParams(id, before, after))
        invalidate()
    }
}
