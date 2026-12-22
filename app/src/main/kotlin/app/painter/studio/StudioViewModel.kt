package app.painter.studio

import android.app.ActivityManager
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.text.format.Formatter
import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.painter.R
import app.painter.BuildConfig
import app.painter.core.stroke.WatercolorParams
import app.painter.audio.AudioImportFailure
import app.painter.audio.AudioMixFailure
import app.painter.audio.AudioMixer
import app.painter.audio.AudioPreviewPlayer
import app.painter.audio.AudioRecorder
import app.painter.audio.ProjectAudio
import app.painter.core.blend.BlendMode
import app.painter.core.canvas.CanvasOp
import app.painter.core.canvas.canvasCommand
import app.painter.core.canvas.clampCrop
import app.painter.core.adjust.AdjustKind
import app.painter.core.adjust.AdjustParams
import app.painter.core.blend.Compositor
import app.painter.core.color.Rgba
import app.painter.core.doc.Animation
import app.painter.core.doc.AnimationMeta
import app.painter.core.doc.AnimationPlayback
import app.painter.core.doc.AudioClip
import app.painter.core.doc.Document
import app.painter.core.doc.VIDEO_TICKS_PER_SECOND
import app.painter.core.doc.AdjustmentLayer
import app.painter.core.doc.FilterLayer
import app.painter.core.doc.ColorTag
import app.painter.core.doc.EditTarget
import app.painter.core.doc.GroupNode
import app.painter.core.doc.Node
import app.painter.core.doc.RasterLayer
import app.painter.core.doc.VectorLayer
import app.painter.core.doc.Video
import app.painter.core.doc.VideoClip
import app.painter.core.doc.VideoEdit
import app.painter.core.doc.VideoMeta
import app.painter.core.doc.VideoPlaybackCursor
import app.painter.core.doc.VideoTrack
import app.painter.core.doc.effectivelyLocked
import app.painter.core.doc.newNodeId
import app.painter.core.fill.BucketFill
import app.painter.core.fill.FillCommand
import app.painter.core.fill.Gradient
import app.painter.core.fill.GradientSpec
import app.painter.core.fill.GradientStop
import app.painter.core.fill.GradientType
import app.painter.core.fill.LassoFill
import app.painter.core.fill.PatternFill
import app.painter.core.fill.PatternPath
import app.painter.core.fill.PatternPathSpec
import app.painter.core.fill.PatternQuilt
import app.painter.core.fill.PatternSpec
import app.painter.core.fill.QuiltSpec
import app.painter.core.fill.RefSource
import app.painter.core.fill.Region
import app.painter.core.fill.RegionParams
import app.painter.core.fill.Spread
import app.painter.core.filter.FilterParams
import app.painter.core.filter.Filters
import app.painter.core.guide.DocRect
import app.painter.core.guide.EllipseConfig
import app.painter.core.guide.GuideJson
import app.painter.core.guide.GuideState
import app.painter.core.guide.LazyConfig
import app.painter.core.guide.LinesConfig
import app.painter.core.guide.SnapContext
import app.painter.core.history.AddAdjustmentLayer
import app.painter.core.history.AddLayer
import app.painter.core.history.AddMask
import app.painter.core.history.ApplyMask
import app.painter.core.history.ClearLayer
import app.painter.core.history.CompoundCommand
import app.painter.core.history.Command
import app.painter.core.history.DeleteMask
import app.painter.core.history.DeleteNode
import app.painter.core.history.DuplicateNode
import app.painter.core.history.GroupNodes
import app.painter.core.history.History
import app.painter.core.history.InvertMask
import app.painter.core.history.MaskInit
import app.painter.core.history.MaskPatchCommand
import app.painter.core.history.MergeDown
import app.painter.core.history.MoveNode
import app.painter.core.history.SetAdjustParams
import app.painter.core.history.SetMaskProps
import app.painter.core.history.SetNodeProps
import app.painter.core.history.TilePatchCommand
import app.painter.core.history.Ungroup
import app.painter.core.history.VectorStrokeCommand
import app.painter.core.history.snapshotTiles
import app.painter.core.io.BrushIO
import app.painter.core.io.ProjectIO
import app.painter.core.history.VectorOperationException
import app.painter.core.io.ProjectStore
import app.painter.core.io.PsdIO
import app.painter.core.io.SaveTracker
import app.painter.core.io.TiffCmyk
import app.painter.core.io.import.BrushImport
import app.painter.core.liquify.LiquifySession
import app.painter.core.material.MaterialKind
import app.painter.core.material.MaterialMode
import app.painter.core.material.MaterialPrefsCodec
import app.painter.core.material.MaterialSpec
import app.painter.core.material.MaterialStamp
import app.painter.core.material.MaterialStroke
import app.painter.core.perspective.PerspectiveConfig
import app.painter.core.perspective.PerspectiveOverlay
import app.painter.core.perspective.PerspectiveType
import app.painter.core.pick.Eyedropper
import app.painter.core.pick.PickSource
import app.painter.core.shape.Handle as ShapeHandle
import app.painter.core.shape.Shape
import app.painter.core.shape.ShapeFactory
import app.painter.core.shape.ShapeHandles
import app.painter.core.shape.ShapeHit
import app.painter.core.shape.ShapeStroke
import app.painter.core.shape.ShapeTool
import app.painter.core.symmetry.MirrorAxes
import app.painter.core.symmetry.SymmetryConfig
import app.painter.core.symmetry.SymmetryType
import app.painter.core.stroke.Brush
import app.painter.core.stroke.BrushName
import app.painter.core.stroke.BrushParams
import app.painter.core.stroke.BrushResources
import app.painter.core.stroke.CloneSource
import app.painter.core.stroke.FillSpec
import app.painter.core.stroke.HashRng
import app.painter.core.stroke.InputCalibration
import app.painter.core.stroke.InputPoint
import app.painter.core.stroke.StrokeCommit
import app.painter.core.stroke.StrokeContext
import app.painter.core.stroke.StrokeEngine
import app.painter.core.stroke.PaintParams
import app.painter.core.stroke.ResourceRefs
import app.painter.core.stroke.StrokeMode
import app.painter.core.stroke.StrokeOptions
import app.painter.core.stroke.SymmetryCopies
import app.painter.core.raster.IntRect
import app.painter.core.raster.MaskGrid
import app.painter.core.stroke.StrokeTarget
import app.painter.core.geom.Vec2
import app.painter.core.raster.Tile
import app.painter.core.raster.TileGrid
import app.painter.core.raster.TileKey
import app.painter.core.stroke.TilePool
import app.painter.core.raster.TilePatch
import app.painter.core.raster.applyTiles
import app.painter.core.transform.Affine
import app.painter.core.transform.CageMath
import app.painter.core.transform.FloatRect
import app.painter.core.transform.Handle
import app.painter.core.transform.Resample
import app.painter.core.transform.Snap
import app.painter.core.transform.TransformSession
import app.painter.core.vector.VectorPoint
import app.painter.core.vector.VectorStroke
import app.painter.core.video.VideoExportPlan
import app.painter.core.video.AudioMix
import app.painter.core.video.AudioTimeline
import app.painter.core.select.EllipseShape
import app.painter.core.select.MaskOps
import app.painter.core.select.PolyShape
import app.painter.core.select.RectShape
import app.painter.core.select.SelectMode
import app.painter.core.select.SelectionEdits
import app.painter.drive.DriveAuthCancelledException
import app.painter.drive.DriveException
import app.painter.drive.DriveRepository
import app.painter.drive.DriveSettings
import app.painter.drive.DriveTokenRequester
import app.painter.render.CanvasInputListener
import app.painter.render.CanvasView
import app.painter.timelapse.TimelapseEncoder
import app.painter.timelapse.TimelapseStore
import app.painter.video.VideoExportCancelled
import app.painter.video.VideoExportException
import app.painter.video.VideoExporter
import app.painter.video.VideoEncoders
import app.painter.ui.drive.DriveUiState
import app.painter.ui.drive.toUi
import app.painter.ui.home.ProjectCardUi
import app.painter.ui.studio.AdjustEditorUi
import app.painter.ui.studio.AnimationFrameUi
import app.painter.ui.studio.AnimationUi
import app.painter.ui.studio.AudioClipUi
import app.painter.ui.studio.BrushCategoryUi
import app.painter.ui.studio.BrushItemUi
import app.painter.ui.studio.BrushModeUi
import app.painter.ui.studio.CalibrationUi
import app.painter.ui.studio.CanvasTransformUi
import app.painter.ui.studio.EllipseUi
import app.painter.ui.studio.GradientStopUi
import app.painter.ui.studio.GradientUi
import app.painter.ui.studio.HudUi
import app.painter.ui.studio.PatternPathUi
import app.painter.ui.studio.PointUi
import app.painter.ui.studio.RectUi
import app.painter.ui.studio.RulerUi
import app.painter.ui.studio.ToolUi
import app.painter.ui.studio.isLassoContent
import app.painter.ui.studio.isSelectionTool
import app.painter.ui.studio.adjustTitleRes
import app.painter.ui.studio.LayerUi
import app.painter.ui.studio.LazyUi
import app.painter.ui.studio.OnionFrameUi
import app.painter.ui.studio.OverlayLineUi
import app.painter.ui.studio.PerspectiveUi
import app.painter.ui.studio.StudioActions
import app.painter.ui.studio.StudioUiState
import app.painter.ui.studio.ShapeUi
import app.painter.ui.studio.SymmetryUi
import app.painter.ui.studio.TransformUi
import app.painter.ui.studio.VideoAudioUi
import app.painter.ui.studio.VideoClipUi
import app.painter.ui.studio.VideoExportOutcome
import app.painter.ui.studio.VideoExportPhase
import app.painter.ui.studio.VideoExportUi
import app.painter.ui.studio.VideoTrackUi
import app.painter.ui.studio.VideoUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Owns the open document and wires UI actions, the canvas view and the core engines. [prefs] carries the
 * tool settings that outlive a session (color, palette, per-mode brush preset with its size and opacity), and
 * [input] the per-device stylus calibration and the global stylus settings (spec/tools/m2-brush.md §4.3–4.4).
 * Null keeps either of them in memory only, which is what tests want.
 */
class StudioViewModel(
    app: Application,
    private val prefs: ToolPrefs? = null,
    private val input: InputSettings? = null,
    driveTokens: DriveTokenRequester? = null,
) :
    AndroidViewModel(app), StudioActions, CanvasInputListener {

    companion object {
        /**
         * Factory for `by viewModels()`: the default `AndroidViewModelFactory` looks for an
         * `(Application)` constructor, which the defaulted [prefs] parameter takes away. [driveTokens] is the
         * activity-bound Google authorization client; null keeps Drive disabled (tests and previews).
         */
        fun factory(
            app: Application,
            driveTokens: DriveTokenRequester? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                StudioViewModel(app, ToolPrefs(app), InputSettings(app), driveTokens) as T
        }
    }

    private val store = ProjectStore(app.filesDir.resolve("projects").apply { mkdirs() })
    private val ioLock = Mutex()
    private val transitionLock = Mutex()

    /** Local Drive link and the sync-account state; separate from [state] so syncs do not recompose the canvas. */
    private val driveSettings = DriveSettings(app)
    private var driveTokenRequester: DriveTokenRequester? = driveTokens
    private val tokenRouter = object : DriveTokenRequester {
        override suspend fun requestToken(): String =
            (driveTokenRequester ?: throw DriveException(0, "Google authorization is unavailable")).requestToken()

        override suspend fun invalidateToken(token: String) {
            driveTokenRequester?.invalidateToken(token)
        }
    }
    private val drive = driveTokens?.let { DriveRepository(tokenRouter, driveSettings, app.cacheDir, projectIoLock = ioLock) }

    fun bindDriveTokens(requester: DriveTokenRequester) { driveTokenRequester = requester }

    fun unbindDriveTokens(requester: DriveTokenRequester) {
        if (driveTokenRequester === requester) driveTokenRequester = null
    }
    private val _driveState = MutableStateFlow(
        DriveUiState(
            account = driveSettings.account?.toUi(),
            lastSyncMs = driveSettings.lastSyncMs,
            autoSync = driveSettings.autoSync,
        ),
    )
    val driveState: StateFlow<DriveUiState> = _driveState
    /** Upload started by [scheduleDriveAutoSync]; one at a time so a quick Save does not race itself. */
    private var autoSyncJob: Job? = null
    private val pendingAutoSync = LinkedHashMap<String, String>()

    /** Pressure calibration of every input device seen so far, keyed by `InputDevice.descriptor`. */
    private val calibrations = HashMap<String, InputCalibration>()

    /** Stylus and input settings of the session (spec/tools/m2-brush.md §4.3); see [setStylusSettings]. */
    private val _stylusSettings = MutableStateFlow(StylusSettings())
    /** Pen buttons, finger rule, palm mode and pressure curve preset of the session. */
    val stylusSettings: StateFlow<StylusSettings> = _stylusSettings

    // A document read on Main is an ordering barrier for tools, saves, undo and layer changes.
    // The next independent watercolor stroke may collect samples against the same target meanwhile.
    private var doc: Document = Document.create(1, 1)
        get() {
            if ((drying != null || lifted != null) && android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) publishDrying()
            return field
        }

    private class Drying(val document: Document, val engine: StrokeEngine)
    @Volatile private var drying: Drying? = null
    @Volatile private var lifted: Drying? = null

    // A dependent edit can force this hand-off. Normally the last packed frame is ready already.
    private fun startLiftedDrying() {
        val job = lifted ?: return
        lifted = null
        try {
            val task = job.engine.startDrying { canvas?.showWatercolor(job.engine) }
            canvas?.freezePreview()
            drying = job
            Dispatchers.Default.asExecutor().execute {
                task.run()
                viewModelScope.launch { if (drying === job) publishDrying() }
            }
        } catch (_: OutOfMemoryError) {
            failStroke(job.engine)
            _state.update { it.copy(canUndo = history.canUndo, canRedo = history.canRedo) }
        }
    }

    private fun publishDrying() {
        startLiftedDrying()
        val job = drying ?: return
        drying = null
        val patch = try {
            (job.engine.publishDryStroke() as? StrokeCommit.Pixels)?.patch
        } catch (_: OutOfMemoryError) {
            TilePool.shared.clearFree()
            job.engine.cancel()
            saveError.value = uiString(R.string.stroke_out_of_memory)
            null
        }
        canvas?.publishDryPreview(patch)
        if (patch != null) {
            history.push(TilePatchCommand(patch))
        } else {
            _state.update { it.copy(canUndo = history.canUndo, canRedo = history.canRedo) }
        }
    }

    /** Guides, symmetry and grid settings of [doc]; symmetry is view state, so it is never undone. */
    private var guides: GuideState = GuideState()
    /**
     * Undo history: 100 steps, but never more than a quarter of the process heap. The old 512 MB default could
     * exceed a 450 MB Android heap before a watercolor stroke even allocated its buffers.
     */
    private val history = History(
        maxBytes = (Runtime.getRuntime().maxMemory() / 4).coerceIn(64L shl 20, 192L shl 20),
    )
    // The view hierarchy owns the surface. The ViewModel survives an Activity recreation.
    private var canvasRef: java.lang.ref.WeakReference<CanvasView>? = null
    private val canvas: CanvasView? get() = canvasRef?.get()
    private var canvasStateJob: Job? = null
    private var stroke: StrokeEngine? = null
    private var dirtySinceSave = false
    private var editRevision = 0L
    private var savedRevision = 0L
    private var lastSaveSucceeded = true
    val saveError = MutableStateFlow<String?>(null)
    /** Size the GL canvas was last reset to; undo/redo of a canvas command resets it when it differs. */
    private var lastCanvasWidth = 1
    private var lastCanvasHeight = 1
    private var autosaveJob: Job? = null
    /** Timelapse of the open project and the debounced capture after a change. */
    private var timelapseStore: TimelapseStore? = null
    private var timelapseJob: Job? = null
    private var lastTimelapseFrameAt = 0L
    /** A filter is being computed on a worker: strokes are ignored until it lands. */
    private var filterBusy = false
    /** Tile versions of the last successful save: only what changed since is copied (debt 10). */
    private val saveTracker = SaveTracker()
    /** True while [doc] has a project directory that an incremental save can update. */
    private var docOnDisk = false
    /** Previous queued save; saves run one after another so their commits stay in write order. */
    private var saveJob: Job? = null
    /** True when the last save kept an older `thumb.png`; Home or leaving the studio refreshes it. */
    private var thumbStale = false
    private var strokeCounter = 0L
    private var strokeOnMask = false
    /** Metadata of the running stroke when it paints on a vector layer; null otherwise. */
    private var pendingVectorStroke: PendingVectorStroke? = null

    /**
     * Replay data of one interactive stroke on a [VectorLayer]. The path itself is taken from
     * [StrokeEngine.recordedPoints] on pen-up: those points already passed calibration and guide stages.
     */
    private data class PendingVectorStroke(
        val layerId: String,
        val brush: BrushParams,
        val color: Rgba,
        val mode: StrokeMode,
        val seed: Long,
        val zoom: Float,
        val viewRotation: Float,
        val symmetry: SymmetryConfig?,
    )

    /** Mode that was active before a stroke of the back of the pen switched to Erase; null outside such a stroke. */
    private var modeBeforePenEraser: BrushModeUi? = null

    // ---- animation ----
    /** Playback loop; null while stopped. */
    private var animPlayJob: Job? = null
    /** Bumped whenever playback starts or stops, so a cancelled loop cannot publish a stale stop. */
    private var animPlayToken = 0
    /** Ping-pong direction of the running playback. */
    private var animForward = true
    /** Last frame shown, kept when the user paints a static layer outside the frame group. */
    private var animFrameId: String? = null
    /** Per drawing track, the frame the animation panel restores when the track is selected again. */
    private val videoEditFrameIds = HashMap<String, String>()
    /** Fingerprint of the frames an onion overlay was built from. */
    private var onionSignature: Long? = null
    private var onionCache: List<OnionFrameUi> = emptyList()

    // ---- video preview ----

    /** 60 Hz preview loop; null while paused. */
    private var videoPlayJob: Job? = null
    /** Bumped on every stop, so a cancelled loop cannot publish a stale state. */
    private var videoPlayToken = 0
    /** The video panel is previewing a frame on the canvas; closing it restores the editing frame. */
    private var videoPreviewActive = false
    /** Node active before the video preview started, restored when the panel closes. */
    private var videoEditingActiveId: String? = null
    /** Running MP4 export; null while idle. */
    private var videoExportJob: Job? = null
    /** Cross-thread cancel flag of the exporter; it stops at the next frame boundary or codec timeout. */
    @Volatile
    private var videoExportCancelRequested = false
    /** Strokes, undo/redo and leaving the studio are blocked while this is true. */
    private var videoExportBusy = false

    // ---- video audio (S4) ----

    /** Offline mix preparation of the current audio revision; cancelled by the next edit. */
    private var audioMixJob: Job? = null
    /** Bumped on every mix request so a stale result is never published. */
    private var audioMixToken = 0
    /** Cached mixed M4A used by both preview and export; null until preparation finishes. */
    private var audioMixFile: File? = null
    /** Cache key of [audioMixFile]; a different key means a stale mix. */
    private var audioMixKey: String? = null
    /** Player of the same mix file; created lazily on the first play. */
    private val audioPreview = AudioPreviewPlayer { onAudioPreviewUnavailable() }
    /** Microphone recorder of the video track; null while not recording. */
    private var audioRecorder: AudioRecorder? = null
    /** Ticker of the recording duration shown by the panel. */
    private var audioRecordJob: Job? = null
    /** Playhead at the record tap; the finished clip is inserted there. */
    private var audioRecordStartTick = 0L
    private var audioRecordStartMs = 0L
    /** Descriptor of the device of the running stylus stroke; saved when the stroke ends, null otherwise. */
    private var strokeDevice: String? = null
    /** In-flight marching-ants contour computation of the selection mask. */
    private var contourJob: Job? = null
    /** Bumped for every contour request so a stale result is never published later. */
    private var contourRev = 0L
    /** Fingerprint of the mask the published contour was computed from (tile versions + identity). */
    private var contourSig: List<Long>? = null

    private var paintParams = BrushParams()
    private var eraseParams = BrushParams(size = 40f)

    /** Blend (smudge) keeps its own soft, large tip with a long pull so the smear is visible (spec §1.8). */
    private var blendParams = BrushParams(
        size = 60f,
        hardness = 0.4f,
        spacing = 0.1f,
        paint = PaintParams(pull = 0.9f),
    )

    /** User brushes ("Created", spec/tools/m2-brush.md §4.2), one `brush.json`-format file per brush. */
    private val userBrushes = UserBrushes(app.filesDir.resolve("brushes").resolve(UserBrushCodec.CATEGORY))

    /** Built-in preset catalog; read off the main thread once at start-up. */
    private val brushes = BrushLibrary(
        app.assets,
        userBrushes,
        app.getString(R.string.brush_category_created),
        app.getString(R.string.brush_category_imported),
    )

    /** Preset the PAINT and ERASE modes paint with, null until the library has picked its favourites. */
    private var paintBrush: Brush? = null
    private var eraseBrush: Brush? = null
    /** Preset parameters the open brush editor resets to, captured when the editor opens (spec §4.2). */
    private var editorBaseParams = BrushParams()
    /** Pending debounced render of the editor preview; a new change cancels the previous one. */
    private var editorRenderJob: Job? = null

    private val _state = MutableStateFlow(
        StudioUiState(
            palette = DefaultPalette.colors,
            layerPanelOpen = false,
            // View settings outlive the session (spec/tools/m0-m1-tools.md T1).
            lightBackground = prefs?.lightBackground ?: false,
            doubleTapFits = prefs?.doubleTapFits ?: true,
            timelapseEnabled = prefs?.timelapseEnabled ?: false,
        ),
    )
    val state: StateFlow<StudioUiState> = _state

    private val _projects = MutableStateFlow<List<ProjectCardUi>>(emptyList())
    val projects: StateFlow<List<ProjectCardUi>> = _projects

    /** Set by the UI when the user picks Export; the activity launches the system file picker. */
    val exportRequest = MutableStateFlow(false)

    /** Set by Share image; the activity encodes a PNG into the share cache and opens the chooser. */
    val shareRequest = MutableStateFlow(false)

    /** Set by Export as PSD; the activity launches the PSD file picker. */
    val psdRequest = MutableStateFlow(false)

    /** Export options while the dialog is open; null when it is closed. */
    val exportOptions = MutableStateFlow<ExportOptions?>(null)

    /** Set by the export dialog; the activity launches `CreateDocument("video/mp4")`. */
    val videoExportRequest = MutableStateFlow(false)

    /** Set by Import audio; the activity launches an `OpenDocument` picker for audio files. */
    val audioImportRequest = MutableStateFlow(false)

    /** Set when recording needs `RECORD_AUDIO`; the activity requests it and reports back. */
    val recordPermissionRequest = MutableStateFlow(false)

    /** Options of the confirmed video export, waiting for the SAF URI from the activity. */
    var pendingVideoExport: VideoExportOptions? = null
        private set

    /** Options the last confirmed export used; read by the activity when the file picker returns. */
    var pendingExport: ExportOptions? = null
        private set

    /** Set by [openHome]; the activity navigates back to Home and resets it. */
    val homeRequest = MutableStateFlow(false)

    init {
        history.onChanged = {
            lastFill = null
            markDirty()
            refreshFilterLayers()
            refreshLayers()
            scheduleTimelapse()
        }
        restoreToolPrefs()
        restoreInputSettings()
        syncBrushState()
        viewModelScope.launch(Dispatchers.IO) { ioLock.withLock { store.recoverInterrupted() } }
        viewModelScope.launch(Dispatchers.IO) { deleteStaleVideoExports() }
        refreshProjects()
        loadBrushes()
    }

    // ---- projects ----

    fun refreshProjects() {
        viewModelScope.launch(Dispatchers.IO) {
            val list = ioLock.withLock { store.list() }
            _projects.value = list.map { info ->
                val thumb = info.thumbFile?.takeIf { it.exists() }?.let {
                    android.graphics.BitmapFactory.decodeFile(it.path)?.asImageBitmap()
                }
                ProjectCardUi(info.id, info.name, info.modified, thumb)
            }
        }
    }

    fun newDocument(name: String, width: Int, height: Int) {
        viewModelScope.launch { createDocument(name, width, height) }
    }

    suspend fun createDocument(name: String, width: Int, height: Int): Boolean = transitionLock.withLock {
        if (!flushBeforeTransition()) return@withLock false
        val d = Document.create(width, height, name.ifBlank { uiString(R.string.untitled) }, defaultLayerName(1))
        // The first layer already carries the localized default name; the layers panel opens collapsed.
        setDocument(d, onDisk = false)
        _state.update { it.copy(layerPanelOpen = false) }
        dirtySinceSave = true
        editRevision++
        save()
        true
    }

    suspend fun openDocument(id: String) = transitionLock.withLock {
        while (true) {
            if (!flushBeforeTransition()) throw java.io.IOException(uiString(R.string.save_project_failed))
            val source = doc
            val revision = editRevision
            val loaded = withContext(Dispatchers.IO) { ioLock.withLock { ProjectIO.load(store.dirFor(id)) } }
            // Edits made during disk I/O must be saved before replacing the document. Reload the target
            // as it can be the same project, in which case that save changes its on-disk state.
            if (doc !== source || editRevision != revision || dirtySinceSave || saveJob?.isActive == true ||
                stroke != null || filterBusy
            ) continue
            setDocument(loaded, onDisk = true)
            break
        }
    }

    private fun setDocument(d: Document, onDisk: Boolean) {
        if (stroke != null) onStrokeCancel()
        publishDrying()
        finishShape(commit = false)
        finishTransform(apply = false)
        finishGradient(apply = false)
        finishLiquify(commit = false)
        // The transient path mode belongs to the document that is being left.
        exitPatternPath()
        // A recording belongs to the document that is being left; never insert it into the next one.
        abandonAudioRecording()
        // Leaving the studio is a preview exit: restore the frame the user was editing before saving.
        stopVideoPlayback(restoreEditingFrame = true)
        doc = d
        timelapseJob?.cancel()
        timelapseJob = null
        timelapseStore = TimelapseStore(store.dirFor(d.id))
        animPlayToken++
        animPlayJob?.cancel()
        animPlayJob = null
        animFrameId = null
        videoEditFrameIds.clear()
        videoPlayToken++
        videoPlayJob?.cancel()
        videoPlayJob = null
        videoPreviewActive = false
        videoEditingActiveId = null
        audioMixToken++
        audioMixJob?.cancel()
        audioMixJob = null
        audioMixFile = null
        audioMixKey = null
        audioPreview.release()
        onionSignature = null
        onionCache = emptyList()
        // The saved state belongs to the document that was just flushed, not to the new one.
        saveTracker.reset()
        docOnDisk = onDisk
        thumbStale = false
        if (onDisk) saveTracker.commitAll(d)
        guides = GuideJson.fromElement(d.guides)
        // A manifest without a centre (a new document) gets the symmetry centre of the canvas.
        if (guides.symmetry.center.x == 0f && guides.symmetry.center.y == 0f) {
            guides = guides.copy(
                symmetry = guides.symmetry.copy(center = SymmetryConfig.centred(d.width, d.height).center),
            )
        }
        history.clear()
        autosaveJob?.cancel()
        autosaveJob = null
        dirtySinceSave = false
        editRevision = 0L
        savedRevision = 0L
        stroke = null
        lastCanvasWidth = d.width
        lastCanvasHeight = d.height
        canvas?.setDocument(doc)
        _state.update {
            it.copy(
                canvasWidth = d.width,
                canvasHeight = d.height,
                timelapseFrames = timelapseStore?.frameCount ?: 0,
                paperColor = d.paper.color,
                paperVisible = d.paper.visible,
                gammaCorrect = d.gammaCorrect,
                adjustmentEditor = null,
                cloneSource = null,
                cloneOffset = null,
                video = null,
                videoPanelOpen = false,
                symmetry = symmetryUi(),
                ruler = rulerUi(),
                ellipse = ellipseUi(),
                lazy = lazyUi(),
                perspective = perspectiveUi(),
            )
        }
        adjustSession = null
        refreshFilterLayers()
        refreshLayers()
    }

    fun renameProject(id: String, name: String) = storeOp { store.rename(id, name) }
    fun duplicateProject(id: String) = storeOp { store.duplicate(id) }
    fun deleteProject(id: String) = storeOp { store.delete(id) }

    private fun storeOp(op: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                ioLock.withLock { op() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w("Painter", "Project operation failed", failure)
                saveError.value = uiString(R.string.project_operation_failed)
            }
            refreshProjects()
        }
    }

    // ---- canvas ----

    fun attachCanvas(view: CanvasView) {
        if (canvas === view) return
        canvas?.let(::detachCanvas)
        canvasRef = java.lang.ref.WeakReference(view)
        view.inputListener = this
        view.stylusSettings = _stylusSettings.value
        view.doubleTapFits = _state.value.doubleTapFits
        view.setLightBackground(_state.value.lightBackground)
        view.setDocument(doc)
        val viewState = view.viewState
        canvasStateJob = viewModelScope.launch {
            viewState.collect { vs ->
                _state.update {
                    it.copy(
                        viewZoom = vs.zoom,
                        canvasTransform = CanvasTransformUi(vs.zoom, vs.rotationDeg, vs.tx, vs.ty),
                    )
                }
            }
        }
    }

    fun detachCanvas(view: CanvasView) {
        if (canvas === view) {
            startLiftedDrying()
            view.cancelInput()
            if (stroke != null) onStrokeCancel()
            view.inputListener = null
            canvasStateJob?.cancel()
            canvasStateJob = null
            discardStrokePoints()
            canvasRef = null
        }
    }

    override fun onStrokeBegin(p: InputPoint, deviceDescriptor: String, penEraser: Boolean) {
        if (videoExportBusy) return
        startLiftedDrying()
        pendingVectorStroke = null
        // Painting while frames cycle would change target mid-stroke: stop on the frame that is on screen.
        if (_state.value.animation?.playing == true) setAnimationPlaying(false)
        // Video preview stops on the frame on screen too; that frame becomes the editing frame.
        if (videoPreviewActive || _state.value.video?.playing == true) commitVideoPreviewFrame()
        // A filter is computing on a copy of the layer; a stroke would land under it and be overwritten.
        if (filterBusy) return
        // The back of the pen (TOOL_TYPE_ERASER) erases with the erase brush for this stroke only (§4.3);
        // the previous mode comes back in onStrokeEnd/onStrokeCancel, also when the stroke is dropped.
        if (penEraser) enterPenEraserMode()
        val params = currentParams()
        val nextWet = !penEraser && _state.value.mode == BrushModeUi.PAINT && _state.value.tool != ToolUi.CLONE &&
            params.special is WatercolorParams && !params.buildup && params.paint.mixIn == 0f && params.paint.dilution == 0f
        val doc = (if (nextWet) drying?.document else null) ?: this.doc
        val node = doc.activeNode ?: return
        if (!node.visible || node.effectivelyLocked) return
        val maskTarget = doc.activeTarget == EditTarget.MASK && node.mask != null
        if (!maskTarget && node !is RasterLayer) return // groups and adjustment layers have no pixels to paint
        val layer = if (maskTarget) null else doc.activeRaster ?: return
        val s = _state.value
        if (layer is VectorLayer && (s.tool == ToolUi.CLONE || s.mode == BrushModeUi.BLEND)) {
            saveError.value = uiString(R.string.vector_operation_unsupported)
            return
        }
        val clone = if (s.tool == ToolUi.CLONE) cloneStroke(layer, p.x, p.y) else null
        if (s.tool == ToolUi.CLONE && clone == null) return // no source yet: the hint asks for a long-press
        val mode = if (clone != null) StrokeMode.CLONE else when (s.mode) {
            BrushModeUi.ERASE -> StrokeMode.ERASE
            // Smudge reads and writes layer pixels; masks have none, so Blend on a mask paints as before.
            BrushModeUi.BLEND -> if (layer != null) StrokeMode.BLEND else StrokeMode.PAINT
            BrushModeUi.PAINT -> StrokeMode.PAINT
        }
        val brush = if (clone != null) paintStrokeBrush() else strokeBrush()
        val calibration = calibrationFor(deviceDescriptor)
        strokeDevice = if (p.isStylus) deviceDescriptor else null
        // The stylus panel reports the pen that drew last, so its state line follows the device in use.
        if (p.isStylus) {
            panelDevice = deviceDescriptor
            if (_state.value.stylusPanelOpen) publishCalibration()
        }
        val vs = canvas?.viewState?.value
        val zoom = vs?.zoom ?: 1f
        val ctx = StrokeContext(
            zoom = zoom,
            clone = clone,
            calibration = calibration,
            viewRotation = Math.toRadians((vs?.rotationDeg ?: 0f).toDouble()).toFloat(),
            seed = HashRng.strokeSeed(strokeCounter++, STUDIO_BRUSH_ID),
            threads = STROKE_THREADS,
        )
        val target = if (layer == null) StrokeTarget.Mask(node.id) else StrokeTarget.Layer(layer.id)
        // Symmetry copies are fixed at stroke start (spec G4); symmetry itself is view state.
        val copies = if (guides.symmetry.on) guides.copies(Vec2(p.x, p.y)) else SymmetryCopies.NONE
        // Guides and the lazy rope are snapshotted per stroke too (spec G1.1): they never change mid-stroke.
        val stages = guides.buildStages(SnapContext(screenToDoc = 1f / zoom, brushSize = s.brushSize))
        val engine = StrokeEngine(
            doc, target, brush, brushes.resources(brush), s.color, mode, ctx,
            StrokeOptions(stages = stages, copies = copies, clip = doc.selection.coverageOrNull(), frameWatercolor = layer != null),
        )
        stroke = engine
        strokeOnMask = layer == null
        val watercolor = brush.params.special is WatercolorParams
        strokeBatchAtVsync = brush.params.size >= 200f && !watercolor
        strokeTiming = if (BuildConfig.DEBUG && (brush.params.size >= 200f || watercolor)) {
            BrushTiming(brush.id, brush.params.size)
        } else null
        // Only paint/erase paths can be replayed: smudge, clone and filter strokes depend on pixels that a
        // later replay would not see.
        pendingVectorStroke = if (layer is VectorLayer && (mode == StrokeMode.PAINT || mode == StrokeMode.ERASE)) {
            PendingVectorStroke(
                layerId = layer.id,
                brush = brush.params,
                color = s.color,
                mode = mode,
                seed = ctx.seed,
                zoom = zoom,
                viewRotation = ctx.viewRotation,
                symmetry = guides.symmetry.takeIf { it.on },
            )
        } else {
            null
        }
        if (engine.frameWatercolor && pendingVectorStroke == null && doc.selection.coverageOrNull() == null) {
            canvas?.enableWetWorker(engine, Dispatchers.Default.asExecutor())
        }
        engine.begin(p)
        if (layer == null) return // no live mask preview yet: the canvas refreshes when the stroke ends
        if (engine.directToLayer) {
            canvas?.invalidate(layer.id, engine.takeDirty())
        } else {
            canvas?.setStrokePreview(
                layer.id, engine.buffer, mode == StrokeMode.ERASE, engine.previewOpacity,
                engine.previewBlend, engine.previewBlendStrength,
                // Wet edges and adhesion (§1.7) are per pixel: upload the processed preview, not the raw buffer.
                if (engine.previewNeedsProcessing) engine::previewTile else null,
            )
            if (engine.frameWatercolor) {
                // Submit the first contact immediately. Further updates are paced by display frames.
                if (!engine.hasWetWorker || canvas?.showWatercolor(engine) == true) scheduleStrokeFrame()
            } else canvas?.invalidateStroke(engine.takeDirty())
        }
    }

    /**
     * Clone source of a stroke started at ([x], [y]): null while no source point is picked or the target is a
     * mask (clone needs layer pixels). The first stroke after the long-press fixes the offset, later strokes
     * reuse it so the copy follows the brush ([CloneSource.aligned]).
     */
    private fun cloneStroke(layer: RasterLayer?, x: Float, y: Float): CloneSource? {
        val s = _state.value
        val source = s.cloneSource ?: return null
        if (layer == null) return null
        val offset = s.cloneOffset ?: PointUi(x - source.x, y - source.y).also { o ->
            _state.update { it.copy(cloneOffset = o) }
        }
        return CloneSource(layerId = layer.id, offsetX = offset.x, offsetY = offset.y, aligned = true)
    }

    // A broad brush can hit the same tiles on several touch events before the display draws again.
    // Keep every real sample, but rasterize and upload those batches together once per frame.
    private val queuedStrokePoints = ArrayList<InputPoint>()
    private var strokeBatchAtVsync = false
    private class BrushTiming(val brushId: String, val size: Float) {
        var batches = 0
        var rasterPeakNs = 0L
        var previewPeakNs = 0L
        var rasterTotalNs = 0L
    }
    private var strokeTiming: BrushTiming? = null
    private var strokeFramePosted = false
    private val strokeFrame = Runnable {
        strokeFramePosted = false
        val engine = stroke ?: return@Runnable
        if (engine.frameWatercolor) {
            try {
                val more = canvas?.showWatercolor(engine) == true
                if (more) scheduleStrokeFrame()
            } catch (_: OutOfMemoryError) {
                failStroke(engine)
            }
        } else drainStrokePoints(engine)
    }

    private fun scheduleStrokeFrame() {
        val view = canvas ?: return
        if (!strokeFramePosted) {
            strokeFramePosted = true
            view.postOnAnimation(strokeFrame)
        }
    }

    override fun onStrokeMove(points: List<InputPoint>) {
        val engine = stroke ?: return
        val view = canvas
        if (engine.frameWatercolor) {
            renderStrokePoints(engine, points, preview = false)
            if (stroke === engine) scheduleStrokeFrame()
        } else if (view != null && strokeBatchAtVsync && !strokeOnMask) {
            for (point in points) if (!point.predicted) queuedStrokePoints.add(point)
            if (queuedStrokePoints.isNotEmpty()) scheduleStrokeFrame()
        } else {
            drainStrokePoints(engine)
            if (stroke === engine) renderStrokePoints(engine, points)
        }
    }

    private fun drainStrokePoints(engine: StrokeEngine, preview: Boolean = true) {
        if (strokeFramePosted) canvas?.removeCallbacks(strokeFrame)
        strokeFramePosted = false
        if (queuedStrokePoints.isEmpty()) return
        renderStrokePoints(engine, queuedStrokePoints, preview)
        queuedStrokePoints.clear()
    }

    private fun renderStrokePoints(engine: StrokeEngine, points: List<InputPoint>, preview: Boolean = true) {
        try {
            val timing = strokeTiming
            val start = if (timing != null) System.nanoTime() else 0L
            engine.add(points)
            val rasterEnd = if (timing != null) System.nanoTime() else 0L
            if (preview) flushStroke(engine)
            if (timing != null) {
                timing.batches++
                val raster = rasterEnd - start
                timing.rasterTotalNs += raster
                timing.rasterPeakNs = maxOf(timing.rasterPeakNs, raster)
                if (preview) timing.previewPeakNs = maxOf(timing.previewPeakNs, System.nanoTime() - rasterEnd)
            }
        } catch (e: OutOfMemoryError) {
            failStroke(engine)
        }
    }

    override fun onStrokeEnd() {
        restorePenEraserMode()
        val engine = stroke ?: run {
            pendingVectorStroke = null
            return
        }
        val timing = strokeTiming
        val penUpStart = if (timing != null) System.nanoTime() else 0L
        drainStrokePoints(engine, preview = false)
        if (stroke !== engine) return
        val pending = pendingVectorStroke
        pendingVectorStroke = null
        stroke = null
        val document = doc
        val layerId = document.activeId ?: return
        val commit = try {
            if (engine.frameWatercolor && pending == null && !strokeOnMask) {
                val job = Drying(document, engine)
                strokeTiming = null
                _state.update { it.copy(canUndo = true, canRedo = false) }
                if (engine.hasWetWorker) {
                    canvas?.showWatercolor(engine)
                    lifted = job
                    engine.closeWetInput {
                        viewModelScope.launch { if (lifted === job) startLiftedDrying() }
                    }
                } else {
                    lifted = job
                    startLiftedDrying()
                }
                saveInputSettingsAfterStroke()
                rememberColor(_state.value.color)
                return
            }
            engine.end()
        } catch (e: OutOfMemoryError) {
            failStroke(engine)
            return
        }
        strokeTiming = null
        if (timing != null) {
            Log.d(
                "PainterBrushTiming",
                "brush=${timing.brushId} size=${timing.size} batches=${timing.batches}" +
                    " rasterTotalMs=${timing.rasterTotalNs / 1e6} rasterPeakMs=${timing.rasterPeakNs / 1e6}" +
                    " previewPeakMs=${timing.previewPeakNs / 1e6} penUpMs=${(System.nanoTime() - penUpStart) / 1e6}",
            )
        }
        saveInputSettingsAfterStroke()
        if (strokeOnMask) {
            (commit as? StrokeCommit.Mask)?.let { history.push(MaskPatchCommand(it.patch)) }
            canvas?.invalidate(null, null)
            return
        }
        if (!engine.directToLayer) canvas?.setStrokePreview(layerId, null, false, 1f)
        val patch = (commit as? StrokeCommit.Pixels)?.patch
        if (patch != null) {
            if (pending != null && pending.layerId == patch.layerId) {
                pushVectorStroke(pending, engine, patch)
            } else {
                history.push(TilePatchCommand(patch))
            }
            canvas?.invalidate(patch.layerId, patch.after.keys)
        }
        if (_state.value.mode == BrushModeUi.PAINT && _state.value.tool != ToolUi.CLONE) rememberColor(_state.value.color)
    }

    /**
     * Records the finished interactive stroke of a vector layer: the raster cache already holds its pixels,
     * so one [VectorStrokeCommand] restores both the cache patch and the path list on undo/redo.
     */
    private fun pushVectorStroke(pending: PendingVectorStroke, engine: StrokeEngine, patch: TilePatch) {
        val layer = doc.findNode(pending.layerId) as? VectorLayer ?: run {
            history.push(TilePatchCommand(patch))
            return
        }
        val points = engine.recordedPoints().map(VectorPoint::from)
        if (points.isEmpty()) {
            history.push(TilePatchCommand(patch))
            return
        }
        val before = layer.strokes.toList()
        layer.appendStroke(
            VectorStroke(
                points = points,
                brush = pending.brush,
                color = pending.color,
                mode = pending.mode,
                seed = pending.seed,
                zoom = pending.zoom,
                viewRotation = pending.viewRotation,
                symmetry = pending.symmetry,
            ),
        )
        history.push(
            VectorStrokeCommand(
                layerId = layer.id,
                beforeStrokes = before,
                afterStrokes = layer.strokes.toList(),
                patch = patch,
                name = if (pending.mode == StrokeMode.ERASE) "Erase" else "Vector stroke",
            ),
        )
    }

    /**
     * A stroke could not allocate its buffers. Free the pooled tiles, roll the stroke back and say so instead of
     * letting the OutOfMemoryError take the main thread down (which the system reports as an ANR).
     */
    private fun failStroke(engine: StrokeEngine) {
        if (lifted?.engine === engine) lifted = null
        stroke = null
        discardStrokePoints()
        pendingVectorStroke = null
        TilePool.shared.clearFree()
        runCatching { engine.cancel() }
        val layerId = doc.activeId
        if (layerId != null) {
            if (engine.directToLayer) canvas?.invalidate(layerId, null)
            else canvas?.setStrokePreview(layerId, null, false, 1f)
        }
        android.widget.Toast.makeText(
            getApplication(),
            uiString(R.string.stroke_out_of_memory),
            android.widget.Toast.LENGTH_LONG,
        ).show()
    }

    override fun onStrokeCancel() {
        restorePenEraserMode()
        strokeDevice = null
        discardStrokePoints()
        val engine = stroke ?: run {
            pendingVectorStroke = null
            return
        }
        pendingVectorStroke = null
        stroke = null
        engine.cancel()
        val layerId = doc.activeId ?: return
        if (engine.directToLayer) canvas?.invalidate(layerId, null)
        else canvas?.setStrokePreview(layerId, null, false, 1f)
    }

    private fun discardStrokePoints() {
        if (strokeFramePosted) canvas?.removeCallbacks(strokeFrame)
        strokeFramePosted = false
        queuedStrokePoints.clear()
        strokeTiming = null
    }

    private fun flushStroke(engine: StrokeEngine) {
        if (strokeOnMask) return
        val dirty = engine.takeDirty()
        if (dirty.isEmpty()) return
        if (engine.directToLayer) canvas?.invalidate(doc.activeId, dirty) else canvas?.invalidateStroke(dirty)
    }

    override fun onUndoGesture() = undo()
    override fun onRedoGesture() = redo()

    /** A pen button assigned to the brush browser was clicked (spec/tools/m2-brush.md §4.3). */
    override fun onBrushBrowserToggle() = toggleBrushBrowser()

    override fun onLongPress(docX: Float, docY: Float) {
        // In the clone tool the long press picks the clone source instead of an eyedropper sample.
        if (_state.value.tool == ToolUi.CLONE) {
            _state.update { it.copy(cloneSource = PointUi(docX, docY), cloneOffset = null) }
            return
        }
        val layerId = doc.activeId
        viewModelScope.launch {
            val picked = withContext(Dispatchers.Default) {
                Eyedropper(doc, PickSource.CANVAS, layerId, diameter = 1).sample(docX, docY)
            }
            picked?.let { setColor(it, commit = true) }
        }
    }

    /**
     * Eyedropper sampled by a pen touch with the primary button held (spec/tools/m2-brush.md §4.3): the same
     * sample as the finger long press, without its clone-source special case.
     */
    override fun onPickColor(x: Float, y: Float) {
        val layerId = doc.activeId
        viewModelScope.launch {
            val picked = withContext(Dispatchers.Default) {
                Eyedropper(doc, PickSource.CANVAS, layerId, diameter = 1).sample(x, y)
            }
            picked?.let { setColor(it, commit = true) }
        }
    }

    // ---- pen ----

    /** Switches to Erase for a stroke of the back of the pen; [restorePenEraserMode] brings the tip's mode back. */
    private fun enterPenEraserMode() {
        val mode = _state.value.mode
        if (mode == BrushModeUi.ERASE) return
        modeBeforePenEraser = mode
        _state.update { it.copy(mode = BrushModeUi.ERASE) }
        syncBrushState()
    }

    /** Restores the mode of the tip after a stroke of the back of the pen; no-op outside such a stroke. */
    private fun restorePenEraserMode() {
        val mode = modeBeforePenEraser ?: return
        modeBeforePenEraser = null
        _state.update { it.copy(mode = mode) }
        syncBrushState()
    }

    // ---- brush ----

    override fun setMode(mode: BrushModeUi) {
        finishTransform(apply = true)
        finishGradient(apply = true)
        finishShape(commit = true)
        _state.update { it.copy(mode = mode, tool = ToolUi.BRUSH, selectionDraft = null, selectionDraftPath = null) }
        syncBrushState()
    }

    override fun toggleBrushBrowser() = _state.update { it.copy(brushBrowserOpen = !it.brushBrowserOpen) }

    // ---- brush editor (spec/tools/m2-brush.md §4.2) ----

    /**
     * Opens the editor on a working copy of the current mode's brush. The browser closes, and the preset the
     * Reset button restores is captured now: the preset's parameters for Paint and Erase — for an own brush the
     * copy in its file — and the studio Blend tip for Blend, which has no preset.
     */
    override fun openBrushEditor() {
        val brush = currentBrush
        val saved = if (brush != null && UserBrushCodec.isUser(brush.id)) userBrushes.find(brush.id) ?: brush else brush
        editorBaseParams = saved?.params ?: blendParams
        _state.update {
            it.copy(
                brushBrowserOpen = false,
                editorParams = currentParams(),
                editorPreview = null,
                editorBrushName = brush?.name?.get(Locale.getDefault().language).orEmpty(),
                editorHasTexture = brush?.resources?.texture != null,
            )
        }
        scheduleEditorPreview(delayMs = 0)
    }

    override fun updateEditor(params: BrushParams) {
        if (_state.value.editorParams == null) return
        _state.update { it.copy(editorParams = params) }
        scheduleEditorPreview()
    }

    override fun resetEditor() {
        if (_state.value.editorParams == null) return
        _state.update { it.copy(editorParams = editorBaseParams) }
        scheduleEditorPreview()
    }

    override fun confirmEditor() {
        val params = _state.value.editorParams ?: return
        updateParams { params }
        val brush = currentBrush
        closeBrushEditor()
        // An edit of an own brush is written back to its file, so it outlives the session and Reset restores it.
        if (brush != null && UserBrushCodec.isUser(brush.id)) {
            val edited = brush.copy(params = params)
            viewModelScope.launch {
                if (withContext(Dispatchers.IO) { writeUserBrush(edited) }) adoptUserBrush(edited)
            }
        }
    }

    /**
     * "Save as" (spec/tools/m2-brush.md §4.2): stores the working copy as a new user brush named [name] in the
     * Created category, with the resources and the id of the brush it was made from as its parent, makes it the
     * brush of the current mode and closes the editor.
     */
    override fun saveBrushAs(name: String) {
        val params = _state.value.editorParams ?: return
        val base = currentBrush
        val brush = UserBrushCodec.create(
            parentId = base?.id,
            name = name,
            params = params,
            resources = base?.resources ?: ResourceRefs(),
        )
        viewModelScope.launch {
            if (!withContext(Dispatchers.IO) { writeUserBrush(brush) }) return@launch
            // Selecting the copy is what the browser would do with it; it also saves the preset of the mode.
            selectBrush(brush.id)
            closeBrushEditor()
        }
    }

    override fun renameBrush(id: String, name: String) {
        val stored = userBrushes.find(id) ?: return
        val renamed = stored.copy(name = BrushName(UserBrushCodec.cleanName(name, stored.name.text)))
        viewModelScope.launch {
            if (withContext(Dispatchers.IO) { writeUserBrush(renamed) }) adoptUserBrush(renamed)
        }
    }

    /** Deletes user brush [id]; a mode that painted with it falls back to the default preset of that mode (§4.4). */
    override fun deleteBrush(id: String) {
        if (!UserBrushCodec.isUser(id)) return
        viewModelScope.launch {
            if (!withContext(Dispatchers.IO) { eraseUserBrush(id) }) return@launch
            if (paintBrush?.id == id) {
                paintBrush = defaultBrush(FAVORITE_PAINT)
                paintBrush?.let { paintParams = it.params }
            }
            if (eraseBrush?.id == id) {
                eraseBrush = defaultBrush(FAVORITE_ERASE)
                eraseBrush?.let { eraseParams = it.params }
            }
            publishBrushes()
            syncBrushState()
            saveBrushPrefs()
        }
    }

    /** Writes [brush] to the file of its id and republishes the catalog; false when the file cannot be written. */
    private fun writeUserBrush(brush: Brush): Boolean {
        if (!userBrushes.save(brush)) return false
        brushes.setCreated(userBrushes.brushes)
        return true
    }

    /** Deletes the file of user brush [id] and republishes the catalog; false when it cannot be removed. */
    private fun eraseUserBrush(id: String): Boolean {
        if (!userBrushes.remove(id)) return false
        brushes.setCreated(userBrushes.brushes)
        return true
    }

    /** Puts a saved or renamed user brush into the modes that painted with it and into the browser. */
    private fun adoptUserBrush(brush: Brush) {
        if (paintBrush?.id == brush.id) paintBrush = brush
        if (eraseBrush?.id == brush.id) eraseBrush = brush
        publishBrushes()
        syncBrushState()
    }

    /**
     * Imports [fileName] (own `.pbrush`/`.pbrushes`, MyPaint, GIMP, Krita, Procreate or a PNG/JPG head/texture)
     * and stores every readable brush in the Imported folder. Runs the parsers and writes off the main thread;
     * returns the number of stored brushes and throws [BrushImport.BrushFileException] for a bad file.
     */
    override suspend fun importBrush(fileName: String, bytes: ByteArray, asTexture: Boolean): Int {
        val parsed = withContext(Dispatchers.IO) { BrushImport.parse(fileName, bytes, asTexture) }
        val stored = withContext(Dispatchers.IO) {
            parsed.brushes.mapNotNull {
                userBrushes.saveImported(fileName, it, uiString(R.string.imported_brush_name))
            }
        }
        if (stored.isEmpty()) return 0
        brushes.setCreated(userBrushes.brushes)
        publishBrushes()
        // Paint with the first imported brush, so the import is immediately visible on the canvas.
        val first = stored.first()
        if (_state.value.mode == BrushModeUi.ERASE) {
            eraseBrush = first
            eraseParams = first.params
        } else {
            paintBrush = first
            paintParams = first.params
        }
        syncBrushState()
        saveBrushPrefs()
        return stored.size
    }

    override fun exportBrushName(): String {
        val brush = currentBrush
        val fallback = if (_state.value.mode == BrushModeUi.BLEND) {
            uiString(R.string.brush_default_blend_name)
        } else {
            uiString(R.string.brush_default_name)
        }
        val base = brush?.name?.text?.ifBlank { null } ?: fallback
        return base.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(64)
    }

    override fun exportBrushBytes(): ByteArray? {
        val brush = currentBrush ?: Brush(
            id = "export.blend",
            name = BrushName(uiString(R.string.brush_default_blend_name)),
            params = blendParams,
        )
        return runCatching {
            val out = ByteArrayOutputStream()
            BrushIO.writePbrush(brush, emptyMap(), out) { ref -> brushes.assetBytes(ref) }
            out.toByteArray()
        }.getOrNull()
    }

    override fun exportBrushPackBytes(): ByteArray? {
        val all = userBrushes.brushes
        if (all.isEmpty()) return null
        return runCatching {
            val out = ByteArrayOutputStream()
            val entries = all.map { BrushIO.PackEntry(it, emptyMap()) }
            BrushIO.writePack("Painter brushes", entries, out) { ref -> brushes.assetBytes(ref) }
            out.toByteArray()
        }.getOrNull()
    }

    /** Default preset of [mode] (`PAINT`, `ERASE`): its favourite from the index, else the first built-in preset. */
    private fun defaultBrush(mode: String): Brush? =
        brushes.favorites(mode).firstOrNull()?.let { brushes.find(it) }
            ?: brushes.categories.firstOrNull { it.id != UserBrushCodec.CATEGORY }?.brushes?.firstOrNull()

    override fun cancelEditor() = closeBrushEditor()

    /** Drops the working copy and the pending preview; the current brush keeps its parameters. */
    private fun closeBrushEditor() {
        editorRenderJob?.cancel()
        editorRenderJob = null
        _state.update {
            it.copy(editorParams = null, editorPreview = null, editorBrushName = "", editorHasTexture = false)
        }
    }

    /**
     * Renders the editor preview off the main thread, [delayMs] after the last change; the previous render is
     * cancelled, so a fast drag of a slider only paints once it settles. A result whose parameters are no longer
     * the working copy is dropped.
     */
    private fun scheduleEditorPreview(delayMs: Long = EDITOR_PREVIEW_DELAY_MS) {
        editorRenderJob?.cancel()
        val params = _state.value.editorParams ?: return
        val brush = strokeBrush(params)
        editorRenderJob = viewModelScope.launch {
            if (delayMs > 0) delay(delayMs)
            val bitmap = withContext(Dispatchers.Default) {
                // Texture softness and invert are baked into the image when the resources are built (§1.4), so the
                // preview decodes them from the working copy instead of the per-preset cache.
                val resources: BrushResources = brushes.editedResources(brush)
                runCatching { BrushPreviewRenderer.render(brush, resources) }.getOrNull()
            } ?: return@launch
            _state.update { if (it.editorParams == params) it.copy(editorPreview = bitmap.asImageBitmap()) else it }
        }
    }

    override fun toggleStylusPanel() {
        publishCalibration()
        _state.update { it.copy(stylusPanelOpen = !it.stylusPanelOpen) }
    }

    override fun selectBrush(id: String) {
        val brush = brushes.find(id) ?: return
        if (_state.value.mode == BrushModeUi.ERASE) {
            eraseBrush = brush
            eraseParams = brush.params
        } else {
            paintBrush = brush
            paintParams = brush.params
        }
        syncBrushState()
        _state.update { it.copy(brushBrowserOpen = false) }
        saveBrushPrefs()
    }

    /**
     * Reads the brush catalog — the stock presets and the user brushes of the Created folder — off the main
     * thread, publishes its categories and seeds the quick parameters of both modes from the favourite preset
     * of that mode.
     */
    private fun loadBrushes() {
        viewModelScope.launch(Dispatchers.IO) {
            brushes.load()
            val paint = brushes.favorites(FAVORITE_PAINT).firstOrNull()?.let { brushes.find(it) }
            val erase = brushes.favorites(FAVORITE_ERASE).firstOrNull()?.let { brushes.find(it) }
            if (paintBrush == null && paint != null) {
                paintBrush = paint
                paintParams = paint.params
            }
            if (eraseBrush == null && erase != null) {
                eraseBrush = erase
                eraseParams = erase.params
            }
            // A stored id restores even a user brush: the Created folder is in the same index as the presets.
            restoreBrushPrefs()
            // Decoding the images of the initial presets happens here, not on the first stroke.
            listOfNotNull(paintBrush, eraseBrush).forEach { brushes.resources(it) }
            publishBrushes()
            syncBrushState()
        }
    }

    /** Republishes the catalog to the browser and the editor: the categories with localized names and brush names. */
    private fun publishBrushes() {
        val lang = if (Locale.getDefault().language == "ru") "ru" else "en"
        val categories = brushes.categories.map { category ->
            BrushCategoryUi(
                category.id,
                category.name,
                category.brushes.map { BrushItemUi(it.id, it.name.get(lang), UserBrushCodec.isUser(it.id)) },
            )
        }
        _state.update { it.copy(brushCategories = categories) }
    }

    /** Preset of the current mode; null for [BrushModeUi.BLEND], which always paints with the studio brush. */
    private val currentBrush: Brush?
        get() = when (_state.value.mode) {
            BrushModeUi.PAINT -> paintBrush
            BrushModeUi.ERASE -> eraseBrush
            BrushModeUi.BLEND -> null
        }

    /**
     * Brush of the current mode with the quick size/opacity/flow/hardness edits applied on top of the preset;
     * the studio brush stands in while the library is not loaded and for [BrushModeUi.BLEND].
     */
    private fun strokeBrush(params: BrushParams = currentParams()): Brush =
        (currentBrush ?: Brush.of(params, STUDIO_BRUSH_ID)).copy(params = params)

    /** Paint preset with the quick PAINT params; the clone tool paints with these whatever the brush mode. */
    private fun paintStrokeBrush(): Brush {
        val params = paintParams
        return (paintBrush ?: Brush.of(params, STUDIO_BRUSH_ID)).copy(params = params)
    }

    // ---- selection tools ----

    /** Drag origin in document pixels (clamped to the canvas). */
    private var toolStartX = 0f
    private var toolStartY = 0f

    /** Lasso trail in document pixels while dragging (points closer than 2 px are merged). */
    private val lassoPoints = ArrayList<PointUi>()

    /** A liquify draft always writes and restores pixels on the layer where it began. */
    private data class LiquifyDraft(val layer: RasterLayer, val session: LiquifySession)
    private var liquify: LiquifyDraft? = null

    override val toolActive: Boolean
        get() = _state.value.tool == ToolUi.TRANSFORM || _state.value.tool == ToolUi.FILL ||
            _state.value.tool == ToolUi.GRADIENT || _state.value.tool == ToolUi.SHAPE ||
            _state.value.tool == ToolUi.LIQUIFY || _state.value.tool.isSelectionTool ||
            _state.value.tool.isLassoContent ||
            (_state.value.tool == ToolUi.MATERIAL && _state.value.materialSpec != null) ||
            (_state.value.tool == ToolUi.PATTERN_PATH && _state.value.patternPath != null)

    override fun selectTool(tool: ToolUi) {
        if (tool != ToolUi.TRANSFORM) finishTransform(apply = true)
        if (tool != ToolUi.GRADIENT) finishGradient(apply = true)
        if (tool != ToolUi.SHAPE) finishShape(commit = true)
        if (tool != ToolUi.LIQUIFY) finishLiquify(commit = true)
        if (tool != ToolUi.MATERIAL) materialCancel()
        if (tool != ToolUi.PATTERN_PATH) clearPatternPath()
        // Choosing the tool from the menu after a restart brings back the material of the last session.
        if (tool == ToolUi.MATERIAL) restoreMaterialPrefs()
        _state.update { it.copy(tool = tool, selectionDraft = null, selectionDraftPath = null) }
        if (tool == ToolUi.TRANSFORM) startTransform()
    }

    /**
     * Pattern path (spec §21): arms the transient path mode with [spec] and its two tile colours. A drag
     * repeats the pattern along the gesture and a tap places one tile; each gesture is one history step.
     */
    override fun selectPatternPath(spec: PatternPathSpec, background: Rgba, ink: Rgba) {
        if (filterBusy) return
        finishShape(commit = true)
        finishTransform(apply = true)
        finishGradient(apply = true)
        finishLiquify(commit = true)
        materialCancel()
        commitPendingOpacity()
        patternPathPoints = null
        patternPathLayerId = null
        _state.update {
            it.copy(tool = ToolUi.PATTERN_PATH, patternPath = PatternPathUi(spec, background, ink))
        }
    }

    /** Leaves the pattern path mode; an open gesture is dropped and committed paths stay. */
    override fun exitPatternPath() {
        clearPatternPath()
        if (_state.value.tool == ToolUi.PATTERN_PATH) {
            _state.update { it.copy(tool = ToolUi.BRUSH) }
        }
    }

    /** Drops the pattern path settings and any open gesture without touching the layer. */
    private fun clearPatternPath() {
        patternPathPoints = null
        patternPathLayerId = null
        if (_state.value.patternPath != null) _state.update { it.copy(patternPath = null) }
    }

    /** Picks the material and enters its tool; the next drag paints and a tap stamps once. */
    override fun selectMaterial(spec: MaterialSpec) {
        rememberMaterial(spec, MaterialMode.PAINT)
        selectTool(ToolUi.MATERIAL)
    }

    /** Star or unstar [kind] in the material dialog; the set outlives the session. */
    override fun toggleMaterialFavourite(kind: MaterialKind) {
        val favourites = MaterialPrefsCodec.toggleFavourite(_state.value.materialFavourites, kind)
        _state.update { it.copy(materialFavourites = favourites) }
        prefs?.materialFavourites = favourites
    }

    private fun clampX(x: Float) = x.coerceIn(0f, doc.width.toFloat())
    private fun clampY(y: Float) = y.coerceIn(0f, doc.height.toFloat())

    private fun rejectVectorRasterEdit(): Boolean {
        if (doc.activeNode !is VectorLayer) return false
        saveError.value = uiString(R.string.vector_operation_unsupported)
        return true
    }

    private fun ToolUi.modifiesRasterPixels(): Boolean = this == ToolUi.LIQUIFY || this == ToolUi.SHAPE ||
        this == ToolUi.GRADIENT || this == ToolUi.MATERIAL || this == ToolUi.PATTERN_PATH ||
        this == ToolUi.LASSO_FILL || this == ToolUi.LASSO_ERASE

    /** Outline of the ellipse inscribed in the bounding box of two document-space corners. */
    private fun ellipseOutline(x0: Float, y0: Float, x1: Float, y1: Float): List<PointUi> {
        val poly = EllipseShape(
            (x0 + x1) / 2f,
            (y0 + y1) / 2f,
            if (x1 > x0) (x1 - x0) / 2f else (x0 - x1) / 2f,
            if (y1 > y0) (y1 - y0) / 2f else (y0 - y1) / 2f,
        ).toPolygon()
        return List(poly.size / 2) { PointUi(poly[it * 2], poly[it * 2 + 1]) }
    }

    override fun onToolDown(x: Float, y: Float) {
        if (filterBusy) return
        if (_state.value.tool.modifiesRasterPixels() && rejectVectorRasterEdit()) return
        if (doc.activeNode is FilterLayer &&
            (_state.value.tool == ToolUi.BRUSH || _state.value.tool == ToolUi.CLONE || _state.value.tool == ToolUi.LIQUIFY)
        ) return
        if (_state.value.tool == ToolUi.PATTERN_PATH) {
            patternPathDown(x, y)
            return
        }
        if (_state.value.tool == ToolUi.MATERIAL) {
            materialDown(x, y)
            return
        }
        if (_state.value.tool == ToolUi.LIQUIFY) {
            liquifyDown(x, y)
            return
        }
        if (_state.value.tool == ToolUi.SHAPE) {
            shapeDown(x, y)
            return
        }
        if (!toolActive) return
        if (_state.value.tool == ToolUi.TRANSFORM) {
            transformDown(x, y)
            return
        }
        if (_state.value.tool == ToolUi.GRADIENT) {
            gradientDown(x, y)
            return
        }
        if (_state.value.tool == ToolUi.FILL) return
        toolStartX = clampX(x)
        toolStartY = clampY(y)
        lassoPoints.clear()
        when (_state.value.tool) {
            ToolUi.SELECT_ELLIPSE -> {
                val outline = ellipseOutline(toolStartX, toolStartY, toolStartX, toolStartY)
                _state.update { it.copy(selectionDraftPath = outline) }
            }
            ToolUi.SELECT_LASSO, ToolUi.LASSO_FILL, ToolUi.LASSO_ERASE -> {
                lassoPoints.add(PointUi(toolStartX, toolStartY))
                val trail = lassoPoints.toList()
                _state.update { it.copy(selectionDraftPath = trail) }
            }
            ToolUi.SELECT_WAND -> Unit
            else -> _state.update { it.copy(selectionDraft = RectUi(toolStartX, toolStartY, toolStartX, toolStartY)) }
        }
    }

    override fun onToolMove(x: Float, y: Float) {
        if (_state.value.tool == ToolUi.PATTERN_PATH) {
            patternPathMove(x, y)
            return
        }
        if (_state.value.tool == ToolUi.MATERIAL) {
            materialMove(x, y)
            return
        }
        if (_state.value.tool == ToolUi.LIQUIFY) {
            liquifyMove(x, y)
            return
        }
        if (_state.value.tool == ToolUi.SHAPE) {
            shapeMove(x, y, force = false)
            return
        }
        if (!toolActive) return
        if (_state.value.tool == ToolUi.TRANSFORM) {
            transformMoveTo(x, y)
            return
        }
        if (_state.value.tool == ToolUi.GRADIENT) {
            gradientMove(x, y, force = false)
            return
        }
        if (_state.value.tool == ToolUi.FILL) return
        val cx = clampX(x)
        val cy = clampY(y)
        if (_state.value.tool == ToolUi.SELECT_WAND) return
        when (_state.value.tool) {
            ToolUi.SELECT_ELLIPSE -> {
                val outline = ellipseOutline(toolStartX, toolStartY, cx, cy)
                _state.update { it.copy(selectionDraftPath = outline) }
            }
            ToolUi.SELECT_LASSO, ToolUi.LASSO_FILL, ToolUi.LASSO_ERASE -> {
                val last = lassoPoints.lastOrNull()
                if (last == null || (cx - last.x) * (cx - last.x) + (cy - last.y) * (cy - last.y) >= 4f) {
                    lassoPoints.add(PointUi(cx, cy))
                    val trail = lassoPoints.toList()
                    _state.update { it.copy(selectionDraftPath = trail) }
                }
            }
            else -> _state.update {
                it.copy(
                    selectionDraft = RectUi(minOf(toolStartX, cx), minOf(toolStartY, cy), maxOf(toolStartX, cx), maxOf(toolStartY, cy)),
                )
            }
        }
    }

    override fun onToolUp(x: Float, y: Float) {
        if (_state.value.tool.modifiesRasterPixels() && rejectVectorRasterEdit()) return
        if (_state.value.tool == ToolUi.PATTERN_PATH) {
            patternPathUp(x, y)
            return
        }
        if (_state.value.tool == ToolUi.MATERIAL) {
            materialUp(x, y)
            return
        }
        if (_state.value.tool == ToolUi.LIQUIFY) {
            liquifyMove(x, y)
            liquify?.session?.end()
            return
        }
        if (_state.value.tool == ToolUi.SHAPE) {
            shapeUp(x, y)
            return
        }
        if (!toolActive) return
        if (_state.value.tool == ToolUi.TRANSFORM) {
            transformMoveTo(x, y)
            transformUp()
            return
        }
        if (_state.value.tool == ToolUi.GRADIENT) {
            gradientUp(x, y)
            return
        }
        if (_state.value.tool == ToolUi.FILL) {
            bucketAt(clampX(x), clampY(y))
            return
        }
        val tool = _state.value.tool
        onToolMove(x, y)
        val draft = _state.value.selectionDraft
        val trail = lassoPoints.toList()
        _state.update { it.copy(selectionDraft = null, selectionDraftPath = null) }
        lassoPoints.clear()
        when (tool) {
            ToolUi.SELECT_WAND -> {
                wandAt(clampX(x), clampY(y))
                return
            }
            ToolUi.SELECT_ELLIPSE -> {
                val rect = RectUi.between(toolStartX, toolStartY, clampX(x), clampY(y)) ?: return
                val shape = EllipseShape(rect.left + rect.width / 2f, rect.top + rect.height / 2f, rect.width / 2f, rect.height / 2f)
                SelectionEdits.shape(doc, shape, SelectMode.NEW, aa = true)?.let { exec(it) }
            }
            ToolUi.SELECT_LASSO -> {
                if (trail.size < 3) return
                val poly = FloatArray(trail.size * 2)
                trail.forEachIndexed { i, p -> poly[i * 2] = p.x; poly[i * 2 + 1] = p.y }
                SelectionEdits.shape(doc, PolyShape(poly), SelectMode.NEW, aa = true)?.let { exec(it) }
            }
            ToolUi.LASSO_FILL, ToolUi.LASSO_ERASE -> {
                if (trail.size < 3) return
                val layer = doc.activeRaster ?: return
                val poly = FloatArray(trail.size * 2)
                trail.forEachIndexed { i, p -> poly[i * 2] = p.x; poly[i * 2 + 1] = p.y }
                val patch = LassoFill.apply(
                    doc, layer.id, poly, _state.value.color, 1f, erase = tool == ToolUi.LASSO_ERASE,
                ) ?: return
                history.push(TilePatchCommand(patch, if (tool == ToolUi.LASSO_ERASE) "Lasso erase" else "Lasso fill"))
                canvas?.invalidate(layer.id, patch.after.keys)
            }
            else -> {
                val rect = draft?.let { RectUi.between(it.left, it.top, it.right, it.bottom) } ?: return
                val shape = RectShape(rect.left + rect.width / 2f, rect.top + rect.height / 2f, rect.width, rect.height)
                SelectionEdits.shape(doc, shape, SelectMode.NEW, aa = true)?.let { exec(it) }
            }
        }
    }

    override fun onToolCancel() {
        if (_state.value.tool == ToolUi.LIQUIFY) {
            liquify?.session?.end()
            return
        }
        // A cancelled pattern path gesture paints nothing: its tiles only exist in the one patch built on release.
        if (_state.value.tool == ToolUi.PATTERN_PATH) {
            patternPathCancel()
            return
        }
        // A cancelled material gesture paints nothing: its stamps only exist in the one patch built on release.
        if (_state.value.tool == ToolUi.MATERIAL) {
            materialCancel()
            return
        }
        // A cancelled shape gesture only stops the drag: the draft stays open.
        if (_state.value.tool == ToolUi.SHAPE) {
            shapeDrag = ShapeDrag.NONE
            shapeHandle = null
            return
        }
        if (_state.value.tool == ToolUi.TRANSFORM) {
            transformDrag = TransformDrag.NONE
            return
        }
        // A cancelled gesture only stops moving the end or the stop: the gradient session stays open.
        if (_state.value.tool == ToolUi.GRADIENT) {
            gradientDragStop = -1
            gradientTapCandidate = false
            gradientDragP1 = true
            return
        }
        lassoPoints.clear()
        _state.update { it.copy(selectionDraft = null, selectionDraftPath = null) }
    }

    // ---- transform tool ----

    /** Open transform session of the active layer, null while the tool is idle. */
    private var transformSession: TransformSession? = null

    /** Mapping shown by the session; always applied to the original floating pixels. */
    private var transformMap: Affine = Affine.IDENTITY

    /** Cage the session started from, in document pixels. */
    private var transformCage: FloatRect? = null

    private enum class TransformDrag { NONE, MOVE, SCALE, ROTATE }

    private var transformDrag = TransformDrag.NONE
    private var transformHandle = Handle.TOP_LEFT
    private var transformStartX = 0f
    private var transformStartY = 0f
    private var transformBase = Affine.IDENTITY

    /** Tiles of the layer the live preview overwrote, as they were before the preview wrote them. */
    private val previewRest = HashMap<TileKey, Tile?>()
    private val previewKeys = HashSet<TileKey>()
    private var lastPreviewMs = 0L

    private val cornerHandles = arrayOf(Handle.TOP_LEFT, Handle.TOP_RIGHT, Handle.BOTTOM_RIGHT, Handle.BOTTOM_LEFT)

    private val densityPx: Float get() = getApplication<Application>().resources.displayMetrics.density

    /** Pick radius of the handles in document pixels (about 22 dp on screen). */
    private fun handleTolerance(): Float = 22f * densityPx / _state.value.canvasTransform.zoom.coerceAtLeast(0.01f)

    /**
     * Starts a [TransformSession.Target.PIXELS] session on the active layer. The session itself lifts the
     * selection when there is one (otherwise the whole layer) and leaves the rest in the layer for the
     * preview. Falls back to [ToolUi.BRUSH] when there is nothing to transform.
     */
    private fun startTransform() {
        finishTransform(apply = false)
        if (rejectVectorRasterEdit()) {
            _state.update { it.copy(tool = ToolUi.BRUSH, transform = null) }
            return
        }
        val node = doc.activeId?.let { doc.findNode(it) } as? RasterLayer
        if (node == null || node.locked) {
            _state.update { it.copy(tool = ToolUi.BRUSH, transform = null) }
            return
        }
        val session = TransformSession(doc, listOf(node.id), TransformSession.Target.PIXELS)
        val cage = session.cage
        if (session.layers.isEmpty() || cage == null) {
            session.cancel()
            _state.update { it.copy(tool = ToolUi.BRUSH, transform = null) }
            return
        }
        transformSession = session
        transformMap = Affine.IDENTITY
        transformCage = FloatRect.of(cage)
        transformDrag = TransformDrag.NONE
        previewRest.clear()
        previewKeys.clear()
        publishTransformCage()
        previewTransform(force = true)
        canvas?.invalidate(node.id, null)
    }

    /** Publishes the 4 cage corners after [transformMap] for the overlay. */
    private fun publishTransformCage() {
        val cage = transformCage ?: return
        val q = CageMath.quad(transformMap, cage)
        val corners = List(4) { PointUi(q[it * 2], q[it * 2 + 1]) }
        _state.update { it.copy(transform = TransformUi(corners)) }
    }

    /**
     * Closes the session. [apply] commits the mapping (one undoable "Transform" step) and returns to
     * [ToolUi.BRUSH]; otherwise the pixels are restored without a history entry.
     */
    private fun finishTransform(apply: Boolean) {
        val session = transformSession ?: return
        transformSession = null
        if (apply) {
            val cmd = session.commit(transformMap, Resample.BICUBIC)
            if ((cmd as? CompoundCommand)?.commands?.isEmpty() != true) history.push(cmd)
        } else {
            session.cancel()
        }
        previewRest.clear()
        previewKeys.clear()
        transformDrag = TransformDrag.NONE
        transformMap = Affine.IDENTITY
        transformCage = null
        _state.update {
            it.copy(tool = ToolUi.BRUSH, transform = null, selectionDraft = null, selectionDraftPath = null)
        }
        canvas?.invalidate(null, null)
        refreshLayers()
    }

    override fun transformApply() = finishTransform(apply = true)

    override fun transformCancel() = finishTransform(apply = false)

    /** Axis-aligned bounds of the 4 corners [q]. */
    private fun quadRect(q: FloatArray) = FloatRect(
        minOf(q[0], q[2], q[4], q[6]),
        minOf(q[1], q[3], q[5], q[7]),
        maxOf(q[0], q[2], q[4], q[6]),
        maxOf(q[1], q[3], q[5], q[7]),
    )

    /** True when ([x], [y]) is inside the convex quad [q]. */
    private fun insideQuad(q: FloatArray, x: Float, y: Float): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val ax = q[i * 2]
            val ay = q[i * 2 + 1]
            val bx = q[((i + 1) % 4) * 2]
            val by = q[((i + 1) % 4) * 2 + 1]
            val cross = (bx - ax) * (y - ay) - (by - ay) * (x - ax)
            if (kotlin.math.abs(cross) < 1e-4f) continue
            val sg = if (cross > 0f) 1 else -1
            if (sign == 0) sign = sg else if (sg != sign) return false
        }
        return true
    }

    /** Document-space position of the rotate handle above the middle of the top edge of [q]. */
    private fun rotateHandlePos(q: FloatArray): Vec2 {
        val zoom = _state.value.canvasTransform.zoom.coerceAtLeast(0.01f)
        val mx = (q[0] + q[2]) / 2f
        val my = (q[1] + q[3]) / 2f
        val ex = q[2] - q[0]
        val ey = q[3] - q[1]
        val len = kotlin.math.hypot(ex, ey).coerceAtLeast(1e-4f)
        var nx = -ey / len
        var ny = ex / len
        val cx = (q[0] + q[2] + q[4] + q[6]) / 4f
        val cy = (q[1] + q[3] + q[5] + q[7]) / 4f
        if ((mx - cx) * nx + (my - cy) * ny < 0f) {
            nx = -nx
            ny = -ny
        }
        val d = ROTATE_HANDLE_DP * densityPx / zoom
        return Vec2(mx + nx * d, my + ny * d)
    }

    private fun transformDown(x: Float, y: Float) {
        val cage = transformCage ?: return
        if (transformSession == null) return
        transformBase = transformMap
        transformStartX = x
        transformStartY = y
        val q = CageMath.quad(transformMap, cage)
        val tol = handleTolerance()
        val rot = rotateHandlePos(q)
        if (kotlin.math.hypot(x - rot.x, y - rot.y) <= tol) {
            transformDrag = TransformDrag.ROTATE
            return
        }
        var best = tol
        var picked: Handle? = null
        for (i in 0 until 4) {
            val d = kotlin.math.hypot(x - q[i * 2], y - q[i * 2 + 1])
            if (d <= best) {
                best = d
                picked = cornerHandles[i]
            }
        }
        if (picked != null) {
            transformHandle = picked
            transformDrag = TransformDrag.SCALE
            return
        }
        transformDrag = if (insideQuad(q, x, y)) TransformDrag.MOVE else TransformDrag.NONE
    }

    /**
     * Recomputes the mapping of the drag in progress: inside the cage moves (snapped to the canvas edges and
     * centre), a corner handle scales uniformly about the cage centre, the rotate handle turns about the cage
     * centre (snapped to multiples of 90°).
     */
    private fun transformMoveTo(x: Float, y: Float) {
        val cage = transformCage ?: return
        if (transformSession == null || transformDrag == TransformDrag.NONE) return
        val zoom = _state.value.canvasTransform.zoom.coerceAtLeast(0.01f)
        val next = when (transformDrag) {
            TransformDrag.MOVE -> {
                val dx = x - transformStartX
                val dy = y - transformStartY
                val fix = Snap.move(quadRect(CageMath.quad(CageMath.move(transformBase, dx, dy), cage)), doc.width, doc.height, 8f * densityPx / zoom)
                CageMath.move(transformBase, dx + fix.x, dy + fix.y)
            }
            TransformDrag.SCALE -> CageMath.scaleHandle(transformBase, cage, transformHandle, Vec2(x, y), uniform = true)
            TransformDrag.ROTATE -> {
                val p = FloatArray(2)
                transformBase.forward(cage.centerX, cage.centerY, p)
                val pivot = Vec2(p[0], p[1])
                val deg = Snap.angle(CageMath.dragAngle(pivot, Vec2(transformStartX, transformStartY), Vec2(x, y)))
                CageMath.rotate(transformBase, deg, pivot)
            }
            TransformDrag.NONE -> transformMap
        }
        if (!next.a.isFinite() || !next.d.isFinite() || kotlin.math.abs(next.det) < 1e-6f) return
        transformMap = next
        publishTransformCage()
        previewTransform(force = false)
    }

    private fun transformUp() {
        if (transformSession == null) return
        previewTransform(force = true)
        transformDrag = TransformDrag.NONE
    }

    /**
     * Live preview: the layer holds the "rest" pixels while the session is open, so every preview tile is
     * `rest OVER resampled floating`, written straight into the layer (outside history) and invalidated on
     * the canvas. Throttled to about 30 fps during the drag and always redrawn on finger lift.
     */
    private fun previewTransform(force: Boolean) {
        val session = transformSession ?: return
        val layerId = session.layers.firstOrNull() ?: return
        val layer = doc.findNode(layerId) as? RasterLayer ?: return
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastPreviewMs < PREVIEW_FRAME_MS) return
        lastPreviewMs = now
        val res = session.render(session.floating.getValue(layerId), transformMap, Resample.BILINEAR, session.mips(layerId))
        val grid = layer.pixels
        val dirty = HashSet<TileKey>()
        for (k in previewKeys.toList()) {
            if (res.containsKey(k)) continue
            previewKeys.remove(k)
            grid.put(k, previewRest.remove(k))
            dirty.add(k)
        }
        for ((k, t) in res) {
            val base = if (k in previewKeys) {
                previewRest[k]
            } else {
                grid.get(k)?.copy().also { previewRest[k] = it }
            }
            previewKeys.add(k)
            grid.put(k, overTile(base, t))
            dirty.add(k)
        }
        if (dirty.isNotEmpty()) canvas?.invalidate(layerId, dirty)
    }

    /** [src] composited over [dst] (premultiplied) as a new tile. */
    private fun overTile(dst: Tile?, src: Tile?): Tile? {
        if (src == null) return dst?.copy()
        if (dst == null) return src.copy()
        val out = dst.copy()
        val s = FloatArray(4)
        val d = FloatArray(4)
        var i = 0
        while (i < Tile.CHANNELS) {
            src.read(i, s)
            if (s[3] > 0f) {
                dst.read(i, d)
                val k = 1f - s[3]
                out.write(i, s[0] + d[0] * k, s[1] + d[1] * k, s[2] + d[2] * k, s[3] + d[3] * k)
            }
            i += 4
        }
        return out
    }

    // ---- gradient tool ----

    /** Layer the open gradient is previewed on, null while the tool is idle. */
    private var gradientLayerId: String? = null

    /** Ends of the open gradient in document pixels; [gradientDragP1] tells which end the drag moves. */
    private var gradientP0 = PointUi(0f, 0f)
    private var gradientP1 = PointUi(0f, 0f)
    private var gradientDragP1 = true

    /** Stops of the open gradient in the order they were added; only core sorts them by position. */
    private val gradientStopList = ArrayList<GradientStopUi>()

    /** Index of the stop the current drag grabbed, -1 while it moves an end instead. */
    private var gradientDragStop = -1

    /** Finger position of the current gradient touch and whether the gesture may still become a tap. */
    private var gradientDownX = 0f
    private var gradientDownY = 0f
    private var gradientTapCandidate = false

    /** Patch the preview has already written into the layer (outside history), null before the first draw. */
    private var gradientPatch: TilePatch? = null

    /** Type of the open gradient and of the next one; the options below are kept for the next gradient too. */
    private var gradientType = GradientType.LINEAR
    private var gradientSpread = Spread.PAD
    private var gradientReverse = false
    private var gradientOpacity = 1f
    private var gradientRepetitions = 1
    private var gradientLastPreviewMs = 0L

    /** Active, unlocked raster layer the gradient can be drawn on. */
    private fun gradientTarget(): RasterLayer? =
        (doc.activeId?.let { doc.findNode(it) } as? RasterLayer)?.takeIf { !it.locked }

    /** Resets the stops of a new gradient: the current color, opaque at 0 and fully transparent at 1. */
    private fun resetGradientStops() {
        val c = _state.value.color
        gradientStopList.clear()
        gradientStopList.add(GradientStopUi(0f, c))
        gradientStopList.add(GradientStopUi(1f, c.copy(a = 0f)))
    }

    /** The session stops as core stops of the current spec. */
    private fun gradientStops(): List<GradientStop> = gradientStopList.map { GradientStop(it.pos, it.color) }

    /** Document point of the axis at [pos] (0..1). */
    private fun gradientPointAt(pos: Float): PointUi = PointUi(
        gradientP0.x + (gradientP1.x - gradientP0.x) * pos,
        gradientP0.y + (gradientP1.y - gradientP0.y) * pos,
    )

    /** Position 0..1 of ([x], [y]) projected on the axis and clamped to the segment. */
    private fun gradientProject(x: Float, y: Float): Float {
        val dx = gradientP1.x - gradientP0.x
        val dy = gradientP1.y - gradientP0.y
        val len2 = dx * dx + dy * dy
        if (len2 < 1e-6f) return 0f
        return (((x - gradientP0.x) * dx + (y - gradientP0.y) * dy) / len2).coerceIn(0f, 1f)
    }

    /** Distance of ([x], [y]) from the axis segment in document pixels. */
    private fun gradientAxisDistance(x: Float, y: Float): Float {
        val dx = gradientP1.x - gradientP0.x
        val dy = gradientP1.y - gradientP0.y
        val len2 = dx * dx + dy * dy
        val t = if (len2 < 1e-6f) 0f else
            (((x - gradientP0.x) * dx + (y - gradientP0.y) * dy) / len2).coerceIn(0f, 1f)
        return kotlin.math.hypot(x - (gradientP0.x + dx * t), y - (gradientP0.y + dy * t))
    }

    /** Index of the stop drawn under ([x], [y]) within [tol] document pixels, -1 when there is none. */
    private fun gradientStopAt(x: Float, y: Float, tol: Float): Int {
        var best = -1
        var bestD = tol
        for ((i, s) in gradientStopList.withIndex()) {
            val p = gradientPointAt(s.pos)
            val d = kotlin.math.hypot(x - p.x, y - p.y)
            if (d <= bestD) {
                bestD = d
                best = i
            }
        }
        return best
    }

    /** Inserts a stop of the current color at [pos], keeping the list ordered, and returns its index. */
    private fun addGradientStop(pos: Float): Int {
        val index = gradientStopList.indexOfFirst { it.pos > pos }.let { if (it < 0) gradientStopList.size else it }
        gradientStopList.add(index, GradientStopUi(pos, _state.value.color))
        return index
    }

    /** Drop distance of a stop in document pixels (48 dp on screen, converted like [handleTolerance]). */
    private fun stopDropDistance(): Float = 48f * densityPx / _state.value.canvasTransform.zoom.coerceAtLeast(0.01f)

    /** Publishes the open gradient so the overlay can draw its axis and stops; null when the session is closed. */
    private fun publishGradient() {
        val layerId = gradientLayerId
        val ui = GradientUi(
            p0 = gradientP0,
            p1 = gradientP1,
            type = gradientType,
            stops = gradientStopList.toList(),
            spread = gradientSpread,
            reverse = gradientReverse,
            opacity = gradientOpacity,
            repetitions = gradientRepetitions,
        )
        _state.update { it.copy(gradient = if (layerId == null) null else ui) }
    }

    override fun setGradientType(type: GradientType) {
        val previous = gradientType
        gradientType = type
        // Spec §4.4: reflect is the default spread of angular gradients.
        if (type == GradientType.ANGULAR && previous != GradientType.ANGULAR) gradientSpread = Spread.REFLECT
        publishGradient()
        renderGradient(force = true)
    }

    override fun setGradientSpread(spread: Spread) {
        gradientSpread = spread
        publishGradient()
        renderGradient(force = true)
    }

    override fun setGradientReverse(reverse: Boolean) {
        gradientReverse = reverse
        publishGradient()
        renderGradient(force = true)
    }

    override fun setGradientOpacity(opacity: Float) {
        gradientOpacity = opacity.coerceIn(0f, 1f)
        publishGradient()
        renderGradient(force = true)
    }

    override fun setGradientRepetitions(n: Int) {
        gradientRepetitions = n.coerceIn(1, 100)
        publishGradient()
        renderGradient(force = true)
    }

    /**
     * Touch down of the gradient tool: the nearer end of the open gradient keeps priority, then one of its
     * stops, then the axis itself (which adds a stop there); anything else starts a new gradient on the active
     * raster layer. An uncommitted gradient is discarded (reverted), never applied.
     */
    /** True while the current gesture holds an end handle; a tap on an end recolors the stop there. */
    private var gradientEndGrab = false

    private fun gradientDown(x: Float, y: Float) {
        val layer = gradientTarget() ?: return
        gradientDownX = x
        gradientDownY = y
        gradientTapCandidate = true
        gradientDragStop = -1
        gradientEndGrab = false
        if (layer.id == gradientLayerId) {
            val tol = handleTolerance()
            val d0 = kotlin.math.hypot(x - gradientP0.x, y - gradientP0.y)
            val d1 = kotlin.math.hypot(x - gradientP1.x, y - gradientP1.y)
            if (minOf(d0, d1) <= tol) {
                gradientDragP1 = d1 <= d0
                gradientEndGrab = true
                return
            }
            val stop = gradientStopAt(x, y, tol)
            if (stop >= 0) {
                gradientDragStop = stop
                return
            }
            if (gradientAxisDistance(x, y) <= tol) {
                gradientDragStop = addGradientStop(gradientProject(x, y))
                publishGradient()
                renderGradient(force = true)
                return
            }
        }
        finishGradient(apply = false)
        gradientLayerId = layer.id
        gradientP0 = PointUi(clampX(x), clampY(y))
        gradientP1 = gradientP0
        gradientDragP1 = true
        resetGradientStops()
        gradientPatch = null
        gradientLastPreviewMs = 0L
        publishGradient()
    }

    /**
     * Moves the grabbed end of the open gradient to ([x], [y]) and redraws the preview. A grabbed stop slides
     * along the axis instead; how far the finger is from the axis only matters on lift in [gradientUp].
     */
    private fun gradientMove(x: Float, y: Float, force: Boolean) {
        if (gradientLayerId == null) return
        if (gradientTapCandidate && kotlin.math.hypot(x - gradientDownX, y - gradientDownY) > handleTolerance()) {
            gradientTapCandidate = false
        }
        val stop = gradientDragStop
        if (stop >= 0) {
            val s = gradientStopList.getOrNull(stop) ?: return
            gradientStopList[stop] = s.copy(pos = gradientProject(x, y))
            publishGradient()
            renderGradient(force)
            return
        }
        val p = PointUi(clampX(x), clampY(y))
        if (gradientDragP1) gradientP1 = p else gradientP0 = p
        publishGradient()
        renderGradient(force)
    }

    /**
     * Finger lift of the gradient tool: a tap on a stop takes the current color, and a stop that ends more than
     * 48 dp off the axis is dropped, but at least two of them always remain.
     */
    private fun gradientUp(x: Float, y: Float) {
        if (gradientLayerId == null) {
            gradientDragStop = -1
            gradientTapCandidate = false
            return
        }
        val stop = gradientDragStop
        val tap = gradientTapCandidate && kotlin.math.hypot(x - gradientDownX, y - gradientDownY) <= handleTolerance()
        gradientMove(x, y, force = true)
        if (stop in gradientStopList.indices) {
            val far = gradientAxisDistance(x, y) > stopDropDistance()
            when {
                tap -> gradientStopList[stop] = gradientStopList[stop].copy(color = _state.value.color)
                far && gradientStopList.size > 2 -> gradientStopList.removeAt(stop)
            }
        }
        if (tap && gradientEndGrab && gradientStopList.isNotEmpty()) {
            // A tap on an end recolors the outermost stop on that side.
            val i = gradientStopList.indices.let { ids ->
                if (gradientDragP1) ids.maxBy { gradientStopList[it].pos } else ids.minBy { gradientStopList[it].pos }
            }
            gradientStopList[i] = gradientStopList[i].copy(color = _state.value.color)
        }
        gradientEndGrab = false
        gradientDragStop = -1
        gradientTapCandidate = false
        gradientDragP1 = true
        publishGradient()
        renderGradient(force = true)
    }

    /**
     * Live preview: reverts the tiles of the previous preview and draws the gradient again with the session
     * stops, type and options straight into the layer (outside history). Throttled to about 30 fps while
     * dragging, and always redrawn on finger lift.
     */
    private fun renderGradient(force: Boolean) {
        val layerId = gradientLayerId ?: return
        val layer = doc.findNode(layerId) as? RasterLayer
        if (layer == null) {
            finishGradient(apply = false)
            return
        }
        val now = SystemClock.uptimeMillis()
        if (!force && now - gradientLastPreviewMs < PREVIEW_FRAME_MS) return
        gradientLastPreviewMs = now
        // A zero-length axis (a tap) has no direction: keep the layer untouched until the finger moves.
        if (kotlin.math.hypot(gradientP1.x - gradientP0.x, gradientP1.y - gradientP0.y) < 1f) return
        val old = gradientPatch
        if (old != null) applyTiles(layer.pixels, old.before)
        val spec = GradientSpec(
            type = gradientType,
            x0 = gradientP0.x,
            y0 = gradientP0.y,
            x1 = gradientP1.x,
            y1 = gradientP1.y,
            stops = gradientStops(),
            spread = gradientSpread,
            reverse = gradientReverse,
            repetitions = gradientRepetitions,
        )
        val patch = Gradient.apply(doc, layerId, spec, gradientOpacity, null)
        gradientPatch = patch
        val dirty = HashSet<TileKey>()
        old?.let { dirty.addAll(it.before.keys); dirty.addAll(it.after.keys) }
        patch?.let { dirty.addAll(it.after.keys) }
        canvas?.invalidate(layerId, dirty)
    }

    /**
     * Closes the gradient session. [apply] records the drawn patch as one undoable "Gradient" step (its pixels
     * already are in the layer); otherwise the tiles are restored without a history entry.
     */
    private fun finishGradient(apply: Boolean) {
        val layerId = gradientLayerId ?: return
        val patch = gradientPatch
        gradientLayerId = null
        gradientPatch = null
        gradientDragP1 = true
        gradientDragStop = -1
        gradientTapCandidate = false
        gradientStopList.clear()
        gradientLastPreviewMs = 0L
        if (patch != null) {
            if (apply) history.push(TilePatchCommand(patch, "Gradient"))
            else (doc.findNode(layerId) as? RasterLayer)?.let { applyTiles(it.pixels, patch.before) }
        }
        publishGradient()
        canvas?.invalidate(layerId, null)
    }

    override fun gradientApply() = finishGradient(apply = true)

    override fun gradientCancel() = finishGradient(apply = false)

    // ---- shape tool ----

    /** Type of shape a new draft creates; kept for the next draft of the tool. */
    private var shapeTool = ShapeTool.LINE

    /** Draws the brush outline of a draft; turned off, only the fill of a closed shape is painted. */
    private var shapeOutlineOn = true

    /** Fills closed drafts with the current color. */
    private var shapeFillOn = false

    /** Vertices of a new polygon draft (spec G3.1). */
    private val shapeSides = 5

    /** Draft the shape tool edits, null while the tool is idle. */
    private var shapeDraft: Shape? = null

    /** Layer the draft is painted on. */
    private var shapeLayerId: String? = null

    /** What the shape gesture in progress does. */
    private enum class ShapeDrag { NONE, CREATE, HANDLE, CONTOUR }

    private var shapeDrag = ShapeDrag.NONE

    /** Origin of the drag that creates a draft, document pixels. */
    private var shapeFrom = Vec2(0f, 0f)

    /** Handle grabbed by [ShapeDrag.HANDLE]; its position is re-read from the draft on every move. */
    private var shapeHandle: ShapeHandle? = null

    /** Finger position of the previous move, document pixels: a contour drag moves by its delta. */
    private var shapeLast = Vec2(0f, 0f)

    /** Time of the last preview of the draft; drags are throttled like the other live previews. */
    private var shapeLastPreviewMs = 0L

    /** Active, unlocked raster layer the shape tool paints on. */
    private fun shapeTarget(): RasterLayer? =
        (doc.activeId?.let { doc.findNode(it) } as? RasterLayer)?.takeIf { !it.locked }

    /** Document pixels per screen pixel at the current zoom. */
    private fun shapeScreenToDoc(): Float = 1f / _state.value.canvasTransform.zoom.coerceAtLeast(0.01f)

    /** The fill of [d] is on: the toggle is set and the shape is closed. */
    private fun shapeFilled(d: Shape): Boolean = shapeFillOn && d.closed

    /** The brush outline of [d] is drawn; the fill alone never hides it. */
    private fun shapeOutlined(d: Shape): Boolean = shapeOutlineOn || !shapeFilled(d)

    /** Publishes the draft (outline, handles and flags) to the overlay; null when the tool is idle. */
    private fun publishShape() {
        val d = shapeDraft
        val ui = if (d == null) null else ShapeUi(
            outline = d.outline().map { PointUi(it.x, it.y) },
            handles = ShapeHandles.handles(d, shapeScreenToDoc()).map { PointUi(it.pos.x, it.pos.y) },
            closed = d.closed,
            outlineOn = shapeOutlined(d),
            fillOn = shapeFilled(d),
        )
        _state.update { it.copy(shape = ui) }
    }

    /** Cancels the preview engine of the draft and takes its pixels off the canvas. */
    private fun cancelShapePreview() {
        val engine = stroke ?: return
        stroke = null
        engine.cancel()
        val layerId = shapeLayerId ?: return
        if (engine.directToLayer) canvas?.invalidate(layerId, null)
        else canvas?.setStrokePreview(layerId, null, false, 1f)
    }

    /**
     * Live preview of the draft: the engine of the previous frame is cancelled and the shape is painted again
     * with a fresh [StrokeEngine] (a buffered stroke shows its buffer over the layer, a build-up brush paints the
     * layer directly and is restored by cancel). Throttled to about 30 fps while dragging and always redrawn on
     * finger lift. The engine closes and fills the path right away ([StrokeEngine.previewFinish], debt 17), so
     * a closed shape shows its closing segment and its fill before Apply. With Outline off the dabs are drawn
     * with a zero-flow brush and never reach the target, while the fill still shows.
     */
    private fun renderShape(force: Boolean) {
        val d = shapeDraft ?: return
        val layerId = shapeLayerId
        if (layerId == null) {
            publishShape()
            return
        }
        val now = SystemClock.uptimeMillis()
        if (!force && now - shapeLastPreviewMs < PREVIEW_FRAME_MS) return
        shapeLastPreviewMs = now
        publishShape()
        cancelShapePreview()
        val points = ShapeStroke.points(d)
        if (points.isEmpty()) return
        val s = _state.value
        val mode = if (s.mode == BrushModeUi.ERASE) StrokeMode.ERASE else StrokeMode.PAINT
        val params = if (shapeOutlined(d)) currentParams() else currentParams().copy(flow = 0f)
        val brush = strokeBrush(params)
        val vs = canvas?.viewState?.value
        val ctx = StrokeContext(
            zoom = vs?.zoom ?: 1f,
            viewRotation = Math.toRadians((vs?.rotationDeg ?: 0f).toDouble()).toFloat(),
            seed = HashRng.strokeSeed(strokeCounter++, STUDIO_BRUSH_ID),
            threads = STROKE_THREADS,
        )
        // Symmetry copies are fixed when the draft is drawn, like at the start of a stroke (spec G4).
        val first = points.first()
        val copies = if (guides.symmetry.on) guides.copies(Vec2(first.x, first.y)) else SymmetryCopies.NONE
        val fill = if (shapeFilled(d)) FillSpec(1f) else null
        val engine = StrokeEngine(
            doc, StrokeTarget.Layer(layerId), brush, brushes.resources(brush), s.color, mode, ctx,
            ShapeStroke.options(d, fill = fill, copies = copies),
        )
        stroke = engine
        engine.begin(points.first())
        engine.add(points.drop(1))
        // Debt 17: draw the closing segment and the closed-shape fill now, so the preview matches Apply.
        engine.previewFinish()
        if (engine.directToLayer) {
            canvas?.invalidate(layerId, engine.takeDirty())
        } else {
            canvas?.setStrokePreview(
                layerId, engine.buffer, mode == StrokeMode.ERASE, engine.previewOpacity,
                engine.previewBlend, engine.previewBlendStrength,
                // Wet edges and adhesion (§1.7) are per pixel: upload the processed preview, not the raw buffer.
                if (engine.previewNeedsProcessing) engine::previewTile else null,
            )
            canvas?.invalidateStroke(engine.takeDirty())
        }
    }

    /**
     * Ends the preview engine and records its patch as one undoable "Shape" step (the pixels already are in the
     * layer); returns false when nothing was drawn.
     */
    private fun endShapePreview(): Boolean {
        val engine = stroke ?: return false
        stroke = null
        val layerId = shapeLayerId
        val commit = engine.end()
        if (layerId != null && !engine.directToLayer) canvas?.setStrokePreview(layerId, null, false, 1f)
        val patch = (commit as? StrokeCommit.Pixels)?.patch
        if (patch == null) {
            if (engine.directToLayer) canvas?.invalidate(layerId, null)
            return false
        }
        history.push(TilePatchCommand(patch, "Shape"))
        canvas?.invalidate(patch.layerId, patch.after.keys)
        return true
    }

    /**
     * Closes the shape session: [commit] keeps the pixels of the draft as one undoable step, otherwise the
     * preview is rolled back without a history entry. The draft itself is always dropped.
     */
    private fun finishShape(commit: Boolean) {
        if (shapeDraft == null && shapeLayerId == null) return
        if (commit) endShapePreview() else cancelShapePreview()
        shapeDraft = null
        shapeLayerId = null
        shapeDrag = ShapeDrag.NONE
        shapeHandle = null
        shapeFrom = Vec2(0f, 0f)
        shapeLast = Vec2(0f, 0f)
        shapeLastPreviewMs = 0L
        publishShape()
    }

    /**
     * Touch down of the shape tool: a handle of the open draft is grabbed, a touch on its contour moves the whole
     * shape, and any other touch commits the draft and starts a new one from the touch point.
     */
    private fun shapeDown(x: Float, y: Float) {
        val layer = shapeTarget() ?: return
        val p = Vec2(clampX(x), clampY(y))
        shapeHandle = null
        shapeLast = p
        shapeDrag = ShapeDrag.NONE
        val d = shapeDraft
        if (d != null && layer.id == shapeLayerId) {
            when (val hit = ShapeHandles.hitTest(d, p, shapeScreenToDoc())) {
                is ShapeHit.OnHandle -> {
                    shapeHandle = hit.handle
                    shapeDrag = ShapeDrag.HANDLE
                    return
                }
                ShapeHit.OnContour -> {
                    shapeDrag = ShapeDrag.CONTOUR
                    return
                }
                null -> Unit
            }
        }
        // The touch starts a new draft; an open one is applied first, as one undo step of its own.
        if (shapeDraft != null) finishShape(commit = true)
        shapeLayerId = layer.id
        shapeFrom = p
        shapeDraft = ShapeFactory.fromDrag(shapeTool, p, p, sides = shapeSides)
        shapeDrag = ShapeDrag.CREATE
        renderShape(force = true)
    }

    /** Drags the grabbed handle, moves the draft over the canvas or rebuilds it from the origin of the drag. */
    private fun shapeMove(x: Float, y: Float, force: Boolean) {
        val d = shapeDraft ?: return
        val p = Vec2(clampX(x), clampY(y))
        val next = when (shapeDrag) {
            ShapeDrag.CREATE -> ShapeFactory.fromDrag(shapeTool, shapeFrom, p, sides = shapeSides)
            ShapeDrag.HANDLE -> {
                // The handle rides along with the shape, so its position comes from the draft of the last frame.
                val kind = shapeHandle?.kind ?: return
                val index = shapeHandle?.index ?: 0
                val all = ShapeHandles.handles(d, shapeScreenToDoc())
                val h = all.firstOrNull { it.kind == kind && it.index == index }
                if (h == null) d else ShapeHandles.drag(d, h, p)
            }
            ShapeDrag.CONTOUR -> ShapeHandles.move(d, Vec2(p.x - shapeLast.x, p.y - shapeLast.y))
            ShapeDrag.NONE -> return
        }
        shapeLast = p
        shapeDraft = next
        renderShape(force)
    }

    /** Finger lift: the draft stays open and is redrawn without the frame throttle. */
    private fun shapeUp(x: Float, y: Float) {
        if (shapeDraft == null) return
        shapeMove(x, y, force = true)
        shapeDrag = ShapeDrag.NONE
        shapeHandle = null
    }

    override fun selectShapeTool(tool: ShapeTool) {
        shapeTool = tool
        selectTool(ToolUi.SHAPE)
    }

    override fun shapeCommit() = finishShape(commit = true)

    override fun shapeCancel() = finishShape(commit = false)

    /** Stamps a copy of the draft and keeps the draft open for the next copy. */
    override fun shapeStamp() {
        if (shapeDraft == null) return
        endShapePreview()
        renderShape(force = true)
    }

    override fun setShapeOutline(on: Boolean) {
        shapeOutlineOn = on
        if (shapeDraft != null) renderShape(force = true) else publishShape()
    }

    override fun setShapeFill(on: Boolean) {
        shapeFillOn = on
        if (shapeDraft != null) renderShape(force = true) else publishShape()
    }

    /** Bucket settings (spec §4.3): 15 % tolerance over the canvas, gap closing 4 px, expansion 1.5 px. */
    private val bucketParams = RegionParams(tolerance = 0.15f, contiguous = true, gapPx = 4, expandPx = 1.5f)

    /** The latest fill while it is the top history entry; color changes recolor it in place (spec §4.3). */
    private var lastFill: FillCommand? = null
    private var regionRequest = 0L
    private var regionJob: Job? = null

    /** Fills the region at ([x], [y]) of the canvas on the active layer; the region is computed off the main thread. */
    private fun bucketAt(x: Float, y: Float) {
        if (rejectVectorRasterEdit()) return
        val d = doc
        val layer = d.activeRaster?.takeIf {
            it !is VectorLayer && it !is FilterLayer && it.visible && !it.effectivelyLocked
        } ?: return
        val layerId = layer.id
        val px = x.toInt().coerceIn(0, d.width - 1)
        val py = y.toInt().coerceIn(0, d.height - 1)
        val color = _state.value.color
        val revision = d.modified
        val token = ++regionRequest
        val snapshot = snapshotDocument(d)
        regionJob = viewModelScope.launch {
            val cov = withContext(Dispatchers.Default) { Region.compute(snapshot, RefSource.Canvas, px, py, bucketParams) }
            if (token != regionRequest || d !== doc || d.modified != revision || d.activeId != layerId ||
                d.findNode(layerId) !== layer || layer.effectivelyLocked || !layer.visible || cov == null || stroke != null
            ) return@launch
            val cmd = BucketFill.command(d, layerId, cov, color, 1f, erase = false) ?: return@launch
            commitPendingOpacity()
            history.push(cmd)
            lastFill = cmd
            canvas?.invalidate(layerId, null)
        }
    }

    /** Magic wand settings (spec §2.2): 15 % tolerance, contiguous, over the active layer. */
    private val wandParams = RegionParams(tolerance = 0.15f, contiguous = true)

    /** Runs the wand at ([x], [y]) of the active layer; the region is computed off the main thread. */
    private fun wandAt(x: Float, y: Float) {
        val d = doc
        val px = x.toInt().coerceIn(0, d.width - 1)
        val py = y.toInt().coerceIn(0, d.height - 1)
        val revision = d.modified
        val activeId = d.activeId
        val token = ++regionRequest
        val snapshot = snapshotDocument(d)
        regionJob = viewModelScope.launch {
            val coverage = withContext(Dispatchers.Default) {
                Region.compute(snapshot, RefSource.Current, px, py, wandParams) ?: MaskGrid(d.width, d.height)
            }
            if (token != regionRequest || d !== doc || d.modified != revision || d.activeId != activeId || stroke != null) return@launch
            SelectionEdits.combineWith(d, coverage, SelectMode.NEW, "Magic wand")?.let { exec(it) }
        }
    }

    override fun selectAll() {
        SelectionEdits.selectAll(doc)?.let { exec(it) }
    }

    override fun invertSelection() {
        SelectionEdits.invert(doc)?.let { exec(it) }
    }

    override fun expandSelection(px: Float) {
        SelectionEdits.expand(doc, px.coerceIn(-100f, 100f), aa = true)?.let { exec(it) }
    }

    override fun featherSelection(radius: Float) {
        SelectionEdits.feather(doc, radius.coerceIn(0f, 250f))?.let { exec(it) }
    }

    override fun fillSelection(erase: Boolean) {
        if (rejectVectorRasterEdit()) return
        val cmd = if (erase) SelectionEdits.delete(doc) else SelectionEdits.fill(doc, _state.value.color)
        cmd?.let { exec(it) }
    }

    override fun fillOutsideSelection() {
        if (rejectVectorRasterEdit()) return
        SelectionEdits.fillOutside(doc, _state.value.color)?.let { exec(it) }
    }

    /**
     * Pattern fill (spec §09): the two-colour pattern is generated on a worker over a private copy of the
     * active layer and committed as one history step. The selection clips it and alpha lock keeps the old
     * alpha.
     */
    override fun patternFill(spec: PatternSpec, background: Rgba, ink: Rgba, opacity: Float) {
        if (rejectVectorRasterEdit()) return
        if (filterBusy || stroke != null) return
        finishShape(commit = true)
        finishTransform(apply = true)
        finishGradient(apply = true)
        finishLiquify(commit = true)
        commitPendingOpacity()
        val layer = doc.activeRaster ?: return
        if (layer is FilterLayer || !layer.visible || layer.effectivelyLocked) return
        val id = layer.id
        val copy = RasterLayer(id, layer.name, layer.pixels.copy()).also {
            it.alphaLock = layer.alphaLock
            it.locked = layer.locked
        }
        val selection = doc.selection.coverageOrNull()?.copy()
        renderRasterEdit(layer, "Pattern fill") {
            PatternFill.patch(copy, selection, spec, background, ink, opacity)
        }
    }

    /**
     * Pattern quilt (spec §21): the grid of pattern cells is generated on a worker over a private copy of
     * the active layer and committed as one history step. The grid follows the canvas, or the selection
     * bounds when a selection is active; alpha lock keeps the old alpha and a locked layer is left alone.
     */
    override fun patternQuilt(spec: QuiltSpec, background: Rgba, ink: Rgba, opacity: Float) {
        if (rejectVectorRasterEdit()) return
        if (filterBusy || stroke != null) return
        finishShape(commit = true)
        finishTransform(apply = true)
        finishGradient(apply = true)
        finishLiquify(commit = true)
        commitPendingOpacity()
        val layer = doc.activeRaster ?: return
        if (layer is FilterLayer || !layer.visible || layer.effectivelyLocked) return
        val id = layer.id
        val copy = RasterLayer(id, layer.name, layer.pixels.copy()).also {
            it.alphaLock = layer.alphaLock
            it.locked = layer.locked
        }
        val selection = doc.selection.coverageOrNull()?.copy()
        renderRasterEdit(layer, "Pattern quilt") {
            PatternQuilt.patch(copy, selection, spec, background, ink, opacity)
        }
    }

    /**
     * Material library (spec §21): one procedural stamp at the canvas centre, or the selection centre, with the
     * current colour. The generator runs on a worker over a private copy of the active layer and the result is
     * one history step; the selection clips it and alpha lock keeps the old alpha.
     */
    override fun stampMaterial(spec: MaterialSpec) {
        if (rejectVectorRasterEdit()) return
        if (filterBusy || stroke != null) return
        rememberMaterial(spec, MaterialMode.STAMP)
        finishShape(commit = true)
        finishTransform(apply = true)
        finishGradient(apply = true)
        finishLiquify(commit = true)
        commitPendingOpacity()
        val layer = doc.activeRaster ?: return
        if (layer is FilterLayer || !layer.visible || layer.effectivelyLocked) return
        val id = layer.id
        val color = _state.value.color
        val copy = RasterLayer(id, layer.name, layer.pixels.copy()).also {
            it.alphaLock = layer.alphaLock
            it.locked = layer.locked
        }
        val selection = doc.selection.coverageOrNull()?.copy()
        renderRasterEdit(layer, "Material") {
            MaterialStamp.patch(copy, selection, spec, color)
        }
    }

    // ---- material stroke tool ----

    /** Polyline of the open material gesture in document pixels; null while the tool is idle. */
    private var materialPoints: ArrayList<Vec2>? = null

    /** Layer the open material gesture belongs to, fixed at touch-down. */
    private var materialLayerId: String? = null

    /**
     * Starts a material gesture at ([x], [y]). The stroke is built only on release, from the points collected
     * here; a tap is a gesture of one point and stamps once at the pointer.
     */
    private fun materialDown(x: Float, y: Float) {
        if (filterBusy) return
        val layer = doc.activeRaster ?: return
        if (layer is FilterLayer || !layer.visible || layer.effectivelyLocked) return
        if (_state.value.materialSpec == null) return
        commitPendingOpacity()
        materialPoints = arrayListOf(Vec2(x, y))
        materialLayerId = layer.id
    }

    /** Adds a point that moved far enough to matter for the spacing of the stroke. */
    private fun materialMove(x: Float, y: Float) {
        val points = materialPoints ?: return
        val last = points.last()
        val dx = x - last.x
        val dy = y - last.y
        if (dx * dx + dy * dy < MATERIAL_POINT_SLOP_SQ) return
        points.add(Vec2(x, y))
    }

    /**
     * Ends the material gesture: the whole polyline is rendered off the main thread into one patch and recorded
     * as one history step. The selection and alpha lock are applied by the core, like the centre stamp.
     */
    private fun materialUp(x: Float, y: Float) {
        materialMove(x, y)
        val points = materialPoints ?: return
        materialPoints = null
        val id = materialLayerId ?: return
        materialLayerId = null
        if (filterBusy) return
        val spec = _state.value.materialSpec ?: return
        val layer = doc.findNode(id) as? RasterLayer ?: return
        if (layer is FilterLayer || !layer.visible || layer.effectivelyLocked) return
        val color = _state.value.color
        val copy = RasterLayer(id, layer.name, layer.pixels.copy()).also {
            it.alphaLock = layer.alphaLock
            it.locked = layer.locked
        }
        val selection = doc.selection.coverageOrNull()?.copy()
        renderRasterEdit(layer, "Material stroke") {
            MaterialStroke.patch(copy, selection, spec, color, points)
        }
    }

    /** Drops the open material gesture without touching the layer. */
    private fun materialCancel() {
        materialPoints = null
        materialLayerId = null
    }

    // ---- pattern path tool ----

    /** Polyline of the open pattern path gesture in document pixels; null while the tool is idle. */
    private var patternPathPoints: ArrayList<Vec2>? = null

    /** Layer the open pattern path gesture belongs to, fixed at touch-down. */
    private var patternPathLayerId: String? = null

    /**
     * Starts a pattern path gesture at ([x], [y]). The path is built only on release; a tap is a gesture of
     * one point and places one tile at the pointer.
     */
    private fun patternPathDown(x: Float, y: Float) {
        if (filterBusy) return
        val layer = doc.activeRaster ?: return
        if (layer is FilterLayer || !layer.visible || layer.effectivelyLocked) return
        if (_state.value.patternPath == null) return
        commitPendingOpacity()
        patternPathPoints = arrayListOf(Vec2(x, y))
        patternPathLayerId = layer.id
    }

    /** Adds a point that moved far enough to matter for the spacing of the path. */
    private fun patternPathMove(x: Float, y: Float) {
        val points = patternPathPoints ?: return
        val last = points.last()
        val dx = x - last.x
        val dy = y - last.y
        if (dx * dx + dy * dy < MATERIAL_POINT_SLOP_SQ) return
        points.add(Vec2(x, y))
    }

    /**
     * Ends the pattern path gesture: the whole polyline is rendered off the main thread into one patch and
     * recorded as one history step. The selection and alpha lock are applied by the core, like the pattern fill.
     */
    private fun patternPathUp(x: Float, y: Float) {
        patternPathMove(x, y)
        val points = patternPathPoints ?: return
        patternPathPoints = null
        val id = patternPathLayerId ?: return
        patternPathLayerId = null
        if (filterBusy) return
        val path = _state.value.patternPath ?: return
        val layer = doc.findNode(id) as? RasterLayer ?: return
        if (layer is FilterLayer || !layer.visible || layer.effectivelyLocked) return
        val copy = RasterLayer(id, layer.name, layer.pixels.copy()).also {
            it.alphaLock = layer.alphaLock
            it.locked = layer.locked
        }
        val selection = doc.selection.coverageOrNull()?.copy()
        renderRasterEdit(layer, "Pattern path") {
            PatternPath.patch(copy, selection, path.spec, path.background, path.ink, points)
        }
    }

    /** Drops the open pattern path gesture without touching the layer; the mode stays armed. */
    private fun patternPathCancel() {
        patternPathPoints = null
        patternPathLayerId = null
    }

    override fun deselect() {
        SelectionEdits.deselect(doc)?.let { exec(it) }
    }

    override fun setBrushSize(size: Float) {
        updateParams { it.copy(size = size.coerceIn(it.sizeMin, it.sizeMax)) }
        saveBrushPrefs()
        val p = currentParams()
        val zoom = _state.value.viewZoom
        showHud(HudUi(uiString(R.string.size), "${p.size.toInt()} px", p.size * zoom, p.sizeMax * zoom))
    }

    override fun setOpacity(opacity: Float) {
        updateParams { it.copy(opacity = opacity.coerceIn(0f, 1f)) }
        saveBrushPrefs()
        showHud(HudUi(uiString(R.string.opacity), "${(opacity * 100).toInt()}%"))
    }

    override fun setFlow(flow: Float) {
        updateParams { it.copy(flow = flow.coerceIn(0f, 1f)) }
        showHud(HudUi(uiString(R.string.flow), "${(flow * 100).toInt()}%"))
    }

    override fun setHardness(hardness: Float) {
        updateParams { it.copy(hardness = hardness.coerceIn(0f, 1f)) }
        showHud(HudUi(uiString(R.string.hardness), "${(hardness * 100).toInt()}%"))
    }

    override fun setColor(color: Rgba, commit: Boolean) {
        _state.update { it.copy(color = color) }
        prefs?.color = color
        val fill = lastFill
        if (fill != null && _state.value.tool == ToolUi.FILL) {
            fill.recolor(doc, color)
            canvas?.invalidate(fill.layerId, null)
            markDirty()
        }
    }

    override fun addColorToPalette(color: Rgba) {
        _state.update { if (it.palette.contains(color)) it else it.copy(palette = it.palette + color) }
        prefs?.palette = _state.value.palette
    }

    // ---- history ----

    override fun undo() {
        publishDrying()
        if (videoExportBusy || filterBusy) return
        if (liquify?.session?.touched?.isNotEmpty() == true) {
            finishLiquify(commit = false)
            return
        }
        // Undo is a document edit: leave the preview on the frame the user was editing.
        stopVideoPlayback(restoreEditingFrame = true)
        // An open shape draft has pixels only in its preview: undo drops it instead of a history step.
        if (shapeDraft != null) {
            finishShape(commit = false)
            return
        }
        if (transformSession != null || gradientLayerId != null) return
        commitPendingOpacity()
        if (history.undo(doc)) {
            syncCanvasSize()
            canvas?.invalidate(null, null)
        }
    }

    override fun redo() {
        publishDrying()
        if (videoExportBusy || filterBusy) return
        if (liquify?.session?.touched?.isNotEmpty() == true) return
        stopVideoPlayback(restoreEditingFrame = true)
        if (shapeDraft != null) return
        if (transformSession != null || gradientLayerId != null) return
        commitPendingOpacity()
        if (history.redo(doc)) {
            syncCanvasSize()
            canvas?.invalidate(null, null)
        }
    }

    // ---- layers ----

    override fun clearLayerLongPress() {
        doc.activeRaster?.let { clearLayer(it.id) }
    }

    override fun toggleLayerPanel() = _state.update { it.copy(layerPanelOpen = !it.layerPanelOpen) }

    override fun toggleColorPanel() = _state.update {
        it.copy(colorPanelOpen = !it.colorPanelOpen, previousColor = if (!it.colorPanelOpen) it.color else it.previousColor)
    }

    // ---- adjustment layers ----

    /** Adjustment node being edited and the parameters it had when the editor opened. */
    private var adjustSession: Pair<String, AdjustParams>? = null

    override fun addAdjustmentLayer(kind: String) {
        val params = AdjustKind.defaults(kind) ?: return
        val active = doc.activeNode
        val parent = active?.parent ?: doc.root
        val index = if (active != null) parent.indexOf(active) + 1 else parent.children.size
        val created = AddAdjustmentLayer(params, parent.id, index, layerName = adjustTitle(kind))
        exec(created)
        editAdjustment(created.nodeId)
    }

    override fun editAdjustment(id: String) {
        val node = doc.findNode(id) as? AdjustmentLayer ?: return
        commitPendingOpacity()
        adjustSession?.let { if (it.first != id) commitAdjust(it.first) }
        doc.activeId = node.id
        doc.activeTarget = EditTarget.LAYER
        adjustSession = id to node.params
        _state.update { it.copy(adjustmentEditor = AdjustEditorUi(id, node.params.kind, node.params)) }
        refreshLayers()
    }

    override fun updateAdjustment(id: String, params: AdjustParams, commit: Boolean) {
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
        canvas?.invalidate(null, null)
        _state.update { s ->
            val ed = s.adjustmentEditor
            if (ed == null || ed.nodeId != id) s
            else s.copy(adjustmentEditor = ed.copy(kind = params.kind, params = params))
        }
    }

    override fun closeAdjustmentEditor() {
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
        canvas?.invalidate(null, null)
    }

    private fun adjustTitle(kind: String): String =
        getApplication<Application>().getString(adjustTitleRes(kind))

    override fun addLayer() {
        if (doc.layerCount() >= _state.value.layerLimit) return
        val active = doc.activeNode
        val parent = active?.parent ?: doc.root
        val index = if (active != null) parent.indexOf(active) + 1 else parent.children.size
        val layer = doc.newRasterLayer(defaultLayerName(doc.layerCount() + 1))
        exec(AddLayer(layer, parent.id, index))
    }

    override fun addVectorLayer() {
        if (doc.layerCount() >= _state.value.layerLimit) return
        finishShape(commit = true)
        val active = doc.activeNode
        val parent = active?.parent ?: doc.root
        val index = if (active != null) parent.indexOf(active) + 1 else parent.children.size
        val layer = doc.newVectorLayer(defaultVectorLayerName(doc.layerCount() + 1))
        exec(AddLayer(layer, parent.id, index))
    }

    override fun deleteLayer(id: String) {
        if (isAnimationFrame(id)) {
            deleteFrame(id)
            return
        }
        if (doc.layerCount() <= 1) return
        exec(DeleteNode(id))
    }

    override fun duplicateLayer(id: String) {
        if (isAnimationFrame(id)) {
            addFrame(id)
            return
        }
        if (doc.layerCount() >= _state.value.layerLimit) return
        exec(DuplicateNode(id))
    }

    override fun clearLayer(id: String) {
        if (doc.findNode(id) !is RasterLayer) return
        exec(ClearLayer(id))
    }

    override fun mergeDown(id: String) {
        val node = doc.findNode(id) as? RasterLayer ?: return
        val parent = node.parent ?: return
        val below = parent.children.getOrNull(parent.indexOf(node) - 1)
        if (below !is RasterLayer) return
        try {
            exec(MergeDown(id, Compositor))
        } catch (_: VectorOperationException) {
            saveError.value = uiString(R.string.vector_operation_unsupported)
        }
    }

    override fun selectLayer(id: String) {
        if (isAnimationFrame(id)) {
            selectAnimationFrame(id)
            return
        }
        finishShape(commit = true)
        finishTransform(apply = true)
        finishGradient(apply = true)
        commitPendingOpacity()
        doc.activeId = id
        refreshLayers()
    }

    override fun moveLayer(id: String, toDisplayIndex: Int) {
        val node = doc.findNode(id) ?: return
        val parent = node.parent ?: return
        val count = parent.children.size
        val target = (count - 1 - toDisplayIndex).coerceIn(0, count - 1)
        if (target == parent.indexOf(node)) return
        exec(MoveNode(id, parent.id, target))
    }

    override fun setLayerVisible(id: String, visible: Boolean) {
        // Frames are a one-visible-at-a-time group: showing one selects it, hiding the active one is ignored.
        if (isAnimationFrame(id)) {
            if (visible) selectAnimationFrame(id)
            return
        }
        props(id, visible = visible)
    }
    override fun setLayerBlend(id: String, mode: BlendMode) = props(id, blendMode = mode)
    override fun setLayerClipped(id: String, clipped: Boolean) = props(id, clipped = clipped)
    override fun setLayerAlphaLock(id: String, locked: Boolean) = props(id, alphaLock = locked)
    override fun renameLayer(id: String, name: String) = props(id, newName = name)

    override fun setLayerColorTag(id: String, tag: ColorTag) = exec(SetNodeProps(id, colorTag = tag))
    override fun setLayerLocked(id: String, locked: Boolean) = exec(SetNodeProps(id, locked = locked))
    override fun setLayerReference(id: String, reference: Boolean) =
        // Adjustment layers cannot be the document reference (core rejects it).
        if (reference && doc.findNode(id) is AdjustmentLayer) Unit
        else exec(SetNodeProps(id, reference = reference))

    override fun toggleGroupExpanded(id: String) {
        val g = doc.findNode(id) as? GroupNode ?: return
        g.expanded = !g.expanded
        markDirty()
        refreshLayers()
    }

    override fun groupLayer(id: String) {
        val n = doc.findNode(id) ?: return
        if (n is FilterLayer) return
        exec(GroupNodes(listOf(n.id), getApplication<Application>().getString(R.string.group_default_name, groupCount() + 1)))
    }

    private fun groupCount(): Int { var n = 0; doc.root.walk { if (it is GroupNode) n++ }; return n }

    override fun ungroupLayer(id: String) {
        if (doc.findNode(id) is GroupNode) exec(Ungroup(id))
    }

    override fun addMask(id: String, init: MaskInit) {
        if (doc.findNode(id)?.mask != null) return
        exec(AddMask(id, init, Compositor))
        selectEditTarget(id, EditTarget.MASK)
    }

    override fun deleteMask(id: String) {
        if (doc.findNode(id)?.mask == null) return
        exec(DeleteMask(id))
        if (doc.activeId == id) doc.activeTarget = EditTarget.LAYER
        refreshLayers()
    }

    override fun applyMask(id: String) {
        if (doc.findNode(id)?.mask == null) return
        exec(ApplyMask(id))
        if (doc.activeId == id) doc.activeTarget = EditTarget.LAYER
        refreshLayers()
    }

    override fun setMaskEnabled(id: String, enabled: Boolean) = exec(SetMaskProps(id, enabled = enabled))
    override fun invertMask(id: String) = exec(InvertMask(id))

    override fun selectEditTarget(id: String, target: EditTarget) {
        val n = doc.findNode(id) ?: return
        doc.activeId = n.id
        doc.activeTarget = if (target == EditTarget.MASK && n.mask != null) EditTarget.MASK else EditTarget.LAYER
        refreshLayers()
    }

    /** Live drag: applied immediately, recorded as one undo step after the drag settles. */
    override fun setLayerOpacity(id: String, opacity: Float) {
        val node = doc.findNode(id) ?: return
        if (pendingOpacityId != id) {
            commitPendingOpacity()
            pendingOpacityId = id
            pendingOpacityStart = node.opacity
        }
        node.opacity = opacity.coerceIn(0f, 1f)
        canvas?.invalidate(null, null)
        refreshLayers()
        opacityJob?.cancel()
        opacityJob = viewModelScope.launch { delay(600); commitPendingOpacity() }
    }

    private var pendingOpacityId: String? = null
    private var pendingOpacityStart = 1f
    private var opacityJob: Job? = null

    private fun commitPendingOpacity() {
        val id = pendingOpacityId ?: return
        pendingOpacityId = null
        opacityJob?.cancel()
        val node = doc.findNode(id) ?: return
        val final = node.opacity
        if (final == pendingOpacityStart) return
        node.opacity = pendingOpacityStart
        history.execute(doc, SetNodeProps(id, opacity = final))
    }

    // ---- animation ----

    override fun toggleAnimationPanel() {
        val open = !_state.value.animationPanelOpen
        // One bottom timeline at a time: opening the animation leaves the video preview first.
        if (open) {
            if (_state.value.video?.recordingAudio == true) stopAudioRecording()
            leaveVideoPreview()
        }
        _state.update {
            it.copy(
                animationPanelOpen = open,
                videoPanelOpen = if (open) false else it.videoPanelOpen,
            )
        }
    }

    /**
     * Converts the animation into a video timeline the first time and opens the panel afterwards. The animation
     * metadata and frames are kept; only the video block is added.
     */
    override fun startVideoMode() {
        if (doc.video == null) {
            if (doc.animation == null || Animation.frames(doc).isEmpty()) return
            commitDocumentEdits()
            val meta = Video.fromAnimation(doc, uiString(R.string.video_track_drawing)) ?: return
            doc.video = meta
            markDirty()
        }
        if (_state.value.animation?.playing == true) stopAnimationPlayback()
        _state.update { it.copy(animationPanelOpen = false, videoPanelOpen = true) }
        refreshVideo()
        enterVideoPreview()
    }

    override fun toggleVideoPanel() {
        if (doc.video == null) {
            _state.update { it.copy(videoPanelOpen = false) }
            return
        }
        val open = !_state.value.videoPanelOpen
        if (open) {
            if (_state.value.animation?.playing == true) stopAnimationPlayback()
            // One bottom timeline at a time: opening the video closes the animation panel.
            _state.update { it.copy(videoPanelOpen = true, animationPanelOpen = false) }
            refreshVideo()
            enterVideoPreview()
        } else {
            if (_state.value.video?.recordingAudio == true) stopAudioRecording()
            leaveVideoPreview()
            _state.update { it.copy(videoPanelOpen = false) }
        }
    }

    override fun seekVideo(tick: Long) {
        val video = _state.value.video ?: return
        if (video.playing || videoPlayJob != null) stopVideoPlayback(restoreEditingFrame = false)
        val duration = _state.value.video?.durationTicks ?: video.durationTicks
        val clamped = VideoPlaybackCursor.clampTick(tick, duration)
        if (_state.value.video?.playheadTick != clamped) {
            _state.update { it.copy(video = it.video?.copy(playheadTick = clamped)) }
        }
        // Scrubbing is preview-only: no history entry, no timelapse frame and no dirty flag.
        if (videoPreviewActive) showVideoFrame(clamped)
        if (_state.value.video?.playing != true) audioPreview.seekTo(previewMilliseconds(clamped))
    }

    override fun selectVideoClip(id: String?) {
        val meta = doc.video
        if (id != null && meta != null) {
            // Selecting a drawing clip also selects the track that owns it, so the next edit applies there.
            val track = VideoEdit.trackOfClip(meta, id)
            if (track != null && _state.value.video?.selectedTrackId != track.id) {
                rememberEditingFrame()
                // The selected clip's frame becomes that track's editing frame, so Frames… opens on it.
                val clipFrameId = track.clips.firstOrNull { it.id == id }?.frameId
                if (clipFrameId != null && Video.frames(doc, track).any { it.id == clipFrameId }) {
                    videoEditFrameIds[track.id] = clipFrameId
                    animFrameId = clipFrameId
                } else {
                    animFrameId = videoEditFrameIds[track.id]
                }
                _state.update { s ->
                    s.copy(
                        video = s.video?.copy(
                            selectedTrackId = track.id,
                            selectedClipId = id,
                        ),
                    )
                }
                return
            }
        }
        _state.update { it.copy(video = it.video?.copy(selectedClipId = id)) }
    }

    override fun selectVideoTrack(id: String) {
        val meta = doc.video ?: return
        val track = meta.tracks.firstOrNull { it.id == id } ?: return
        if (_state.value.video?.selectedTrackId == id) return
        rememberEditingFrame()
        animFrameId = videoEditFrameIds[id]
        _state.update { s ->
            val video = s.video ?: return@update s
            s.copy(
                video = video.copy(
                    selectedTrackId = id,
                    selectedClipId = video.selectedClipId?.takeIf { clipId ->
                        track.clips.any { it.id == clipId } || video.audio?.clips?.any { it.id == clipId } == true
                    },
                ),
            )
        }
        // While the preview runs, its visibility override stays in charge; otherwise show the track's frame.
        if (videoPreviewActive) refreshVideo() else refreshLayers()
    }

    override fun addVideoTrack() {
        val meta = doc.video ?: return
        if (meta.tracks.size >= VideoEdit.MAX_TRACKS) return
        if (_state.value.video?.recordingAudio == true) return
        if (doc.layerCount() >= _state.value.layerLimit) return
        stopVideoPlayback(restoreEditingFrame = false)
        val name = nextDrawingTrackName(meta)
        val group = GroupNode(newNodeId(), name)
        val frame = doc.newRasterLayer(uiString(R.string.animation_frame_label, 1))
        group.add(frame)
        val anchor = meta.tracks.firstOrNull()?.let { doc.findNode(it.groupId) }
        val parent = anchor?.parent ?: doc.root
        val index = anchor?.let { parent.indexOf(it) + 1 } ?: parent.children.size
        parent.add(group, index.coerceIn(0, parent.children.size))
        val track = VideoTrack(
            id = "vtrack-${group.id}",
            name = name,
            groupId = group.id,
            clips = listOf(VideoClip(newNodeId(), frame.id, 0L, VideoEdit.DEFAULT_CLIP_TICKS)),
        )
        val updated = VideoEdit.addTrack(meta, track)
        if (updated == meta) {
            parent.remove(group)
            return
        }
        doc.video = updated
        doc.activeId = frame.id
        doc.activeTarget = EditTarget.LAYER
        animFrameId = frame.id
        videoEditFrameIds[track.id] = frame.id
        markDirty()
        _state.update { s ->
            s.copy(video = s.video?.copy(selectedTrackId = track.id, selectedClipId = null))
        }
        if (videoPreviewActive) {
            refreshLayerRowsAfterPreview()
            refreshVideo()
            showVideoFrame(_state.value.video?.playheadTick ?: 0L)
        } else {
            refreshLayers()
        }
        invalidateAudioMix()
        prepareAudioMix()
        canvas?.invalidate(null, null)
    }

    override fun deleteVideoTrack(id: String) {
        val meta = doc.video ?: return
        if (meta.tracks.size <= 1) return
        stopVideoPlayback(restoreEditingFrame = false)
        val removed = meta.tracks.firstOrNull { it.id == id } ?: return
        val updated = VideoEdit.deleteTrack(meta, id)
        if (updated == meta) return
        // The artwork is kept: only the timeline reference and its clips go. Hide the group and its frames so
        // the orphaned group never composites into a preview or an export until the user edits it as a normal
        // layer group.
        for (frame in Video.frames(doc, removed)) frame.visible = false
        (doc.findNode(removed.groupId) as? GroupNode)?.visible = false
        doc.video = updated
        val remaining = updated.tracks.first()
        if (doc.animation?.frameGroupId == removed.groupId) {
            // The animation panel follows the surviving track; the old group stays as ordinary layers.
            doc.animation?.frameGroupId = remaining.groupId
        }
        videoEditFrameIds.remove(id)
        markDirty()
        _state.update { s ->
            val video = s.video ?: return@update s
            val selectedTrack = video.selectedTrackId?.takeIf { trackId ->
                updated.tracks.any { it.id == trackId }
            } ?: remaining.id
            s.copy(
                video = video.copy(
                    selectedTrackId = selectedTrack,
                    selectedClipId = video.selectedClipId?.takeIf { clipId ->
                        updated.tracks.any { track -> track.clips.any { it.id == clipId } } ||
                            video.audio?.clips?.any { it.id == clipId } == true
                    },
                ),
            )
        }
        val selectedTrack = _state.value.video?.selectedTrackId
            ?.let { trackId -> updated.tracks.firstOrNull { it.id == trackId } }
            ?: remaining
        animFrameId = videoEditFrameIds[selectedTrack.id]
            ?: Video.frames(doc, selectedTrack).firstOrNull()?.id
        if (videoPreviewActive) {
            refreshLayerRowsAfterPreview()
            refreshVideo()
            showVideoFrame(_state.value.video?.playheadTick ?: 0L)
        } else {
            refreshLayers()
        }
        invalidateAudioMix()
        prepareAudioMix()
        canvas?.invalidate(null, null)
    }

    override fun setVideoPlaying(playing: Boolean) {
        if (playing && _state.value.video?.recordingAudio == true) return
        if (playing) startVideoPlayback() else stopVideoPlayback(restoreEditingFrame = false)
    }

    override fun stopVideo() {
        if (_state.value.video == null) return
        stopVideoPlayback(restoreEditingFrame = false)
        _state.update { it.copy(video = it.video?.copy(playheadTick = 0L)) }
        audioPreview.pause()
        audioPreview.seekTo(0)
        if (videoPreviewActive) showVideoFrame(0L)
    }

    override fun setVideoLoopsPreview(on: Boolean) {
        _state.update { it.copy(video = it.video?.copy(loopPreview = on)) }
        audioPreview.setLooping(on)
    }

    override fun setVideoSnap(on: Boolean) {
        _state.update { it.copy(video = it.video?.copy(snapEnabled = on)) }
    }

    override fun addVideoClip(frameId: String?) {
        if (doc.video == null) return
        stopVideoPlayback(restoreEditingFrame = false)
        val meta = doc.video ?: return
        val selectedId = _state.value.video?.selectedClipId
        val selectedTrack = _state.value.video?.selectedTrackId
            ?.let { id -> meta.tracks.firstOrNull { it.id == id } }
        val track = selectedTrack
            ?: selectedId?.let { id -> VideoEdit.trackOfClip(meta, id) }
            ?: meta.tracks.firstOrNull()
            ?: return
        val selected = selectedId?.let { id -> track.clips.firstOrNull { it.id == id } }
        val frames = Video.frames(doc, track)
        val chosen = if (frameId == null) {
            null
        } else {
            frameId.takeIf { id -> frames.any { it.id == id } }
                ?: selected?.frameId?.takeIf { id -> frames.any { it.id == id } }
                ?: frames.firstOrNull()?.id
        }
        if (frameId != null && chosen == null) return
        val duration = selected?.durationTicks ?: VideoEdit.DEFAULT_CLIP_TICKS
        val id = newNodeId()
        val updated = VideoEdit.add(
            meta = meta,
            trackId = track.id,
            afterClipId = selected?.id,
            clipId = id,
            frameId = chosen,
            durationTicks = duration,
            playheadTick = _state.value.video?.playheadTick ?: 0L,
        )
        if (updated == meta) return
        doc.video = updated
        markDirty()
        refreshVideo()
        invalidateAudioMix()
        prepareAudioMix()
        val start = updated.tracks.firstOrNull { it.id == track.id }
            ?.clips?.firstOrNull { it.id == id }?.startTick ?: 0L
        _state.update { it.copy(video = it.video?.copy(selectedClipId = id, playheadTick = start)) }
        if (videoPreviewActive) showVideoFrame(start)
    }

    override fun deleteVideoClip(id: String) {
        if (doc.video == null) return
        stopVideoPlayback(restoreEditingFrame = false)
        val meta = doc.video ?: return
        val track = meta.tracks.firstOrNull { t -> t.clips.any { it.id == id } } ?: return
        val updated = VideoEdit.delete(meta, track.id, id)
        if (updated == meta) return
        doc.video = updated
        markDirty()
        refreshVideo()
        invalidateAudioMix()
        prepareAudioMix()
        if (videoPreviewActive) showVideoFrame(_state.value.video?.playheadTick ?: 0L)
    }

    override fun setVideoClipDuration(id: String, ticks: Long) {
        if (doc.video == null) return
        stopVideoPlayback(restoreEditingFrame = false)
        val meta = doc.video ?: return
        val track = meta.tracks.firstOrNull { t -> t.clips.any { it.id == id } } ?: return
        val updated = VideoEdit.trim(meta, track.id, id, ticks)
        if (updated == meta) return
        doc.video = updated
        markDirty()
        refreshVideo()
        invalidateAudioMix()
        prepareAudioMix()
        if (videoPreviewActive) showVideoFrame(_state.value.video?.playheadTick ?: 0L)
    }

    override fun moveVideoClip(id: String, startTick: Long) {
        if (doc.video == null) return
        stopVideoPlayback(restoreEditingFrame = false)
        val meta = doc.video ?: return
        val track = meta.tracks.firstOrNull { t -> t.clips.any { it.id == id } } ?: return
        val updated = VideoEdit.move(meta, track.id, id, startTick)
        if (updated == meta) return
        doc.video = updated
        markDirty()
        refreshVideo()
        invalidateAudioMix()
        prepareAudioMix()
        if (videoPreviewActive) showVideoFrame(_state.value.video?.playheadTick ?: 0L)
    }

    override fun setVideoTrackVisible(id: String, visible: Boolean) {
        if (doc.video == null) return
        stopVideoPlayback(restoreEditingFrame = false)
        val meta = doc.video ?: return
        val updated = VideoEdit.setTrackVisible(meta, id, visible)
        if (updated == meta) return
        doc.video = updated
        markDirty()
        refreshVideo()
        if (videoPreviewActive) showVideoFrame(_state.value.video?.playheadTick ?: 0L)
    }

    // ---- video audio (S4) ----

    override fun importAudio() {
        if (doc.video == null) return
        _state.update { it.copy(video = it.video?.copy(audioMessage = null)) }
        audioImportRequest.value = true
    }

    /** Copies the picked file into the project and inserts a clip at the playhead. Runs on an IO thread. */
    fun importAudio(uri: Uri) {
        val targetId = doc.id
        val projectDir = store.dirFor(targetId)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                ioLock.withLock {
                    runCatching { ProjectAudio.import(getApplication<Application>().contentResolver, uri, projectDir) }
                }
            }
            if (doc.id != targetId) {
                // The project changed while the picker was open: remove the copy instead of leaking it.
                result.getOrNull()?.let { File(projectDir, it.relativePath).delete() }
                return@launch
            }
            result.onSuccess { imported ->
                insertAudioClip(
                    file = imported.relativePath,
                    name = imported.name,
                    durationTicks = imported.info.durationTicks,
                )
            }.onFailure { t ->
                _state.update { it.copy(video = it.video?.copy(audioMessage = audioFailureMessage(t))) }
            }
        }
    }

    override fun startAudioRecording() {
        if (doc.video == null) return
        if (_state.value.video?.recordingAudio == true) {
            stopAudioRecording()
            return
        }
        if (!hasRecordPermission()) {
            recordPermissionRequest.value = true
            return
        }
        beginAudioRecording()
    }

    /** Result of the activity permission dialog; a denial explains the state and keeps import available. */
    fun onRecordPermissionResult(granted: Boolean) {
        recordPermissionRequest.value = false
        if (!granted) {
            setAudioMessage(uiString(R.string.video_audio_permission_denied))
            return
        }
        beginAudioRecording()
    }

    override fun stopAudioRecording() {
        val recorder = audioRecorder ?: return
        audioRecordJob?.cancel()
        audioRecordJob = null
        val file = recorder.stop()
        audioRecorder = null
        _state.update { it.copy(video = it.video?.copy(recordingAudio = false, recordingMs = 0L)) }
        if (file == null) {
            setAudioMessage(uiString(R.string.video_audio_record_failed))
            return
        }
        val info = runCatching { ProjectAudio.probe(file) }.getOrElse { t ->
            file.delete()
            setAudioMessage(audioFailureMessage(t))
            return
        }
        insertAudioClip(
            file = ProjectAudio.relativePath(store.dirFor(doc.id), file),
            name = uiString(R.string.video_audio_recording_name),
            durationTicks = info.durationTicks,
            startTick = audioRecordStartTick,
        )
    }

    override fun deleteAudioClip(id: String) {
        applyAudioEdit { AudioTimeline.delete(it, id) }
    }

    override fun setAudioClipVolume(id: String, volume: Float) {
        applyAudioEdit { AudioTimeline.setClipVolume(it, id, volume) }
    }

    override fun moveAudioClip(id: String, startTick: Long) {
        applyAudioEdit { AudioTimeline.move(it, id, startTick) }
    }

    override fun setAudioClipDuration(id: String, ticks: Long) {
        applyAudioEdit { AudioTimeline.trim(it, id, ticks) }
    }

    override fun setAudioTrackVolume(volume: Float) {
        applyAudioEdit { AudioTimeline.setTrackVolume(it, volume) }
    }

    override fun setAudioMasterVolume(volume: Float) {
        applyAudioEdit { AudioTimeline.setMasterVolume(it, volume) }
    }

    override fun setAudioMuted(muted: Boolean) {
        val meta = doc.video ?: return
        val updated = AudioTimeline.setMuted(meta, muted)
        if (updated == meta) return
        doc.video = updated
        markDirty()
        // The mute switch is applied to the player immediately; the mix key includes it, so the cached file
        // of the other mute state is never reused.
        audioPreview.setMuted(muted)
        refreshVideo()
        _state.update { it.copy(video = it.video?.copy(audioMessage = null)) }
        invalidateAudioMix()
        prepareAudioMix()
    }

    /** Applies one copy-on-write audio edit, persists it and rebuilds the preview mix. */
    private fun applyAudioEdit(edit: (VideoMeta) -> VideoMeta) {
        val meta = doc.video ?: return
        val updated = edit(meta)
        if (updated == meta) return
        stopVideoPlayback(restoreEditingFrame = false)
        doc.video = AudioTimeline.normalize(updated)
        markDirty()
        refreshVideo()
        _state.update { it.copy(video = it.video?.copy(audioMessage = null)) }
        invalidateAudioMix()
        prepareAudioMix()
        if (videoPreviewActive) showVideoFrame(_state.value.video?.playheadTick ?: 0L)
    }

    /** Inserts a project audio file as a clip at [startTick] (default: the playhead) and prepares the mix. */
    private fun insertAudioClip(
        file: String,
        name: String,
        durationTicks: Long,
        startTick: Long = _state.value.video?.playheadTick ?: 0L,
    ) {
        val meta = doc.video ?: return
        val clip = AudioClip(
            id = newNodeId(),
            file = file,
            name = name,
            startTick = startTick.coerceAtLeast(0L),
            durationTicks = durationTicks.coerceAtLeast(1L),
            volume = 1f,
        )
        val updated = AudioTimeline.insert(meta, clip)
        if (updated == meta) return
        stopVideoPlayback(restoreEditingFrame = false)
        doc.video = updated
        markDirty()
        refreshVideo()
        _state.update {
            it.copy(video = it.video?.copy(selectedClipId = clip.id, audioMessage = null))
        }
        invalidateAudioMix()
        prepareAudioMix()
        if (videoPreviewActive) showVideoFrame(_state.value.video?.playheadTick ?: 0L)
    }

    private fun beginAudioRecording() {
        if (audioRecorder != null || doc.video == null) return
        stopVideoPlayback(restoreEditingFrame = false)
        val projectDir = store.dirFor(doc.id)
        val file = ProjectAudio.recordingFile(projectDir)
        val recorder = AudioRecorder(getApplication())
        if (!recorder.start(file)) {
            setAudioMessage(uiString(R.string.video_audio_record_failed))
            return
        }
        audioRecorder = recorder
        audioRecordStartTick = _state.value.video?.playheadTick ?: 0L
        audioRecordStartMs = SystemClock.elapsedRealtime()
        _state.update {
            it.copy(video = it.video?.copy(recordingAudio = true, recordingMs = 0L, audioMessage = null))
        }
        audioRecordJob?.cancel()
        audioRecordJob = viewModelScope.launch {
            while (isActive) {
                delay(200L)
                val elapsed = SystemClock.elapsedRealtime() - audioRecordStartMs
                val ticks = elapsed * VIDEO_TICKS_PER_SECOND / 1000L
                _state.update { it.copy(video = it.video?.copy(recordingMs = ticks)) }
            }
        }
    }

    /** Drops a recording without inserting it; used when the document is replaced or the studio is left. */
    private fun abandonAudioRecording() {
        val recorder = audioRecorder ?: return
        audioRecordJob?.cancel()
        audioRecordJob = null
        recorder.discard()
        audioRecorder = null
        _state.update { it.copy(video = it.video?.copy(recordingAudio = false, recordingMs = 0L)) }
    }

    private fun hasRecordPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            getApplication(),
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

    private fun setAudioMessage(message: String?) {
        _state.update { it.copy(video = it.video?.copy(audioMessage = message)) }
    }

    private fun audioFailureMessage(t: Throwable): String = when (t) {
        is AudioImportFailure.UnsupportedCodec -> uiString(R.string.video_audio_unsupported_codec, t.codec)
        is AudioImportFailure.TooManyChannels ->
            uiString(R.string.video_audio_channels, t.codec, t.channels)
        is AudioImportFailure.NoAudioTrack -> uiString(R.string.video_audio_no_track)
        is AudioImportFailure.Unreadable -> uiString(R.string.video_audio_unreadable)
        is AudioMixFailure -> when (t.kind) {
            AudioMixFailure.Kind.MISSING_FILE ->
                uiString(R.string.video_audio_missing_file, t.clipName ?: t.detail.orEmpty())
            AudioMixFailure.Kind.UNSUPPORTED_CODEC ->
                uiString(R.string.video_audio_unsupported_codec, t.detail.orEmpty())
            AudioMixFailure.Kind.NO_CLIPS -> uiString(R.string.video_export_audio_none)
            else -> uiString(R.string.video_audio_mix_failed, t.detail ?: t.kind.name)
        }
        else -> uiString(R.string.video_audio_import_failed, t.message ?: uiString(R.string.unknown_error))
    }

    /** Cancels a running mix and drops the prepared file; the next [prepareAudioMix] rebuilds it. */
    private fun invalidateAudioMix() {
        audioMixToken++
        audioMixJob?.cancel()
        audioMixJob = null
        audioMixFile = null
        audioMixKey = null
        audioPreview.release()
    }

    /**
     * Prepares the offline mix used by preview and export. The cache key covers every clip, gain and file fact,
     * so an edit always produces a new file; an unchanged timeline reuses the cached one.
     */
    private fun prepareAudioMix() {
        val meta = doc.video ?: return
        val audio = meta.audio
        val duration = Video.durationTicks(meta)
        if (audio == null || audio.clips.isEmpty() || duration <= 0L) {
            invalidateAudioMix()
            _state.update {
                it.copy(video = it.video?.copy(audioPreparing = false, audioPreviewUnavailable = false))
            }
            return
        }
        val projectDir = store.dirFor(doc.id)
        val facts = audio.clips.map { it.file }.distinct().associateWith { relative ->
            val file = File(projectDir, relative)
            AudioMix.FileFacts(
                size = if (file.isFile) file.length() else -1L,
                modified = if (file.isFile) file.lastModified() else -1L,
            )
        }
        val key = AudioMix.cacheKey(audio, duration, facts)
        if (key == audioMixKey && audioMixFile?.isFile == true) return
        audioMixToken++
        val token = audioMixToken
        audioMixJob?.cancel()
        audioMixJob = null
        audioMixFile = null
        audioMixKey = key
        audioPreview.release()
        _state.update {
            it.copy(video = it.video?.copy(audioPreparing = true, audioPreviewUnavailable = false))
        }
        audioMixJob = viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val scope = this
                    AudioMixer.prepare(
                        projectDir = projectDir,
                        audio = audio,
                        durationTicks = duration,
                        cacheDir = getApplication<Application>().cacheDir,
                        checkCancelled = {
                            if (!scope.isActive) throw CancellationException("audio mix cancelled")
                        },
                    )
                }
                if (token != audioMixToken) return@launch
                audioMixFile = file
                _state.update { it.copy(video = it.video?.copy(audioPreparing = false)) }
                if (_state.value.video?.playing == true) startAudioPreview()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                if (token == audioMixToken) {
                    _state.update {
                        it.copy(
                            video = it.video?.copy(
                                audioPreparing = false,
                                audioMessage = audioFailureMessage(t),
                            ),
                        )
                    }
                }
            } finally {
                if (token == audioMixToken) audioMixJob = null
            }
        }
    }

    /** Starts the preview from the current playhead when the mix is ready. */
    private fun startAudioPreview() {
        val video = _state.value.video ?: return
        val audio = doc.video?.audio ?: return
        if (audio.clips.isEmpty() || audio.muted) return
        val file = audioMixFile?.takeIf { it.isFile } ?: run {
            if (_state.value.video?.audioPreparing != true) prepareAudioMix()
            return
        }
        val ok = audioPreview.play(
            file = file,
            startMs = previewMilliseconds(video.playheadTick),
            muted = false,
            looping = video.loopPreview,
        )
        if (ok) {
            if (video.audioPreviewUnavailable) {
                _state.update { it.copy(video = it.video?.copy(audioPreviewUnavailable = false)) }
            }
        } else {
            onAudioPreviewUnavailable()
        }
    }

    private fun onAudioPreviewUnavailable() {
        _state.update { it.copy(video = it.video?.copy(audioPreviewUnavailable = true)) }
    }

    private fun previewMilliseconds(tick: Long): Int =
        (tick.coerceAtLeast(0L) * 1000L / VIDEO_TICKS_PER_SECOND).toInt()

    // ---- video export (S3/S4) ----

    override fun exportVideo(options: VideoExportOptions) {
        if (_state.value.video?.recordingAudio == true) stopAudioRecording()
        val meta = doc.video ?: return
        if (videoExportBusy || Video.durationTicks(meta) <= 0L) return
        pendingVideoExport = options
        videoExportRequest.value = true
    }

    /** Clears the confirmed options when the system file picker returned without a URI. */
    fun cancelVideoExportPick() {
        pendingVideoExport = null
    }

    /**
     * Encodes the timeline to a cache temp file and copies it to [uri]. The job owns the progress state and
     * checks [videoExportCancelRequested] between frames and in the SAF copy. It never writes to the document:
     * the compositor gets a visibility map instead of changing node flags.
     */
    fun startVideoExport(uri: Uri) {
        val options = pendingVideoExport ?: return
        pendingVideoExport = null
        val meta = doc.video ?: return
        if (videoExportBusy) return
        val encoder = VideoEncoders.best()
        if (encoder == null) {
            publishVideoExportFailure(uiString(R.string.video_export_no_encoder))
            return
        }
        val heapBytes = largeHeapBytes()
        val choice = VideoExportPlan.choice(
            canvasWidth = doc.width,
            canvasHeight = doc.height,
            longSide = options.longSide,
            fps = options.outputFps,
            caps = encoder,
            largeHeapBytes = heapBytes,
        )
        val plan = choice.plan
        if (plan == null) {
            publishVideoExportFailure(videoExportRefusalMessage(choice, options, heapBytes))
            return
        }
        val durationTicks = Video.durationTicks(meta)
        val totalFrames = VideoExportPlan.frameCount(durationTicks, plan.fps)
        if (durationTicks <= 0L || totalFrames <= 0L) {
            publishVideoExportFailure(uiString(R.string.video_export_no_frames))
            return
        }
        val audio = meta.audio
        val includeAudio = options.includeAudio && audio != null && audio.clips.isNotEmpty() && !audio.muted
        val projectDir = store.dirFor(doc.id)
        if (includeAudio) {
            val missing = AudioTimeline.missingClips(audio) { File(projectDir, it).isFile }
            if (missing.isNotEmpty()) {
                publishVideoExportFailure(
                    uiString(R.string.video_audio_missing_file, missing.first().name),
                )
                return
            }
        }
        if (_state.value.video?.playing == true) stopVideoPlayback(restoreEditingFrame = false)
        if (_state.value.animation?.playing == true) stopAnimationPlayback()
        audioPreview.release()
        videoExportCancelRequested = false
        videoExportBusy = true
        val startedAt = SystemClock.elapsedRealtime()
        val docRef = doc
        _state.update {
            it.copy(
                videoExport = VideoExportUi(
                    phase = VideoExportPhase.PREPARING,
                    totalFrames = totalFrames,
                ),
            )
        }
        videoExportJob = viewModelScope.launch {
            val exportJob = coroutineContext[Job]
            val temp = File(getApplication<Application>().cacheDir, "video-export-${docRef.id}-${System.nanoTime()}.mp4")
            try {
                withContext(Dispatchers.IO) { deleteStaleVideoExports() }
                val mixedAudio = if (includeAudio) {
                    withContext(Dispatchers.IO) {
                        AudioMixer.prepare(
                            projectDir = projectDir,
                            audio = audio,
                            durationTicks = durationTicks,
                            cacheDir = getApplication<Application>().cacheDir,
                            checkCancelled = {
                                if (videoExportCancelRequested || exportJob?.isActive == false) {
                                    throw VideoExportCancelled()
                                }
                            },
                        )
                    }
                } else {
                    null
                }
                if (videoExportCancelRequested || exportJob?.isActive == false) throw VideoExportCancelled()
                withContext(Dispatchers.Default) {
                    VideoExporter.encode(
                        doc = docRef,
                        meta = meta,
                        plan = plan,
                        encoder = encoder,
                        output = temp,
                        audio = mixedAudio,
                        onProgress = { done, total ->
                            val elapsed = SystemClock.elapsedRealtime() - startedAt
                            _state.update { s ->
                                val current = s.videoExport ?: return@update s
                                s.copy(
                                    videoExport = current.copy(
                                        phase = VideoExportPhase.RENDERING,
                                        completedFrames = done,
                                        totalFrames = total,
                                        elapsedMs = elapsed,
                                    ),
                                )
                            }
                        },
                        isCancelled = { videoExportCancelRequested || exportJob?.isActive == false },
                    )
                }
                if (videoExportCancelRequested || exportJob?.isActive == false) throw VideoExportCancelled()
                _state.update { s ->
                    s.copy(
                        videoExport = s.videoExport?.copy(
                            phase = VideoExportPhase.WRITING,
                            completedFrames = totalFrames,
                            totalFrames = totalFrames,
                            elapsedMs = SystemClock.elapsedRealtime() - startedAt,
                        ),
                    )
                }
                withContext(Dispatchers.IO) {
                    copyVideoToUri(temp, uri) { videoExportCancelRequested || exportJob?.isActive == false }
                }
                _state.update { s ->
                    s.copy(
                        videoExport = s.videoExport?.copy(
                            phase = VideoExportPhase.WRITING,
                            completedFrames = totalFrames,
                            totalFrames = totalFrames,
                            elapsedMs = SystemClock.elapsedRealtime() - startedAt,
                            outcome = VideoExportOutcome.SUCCESS,
                        ),
                    )
                }
            } catch (cancelled: VideoExportCancelled) {
                _state.update { s ->
                    s.copy(
                        videoExport = s.videoExport?.copy(
                            outcome = VideoExportOutcome.CANCELLED,
                            cancelling = false,
                        ),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                val reason = when (t) {
                    is AudioMixFailure -> audioFailureMessage(t)
                    is AudioImportFailure -> audioFailureMessage(t)
                    else -> t.message?.takeIf { it.isNotBlank() } ?: uiString(R.string.unknown_error)
                }
                _state.update { s ->
                    s.copy(
                        videoExport = s.videoExport?.copy(
                            outcome = VideoExportOutcome.FAILED,
                            cancelling = false,
                            message = reason,
                        ),
                    )
                }
            } finally {
                temp.delete()
                videoExportBusy = false
                videoExportCancelRequested = false
                videoExportJob = null
            }
        }
    }

    override fun cancelVideoExport() {
        val ui = _state.value.videoExport ?: return
        if (ui.outcome != VideoExportOutcome.RUNNING) return
        videoExportCancelRequested = true
        _state.update { it.copy(videoExport = it.videoExport?.copy(cancelling = true)) }
    }

    override fun dismissVideoExport() {
        if (videoExportBusy) return
        _state.update { it.copy(videoExport = null) }
    }

    /** Why a chosen preset cannot be encoded; the dialog uses the same reasons before the picker opens. */
    private fun videoExportRefusalMessage(
        choice: VideoExportPlan.Choice,
        options: VideoExportOptions,
        largeHeapBytes: Long,
    ): String = when (choice.refusal) {
        VideoExportPlan.Refusal.MEMORY -> {
            val needed = choice.size?.let {
                VideoExportPlan.estimatedPeakBytes(it.width, it.height)
            } ?: 0L
            uiString(
                R.string.video_export_memory_reason,
                Formatter.formatShortFileSize(getApplication<Application>(), needed),
                Formatter.formatShortFileSize(getApplication<Application>(), largeHeapBytes),
            )
        }
        VideoExportPlan.Refusal.SIZE -> uiString(R.string.video_export_size_reason)
        else -> uiString(
            R.string.video_export_encoder_reason,
            videoExportPresetLabel(options.longSide),
            options.outputFps,
        )
    }

    /** Shows a failure that happened before the job could start (encoder gone, no frames). */
    private fun publishVideoExportFailure(message: String) {
        _state.update {
            it.copy(
                videoExport = VideoExportUi(
                    outcome = VideoExportOutcome.FAILED,
                    message = message,
                ),
            )
        }
    }

    /** Streams the finished temp file to the SAF document in 1 MiB chunks; cancellation is checked per chunk. */
    private fun copyVideoToUri(source: File, uri: Uri, isCancelled: () -> Boolean) {
        val resolver = getApplication<Application>().contentResolver
        val output = resolver.openOutputStream(uri)
            ?: throw VideoExportException("The selected file cannot be opened")
        output.use { out ->
            source.inputStream().use { input ->
                val buffer = ByteArray(1 shl 20)
                while (true) {
                    if (isCancelled()) throw VideoExportCancelled()
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
                out.flush()
            }
        }
    }

    /** Removes temp files of a previous process death; called on start and before each export. */
    private fun deleteStaleVideoExports() {
        val dir = getApplication<Application>().cacheDir
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith("video-export-") && file.name.endsWith(".mp4")) {
                file.delete()
            }
        }
    }

    /**
     * Starts the 60 Hz preview clock. The tick is computed from the elapsed time on every pass, so a late UI
     * frame drops ticks instead of queueing them. Only visibility and the active id change here: no history
     * entry, no timelapse frame and no dirty flag.
     */
    private fun startVideoPlayback() {
        val meta = doc.video ?: return
        val duration = Video.durationTicks(meta)
        if (duration <= 0L) return
        if (_state.value.animation?.playing == true) stopAnimationPlayback()
        stopVideoPlayback(restoreEditingFrame = false)
        if (!videoPreviewActive) {
            videoEditingActiveId = doc.activeId
            videoPreviewActive = true
        }
        val video = _state.value.video ?: return
        val start = VideoPlaybackCursor.startTick(video.playheadTick, duration)
        val startElapsed = SystemClock.elapsedRealtime()
        _state.update { it.copy(video = it.video?.copy(playing = true, playheadTick = start)) }
        showVideoFrame(start)
        startAudioPreview()
        val token = ++videoPlayToken
        videoPlayJob = viewModelScope.launch {
            try {
                var lastTick = -1L
                while (isActive) {
                    delay(8L)
                    val elapsed = SystemClock.elapsedRealtime() - startElapsed
                    val loop = _state.value.video?.loopPreview == true
                    val next = VideoPlaybackCursor.advance(start, elapsed, duration, loop)
                    if (next.tick != lastTick) {
                        lastTick = next.tick
                        showVideoFrame(next.tick)
                    }
                    if (next.finished) break
                }
            } finally {
                if (token == videoPlayToken) {
                    audioPreview.pause()
                    videoPlayJob = null
                    _state.update { s -> s.copy(video = s.video?.copy(playing = false)) }
                    refreshLayerRowsAfterPreview()
                    canvas?.invalidate(null, null)
                }
            }
        }
    }

    /**
     * Stops the clock. [restoreEditingFrame] true is the panel-exit path: the frame visible before the preview
     * comes back through [Animation.normalize]. Painting and timeline edits use false, so the preview frame on
     * screen stays the editing frame.
     */
    private fun stopVideoPlayback(restoreEditingFrame: Boolean) {
        val wasPlaying = videoPlayJob != null || _state.value.video?.playing == true
        audioPreview.pause()
        videoPlayToken++
        videoPlayJob?.cancel()
        videoPlayJob = null
        if (_state.value.video?.playing == true) {
            _state.update { it.copy(video = it.video?.copy(playing = false)) }
        }
        if (restoreEditingFrame && (videoPreviewActive || wasPlaying)) {
            restoreVideoEditingFrame()
        } else if (wasPlaying) {
            // Rows are rebuilt once on stop, never per tick; the preview visibility is kept.
            refreshLayerRowsAfterPreview()
            canvas?.invalidate(null, null)
        }
    }

    /** Shows [tick] on the canvas through frame visibility, without rebuilding layer rows. */
    private fun showVideoFrame(tick: Long) {
        val meta = doc.video ?: return
        val duration = Video.durationTicks(meta)
        val clamped = VideoPlaybackCursor.clampTick(tick, duration)
        // The exclusive end of the timeline keeps its last frame visible while the playhead shows the end.
        val frameTick = if (duration <= 0L) 0L else clamped.coerceAtMost(duration - 1L)
        val visibility = Video.visibleFrames(doc, meta, frameTick)
        // One tree walk per tick instead of a lookup per frame: long timelines can have hundreds of frames.
        val nodes = HashMap<String, Node>()
        doc.root.walk { nodes[it.id] = it }
        for ((id, visible) in visibility) nodes[id]?.visible = visible
        visibleVideoFrameId(meta, frameTick, nodes)?.let { doc.activeId = it }
        _state.update { s ->
            s.copy(
                activeLayerId = doc.activeId,
                video = s.video?.copy(playheadTick = clamped),
            )
        }
        canvas?.invalidate(null, null)
    }

    /** Topmost frame that the visible tracks show at [tick], or null for a gap/blank. */
    private fun visibleVideoFrameId(meta: VideoMeta, tick: Long, nodes: Map<String, Node>): String? {
        for (track in meta.tracks.asReversed()) {
            if (!track.visible) continue
            val frameId = Video.clipAt(track, tick)?.frameId ?: continue
            if (nodes[frameId] is RasterLayer) return frameId
        }
        return null
    }

    /** Remembers the editing frame and previews the current playhead. */
    private fun enterVideoPreview() {
        val video = _state.value.video ?: return
        if (!videoPreviewActive) {
            videoEditingActiveId = doc.activeId
            videoPreviewActive = true
        }
        showVideoFrame(video.playheadTick)
        prepareAudioMix()
    }

    /** Stops the preview and restores the frame that was active before the panel opened. */
    private fun leaveVideoPreview() {
        if (!videoPreviewActive && videoPlayJob == null && _state.value.video?.playing != true) {
            cancelAudioPreparation()
            return
        }
        stopVideoPlayback(restoreEditingFrame = true)
        cancelAudioPreparation()
        videoPreviewActive = false
        videoEditingActiveId = null
    }

    /** Cancels a mix that is still being prepared and releases the player; the cached file stays for a reopen. */
    private fun cancelAudioPreparation() {
        audioMixToken++
        audioMixJob?.cancel()
        audioMixJob = null
        audioPreview.release()
    }

    /**
     * Painting stops the preview on the frame on screen and makes it the editing frame, so the stroke lands on
     * the frame the user sees and closing the panel does not jump back to an older frame. If the frame belongs
     * to another drawing track, that track becomes the editing track too.
     */
    private fun commitVideoPreviewFrame() {
        val frame = doc.activeNode as? RasterLayer
        if (frame != null && frame.visible) {
            videoEditingActiveId = frame.id
            val track = trackOfFrame(frame.id)
            if (track != null) {
                animFrameId = frame.id
                videoEditFrameIds[track.id] = frame.id
                if (_state.value.video?.selectedTrackId != track.id) {
                    _state.update { s ->
                        val video = s.video ?: return@update s
                        s.copy(
                            video = video.copy(
                                selectedTrackId = track.id,
                                selectedClipId = video.selectedClipId?.takeIf { clipId ->
                                    track.clips.any { it.id == clipId } ||
                                        video.audio?.clips?.any { it.id == clipId } == true
                                },
                            ),
                        )
                    }
                }
            } else if (isAnimationFrame(frame.id)) {
                animFrameId = frame.id
            }
        }
        if (videoPlayJob != null || _state.value.video?.playing == true) {
            stopVideoPlayback(restoreEditingFrame = false)
        }
    }

    /** Restores the animation invariant of the editing track's frame active before the preview. */
    private fun restoreVideoEditingFrame() {
        val track = editingVideoTrack()
        val frames = if (track != null) Video.frames(doc, track) else Animation.frames(doc)
        val restore = animFrameId?.takeIf { id -> frames.any { it.id == id } }
            ?: track?.let { videoEditFrameIds[it.id] }?.takeIf { id -> frames.any { it.id == id } }
            ?: videoEditingActiveId?.takeIf { id -> frames.any { it.id == id } }
            ?: frames.firstOrNull()?.id
        if (restore != null) doc.activeId = restore
        normalizeEditingAnimation(clearOrphaned = false)
        val restored = doc.activeId?.takeIf { id -> frames.any { it.id == id } }
            ?: frames.firstOrNull()?.id
        animFrameId = restored
        if (track != null && restored != null) videoEditFrameIds[track.id] = restored
        refreshLayers()
        canvas?.invalidate(null, null)
    }

    /** Drawing track owning layer [frameId], or null when the layer is not a frame of the timeline. */
    private fun trackOfFrame(frameId: String): VideoTrack? =
        doc.video?.tracks?.firstOrNull { track -> Video.frames(doc, track).any { it.id == frameId } }

    /** The track the animation panel edits; falls back to the first drawing track with frames. */
    private fun editingVideoTrack(meta: VideoMeta? = doc.video): VideoTrack? {
        val tracks = meta?.tracks ?: return null
        if (tracks.isEmpty()) return null
        val selected = _state.value.video?.selectedTrackId
        return tracks.firstOrNull { it.id == selected && Video.frames(doc, it).isNotEmpty() }
            ?: tracks.firstOrNull { Video.frames(doc, it).isNotEmpty() }
            ?: tracks.first()
    }

    /** Frames of the editing drawing track, or the animation frames when the document has no video block. */
    private fun editingFrames(): List<RasterLayer> {
        val track = editingVideoTrack()
        return if (track != null) Video.frames(doc, track) else Animation.frames(doc)
    }

    /** Index of the frame the animation panel shows; [fallback] keeps it in range when the frame vanished. */
    private fun activeAnimationIndex(frames: List<RasterLayer>, fallback: String? = animFrameId): Int {
        val byActive = frames.indexOfFirst { it.id == doc.activeId }
        if (byActive >= 0) return byActive
        val byFallback = frames.indexOfFirst { it.id == fallback }
        return if (byFallback >= 0) byFallback else 0
    }

    /** Frame to show for [track]: the last one remembered for it, else the document active frame, else the first. */
    private fun frameForEditing(track: VideoTrack?, frames: List<RasterLayer>): RasterLayer {
        val candidates = listOfNotNull(animFrameId, track?.let { videoEditFrameIds[it.id] }, doc.activeId)
        val active = candidates.firstOrNull { id -> frames.any { it.id == id } }
        return frames.firstOrNull { it.id == active } ?: frames.first()
    }

    /** Remembers the current frame of the editing track before the selection moves to another one. */
    private fun rememberEditingFrame() {
        val track = editingVideoTrack() ?: return
        val frames = Video.frames(doc, track)
        val current = doc.activeId?.takeIf { id -> frames.any { it.id == id } }
            ?: animFrameId?.takeIf { id -> frames.any { it.id == id } }
        if (current != null) videoEditFrameIds[track.id] = current
    }

    /**
     * Restores the editing invariant across every drawing track: exactly [active] is visible in
     * [frames], every other frame of the timeline is hidden, the editing group is visible and [Document.activeId]
     * points at the frame. Non-frame layers keep their own visibility.
     */
    private fun applyEditingVisibility(
        editingGroupId: String?,
        frames: List<RasterLayer>,
        active: RasterLayer?,
    ) {
        doc.video?.let { meta ->
            for (track in meta.tracks) {
                if (track.groupId == editingGroupId) continue
                for (frame in Video.frames(doc, track)) frame.visible = false
            }
        }
        val animationGroup = doc.animation?.frameGroupId
        if (animationGroup != null && animationGroup != editingGroupId) {
            for (frame in Animation.frames(doc)) frame.visible = false
        }
        for (frame in frames) frame.visible = active != null && frame.id == active.id
        if (editingGroupId != null) (doc.findNode(editingGroupId) as? GroupNode)?.visible = true
        if (active != null) doc.activeId = active.id
    }

    /**
     * Applies the "one visible editing frame" invariant of the selected drawing track without publishing UI
     * state. Used by save and by the preview exit. Returns false when there is no animation source at all.
     */
    private fun normalizeEditingAnimation(clearOrphaned: Boolean): Boolean {
        val meta = doc.animation ?: return false
        val track = editingVideoTrack()
        if (track == null || track.groupId == meta.frameGroupId) {
            if (!Animation.normalize(doc, clearOrphaned)) return false
            val frames = Animation.frames(doc)
            if (frames.isEmpty()) return false
            val active = if (track != null) {
                frameForEditing(track, frames)
            } else {
                frames.firstOrNull { it.id == doc.activeId } ?: frames.first()
            }
            applyEditingVisibility(meta.frameGroupId, frames, active)
            animFrameId = active.id
            if (track != null) videoEditFrameIds[track.id] = active.id
            return true
        }
        val group = doc.findNode(track.groupId) as? GroupNode
        val frames = group?.children?.filterIsInstance<RasterLayer>() ?: emptyList()
        if (group == null || frames.isEmpty()) return Animation.normalize(doc, clearOrphaned)
        if (Animation.group(doc) == null && clearOrphaned) {
            // The original animation group was deleted; the surviving track keeps the animation editable.
            meta.frameGroupId = track.groupId
            meta.normalize()
        }
        val active = frameForEditing(track, frames)
        applyEditingVisibility(track.groupId, frames, active)
        animFrameId = active.id
        videoEditFrameIds[track.id] = active.id
        return true
    }

    /** Makes [frameId]'s track the editing track when it is not already selected; returns its frames. */
    private fun editingFramesFor(frameId: String): List<RasterLayer> {
        val track = trackOfFrame(frameId) ?: return editingFrames()
        if (_state.value.video?.selectedTrackId != track.id) {
            rememberEditingFrame()
            _state.update { s -> s.copy(video = s.video?.copy(selectedTrackId = track.id)) }
            animFrameId = videoEditFrameIds[track.id]
        }
        return Video.frames(doc, track)
    }

    /** "Drawing N" with the lowest suffix not already used by another track. */
    private fun nextDrawingTrackName(meta: VideoMeta): String {
        val used = meta.tracks.map { it.name }.toSet()
        for (n in (meta.tracks.size + 1)..(meta.tracks.size + VideoEdit.MAX_TRACKS + 1)) {
            val candidate = uiString(R.string.video_track_drawing_number, n)
            if (candidate !in used) return candidate
        }
        return uiString(R.string.video_track_drawing_number, meta.tracks.size + 1)
    }

    /**
     * Turns the active raster layer into the first frame. The layer is wrapped in a new group, so its pixels,
     * mask and position in the stack are kept; the group id is what [AnimationMeta] points at.
     */
    override fun startAnimation() {
        if (doc.animation != null) {
            // Orphaned metadata left by an undo that removed the frame group: start over cleanly.
            if (Animation.frames(doc).isNotEmpty()) return
            doc.animation = null
        }
        val layer = doc.activeRaster?.takeUnless { it is FilterLayer } ?: run {
            var found: RasterLayer? = null
            doc.root.walk { if (found == null && it is RasterLayer && it !is FilterLayer) found = it }
            found
        } ?: return
        finishShape(commit = true)
        finishTransform(apply = true)
        finishGradient(apply = true)
        commitPendingOpacity()
        val groupId = newNodeId()
        exec(GroupNodes(listOf(layer.id), getApplication<Application>().getString(R.string.animation_group_name), groupId))
        val group = doc.findNode(groupId) as? GroupNode ?: return
        group.visible = true
        group.expanded = false
        doc.animation = AnimationMeta(frameGroupId = groupId)
        doc.activeId = layer.id
        animFrameId = layer.id
        markDirty()
        refreshLayers()
        canvas?.invalidate(null, null)
    }

    /** Adds a copy of frame [sourceId] (default: the active frame) directly above it in its track. */
    private fun addFrame(sourceId: String?) {
        if (doc.animation == null) return
        if (doc.layerCount() >= _state.value.layerLimit) return
        stopAnimationPlayback()
        val frames = if (sourceId != null) editingFramesFor(sourceId) else editingFrames()
        val current = frames.firstOrNull { it.id == sourceId }
            ?: frames.firstOrNull { it.id == doc.activeId }
            ?: frames.firstOrNull { it.id == animFrameId }
            ?: frames.firstOrNull()
            ?: return
        val command = DuplicateNode(current.id)
        exec(command)
        val copy = command.copyId?.let { doc.findNode(it) as? RasterLayer } ?: return
        copy.name = getApplication<Application>().getString(R.string.animation_frame_label, frames.size + 1)
        doc.activeId = copy.id
        animFrameId = copy.id
        trackOfFrame(copy.id)?.let { videoEditFrameIds[it.id] = copy.id }
        markDirty()
        refreshLayers()
        canvas?.invalidate(null, null)
    }

    override fun addAnimationFrame() = addFrame(null)

    /** Deletes frame [id] from its track when at least one frame remains there. */
    private fun deleteFrame(id: String) {
        stopAnimationPlayback()
        val before = editingFramesFor(id)
        if (before.size <= 1) return
        val index = before.indexOfFirst { it.id == id }.coerceAtLeast(0)
        exec(DeleteNode(id))
        val after = editingFrames()
        val next = after.getOrNull(index.coerceAtMost(after.lastIndex)) ?: after.lastOrNull() ?: return
        doc.activeId = next.id
        doc.activeTarget = EditTarget.LAYER
        animFrameId = next.id
        trackOfFrame(next.id)?.let { videoEditFrameIds[it.id] = next.id }
        markDirty()
        refreshLayers()
        canvas?.invalidate(null, null)
    }

    override fun deleteAnimationFrame() {
        val frames = editingFrames()
        val current = frames.firstOrNull { it.id == doc.activeId }
            ?: frames.firstOrNull { it.id == animFrameId }
            ?: frames.firstOrNull()
            ?: return
        deleteFrame(current.id)
    }

    override fun selectAnimationFrame(id: String) {
        val frames = editingFramesFor(id)
        val frame = frames.firstOrNull { it.id == id } ?: return
        if (_state.value.videoPanelOpen || videoPreviewActive) {
            leaveVideoPreview()
            _state.update { it.copy(videoPanelOpen = false) }
        }
        val playing = _state.value.animation?.playing == true
        if (doc.activeId == id && !playing &&
            _state.value.animation?.activeIndex == activeAnimationIndex(frames, id)
        ) {
            if (!frame.visible) {
                applyEditingVisibility(editingVideoTrack()?.groupId ?: doc.animation?.frameGroupId, frames, frame)
                markDirty()
                refreshLayers()
            }
            return
        }
        stopAnimationPlayback()
        finishShape(commit = true)
        finishTransform(apply = true)
        finishGradient(apply = true)
        commitPendingOpacity()
        applyEditingVisibility(editingVideoTrack()?.groupId ?: doc.animation?.frameGroupId, frames, frame)
        doc.activeTarget = EditTarget.LAYER
        animFrameId = id
        trackOfFrame(id)?.let { videoEditFrameIds[it.id] = id }
        markDirty()
        refreshLayers()
        canvas?.invalidate(null, null)
    }

    override fun stepAnimationFrame(delta: Int) {
        val frames = editingFrames()
        if (frames.isEmpty()) return
        val index = activeAnimationIndex(frames)
        selectAnimationFrame(frames[Animation.step(index, delta, frames.size)].id)
    }

    override fun setAnimationPlaying(playing: Boolean) {
        if (playing) startAnimationPlayback() else stopAnimationPlayback()
    }

    /**
     * Starts the playback loop. Each frame only toggles visibility and the active id; the layer rows are
     * refreshed once on stop, so a 60 fps setting does not rebuild the panel every tick.
     */
    private fun startAnimationPlayback() {
        val meta = doc.animation ?: return
        val frames = editingFrames()
        if (frames.size < 2) return
        // Starting an already running loop only updates the rate, not the position.
        val alreadyPlaying = animPlayJob?.isActive == true
        if (!alreadyPlaying) stopAnimationPlayback()
        var index = activeAnimationIndex(frames)
        if (!alreadyPlaying && meta.playback == AnimationPlayback.ONCE && index >= frames.lastIndex) index = 0
        animForward = true
        animFrameId = frames[index].id
        showFrame(frames[index])
        _state.update { s -> s.copy(animation = s.animation?.copy(playing = true, activeIndex = index)) }
        if (alreadyPlaying) {
            animPlayJob?.cancel()
        }
        val token = ++animPlayToken
        animPlayJob = viewModelScope.launch {
            try {
                while (isActive) {
                    delay((1000L / meta.fps).coerceAtLeast(16L))
                    val current = editingFrames()
                    if (current.size < 2) break
                    val cursor = activeAnimationIndex(current)
                    val step = Animation.nextStep(cursor, current.size, meta.playback, animForward) ?: break
                    animForward = step.forward
                    animFrameId = current[step.index].id
                    showFrame(current[step.index])
                }
            } finally {
                if (token == animPlayToken) {
                    animPlayJob = null
                    _state.update { s -> s.copy(animation = s.animation?.copy(playing = false)) }
                    markDirty()
                    refreshLayers()
                    canvas?.invalidate(null, null)
                }
            }
        }
    }

    private fun stopAnimationPlayback() {
        val playing = animPlayJob != null || _state.value.animation?.playing == true
        animPlayToken++
        animPlayJob?.cancel()
        animPlayJob = null
        if (!playing) return
        _state.update { s -> s.copy(animation = s.animation?.copy(playing = false)) }
        markDirty()
        refreshLayers()
        canvas?.invalidate(null, null)
    }

    /** Makes [frame] the only visible frame and paints on it; playback calls this without rebuilding rows. */
    private fun showFrame(frame: RasterLayer) {
        val frames = editingFrames()
        val track = trackOfFrame(frame.id)
        applyEditingVisibility(track?.groupId ?: doc.animation?.frameGroupId, frames, frame)
        animFrameId = frame.id
        if (track != null) videoEditFrameIds[track.id] = frame.id
        val index = frames.indexOfFirst { it.id == frame.id }.coerceAtLeast(0)
        _state.update { s ->
            s.copy(
                activeLayerId = frame.id,
                animation = s.animation?.copy(activeIndex = index, playing = true, onion = emptyList()),
            )
        }
        canvas?.invalidate(null, null)
    }

    override fun setAnimationFps(fps: Int) {
        val meta = doc.animation ?: return
        val old = meta.fps
        meta.fps = fps
        if (meta.fps == old) return
        markDirty()
        if (_state.value.animation?.playing == true) {
            stopAnimationPlayback()
            startAnimationPlayback()
        } else {
            refreshAnimation()
        }
    }

    override fun setAnimationPlayback(mode: AnimationPlayback) {
        val meta = doc.animation ?: return
        if (meta.playback == mode) return
        meta.playback = mode
        markDirty()
        refreshAnimation()
    }

    override fun setAnimationOnionSkin(on: Boolean) {
        val meta = doc.animation ?: return
        if (meta.onionSkin == on) return
        meta.onionSkin = on
        markDirty()
        refreshAnimation()
    }

    override fun setAnimationOnionFrames(before: Int, after: Int) {
        val meta = doc.animation ?: return
        val b = before.coerceIn(0, AnimationMeta.MAX_ONION_FRAMES)
        val a = after.coerceIn(0, AnimationMeta.MAX_ONION_FRAMES)
        if (meta.onionBefore == b && meta.onionAfter == a) return
        meta.onionBefore = b
        meta.onionAfter = a
        markDirty()
        refreshAnimation()
    }

    /**
     * Publishes the animation block and restores the "one visible frame" invariant of the editing drawing
     * track. Onion frames are rendered from the frame pixels (not the whole composite) and cached by a version
     * fingerprint, so painting on the active frame does not rebuild the overlay.
     */
    private fun refreshAnimation() {
        val meta = doc.animation
        if (meta == null) {
            onionSignature = null
            onionCache = emptyList()
            animFrameId = null
            _state.update { it.copy(animation = null) }
            return
        }
        val track = editingVideoTrack()
        val usesTrack = track != null &&
            track.groupId != meta.frameGroupId &&
            Video.frames(doc, track).isNotEmpty()
        if (!normalizeEditingAnimation(clearOrphaned = false)) {
            onionSignature = null
            onionCache = emptyList()
            animFrameId = null
            _state.update { it.copy(animation = null) }
            return
        }
        val frames = if (usesTrack) Video.frames(doc, track) else Animation.frames(doc)
        if (frames.isEmpty()) {
            onionSignature = null
            onionCache = emptyList()
            animFrameId = null
            _state.update { it.copy(animation = null) }
            return
        }
        val active = frames.firstOrNull { it.id == doc.activeId } ?: frames.first()
        if (!usesTrack) {
            // Animation.normalize only knows the animation group; hide the other drawing track's frames.
            applyEditingVisibility(meta.frameGroupId, frames, active)
        }
        animFrameId = active.id
        if (track != null) videoEditFrameIds[track.id] = active.id
        val index = frames.indexOfFirst { it.id == active.id }.coerceAtLeast(0)
        val playing = _state.value.animation?.playing == true
        val frameUi = frames.mapIndexed { i, f -> AnimationFrameUi(f.id, i, thumbnailOf(f)) }
        val onion = if (meta.onionSkin && !playing) onionFrames(frames, index, meta) else emptyList()
        if (!meta.onionSkin || playing) {
            onionSignature = null
            onionCache = emptyList()
        }
        _state.update {
            it.copy(
                animation = AnimationUi(
                    fps = meta.fps,
                    playback = meta.playback,
                    onionSkin = meta.onionSkin,
                    onionBefore = meta.onionBefore,
                    onionAfter = meta.onionAfter,
                    frames = frameUi,
                    activeIndex = index,
                    playing = playing,
                    onion = onion,
                ),
                activeLayerId = doc.activeId,
            )
        }
    }

    /**
     * Publishes the video timeline. The block is normalized with `clearOrphaned = false`, so a frame deleted
     * by an undo that can still restore it keeps its clip ("Frame missing") instead of silently dropping it.
     * No history entry, dirty flag or canvas change is made here.
     */
    private fun refreshVideo() {
        val current = doc.video
        if (current == null) {
            cancelVideoPlayback()
            _state.update { it.copy(video = null, videoPanelOpen = false) }
            return
        }
        val meta = Video.normalize(current, doc, clearOrphaned = false)
        if (meta == null) {
            doc.video = null
            cancelVideoPlayback()
            _state.update { it.copy(video = null, videoPanelOpen = false) }
            return
        }
        if (meta != current) doc.video = meta
        val duration = Video.durationTicks(meta)
        val previous = _state.value.video
        val playhead = (previous?.playheadTick ?: 0L).coerceIn(0L, duration)
        val selectedTrackId = previous?.selectedTrackId
            ?.takeIf { id ->
                meta.tracks.any { it.id == id && Video.frames(doc, it).isNotEmpty() }
            }
            ?: meta.tracks.firstOrNull { Video.frames(doc, it).isNotEmpty() }?.id
            ?: meta.tracks.firstOrNull()?.id
        val selected = previous?.selectedClipId?.takeIf { id ->
            meta.tracks.any { track -> track.clips.any { it.id == id } } ||
                meta.audio?.clips?.any { it.id == id } == true
        }
        val tracks = meta.tracks.map { track ->
            val frames = Video.frames(doc, track)
            VideoTrackUi(
                id = track.id,
                name = track.name,
                visible = track.visible,
                clips = track.clips.map { clip ->
                    val frame = clip.frameId?.let { id -> frames.firstOrNull { it.id == id } }
                    VideoClipUi(
                        id = clip.id,
                        frameId = clip.frameId,
                        startTick = clip.startTick,
                        durationTicks = clip.durationTicks,
                        label = when {
                            clip.frameId == null -> uiString(R.string.video_clip_blank)
                            frame == null -> uiString(R.string.video_clip_missing_frame)
                            else -> frame.name
                        },
                        thumbnail = frame?.let(::thumbnailOf),
                        missing = clip.frameId != null && frame == null,
                    )
                },
            )
        }
        val projectDir = store.dirFor(doc.id)
        val audio = meta.audio?.let { track ->
            VideoAudioUi(
                muted = track.muted,
                volume = track.volume,
                masterVolume = track.masterVolume,
                clips = track.clips.map { clip ->
                    AudioClipUi(
                        id = clip.id,
                        name = clip.name,
                        startTick = clip.startTick,
                        durationTicks = clip.durationTicks,
                        volume = clip.volume,
                        missing = !File(projectDir, clip.file).isFile,
                    )
                },
            )
        }
        _state.update {
            it.copy(
                video = VideoUi(
                    durationTicks = duration,
                    playheadTick = playhead,
                    tracks = tracks,
                    audio = audio,
                    selectedClipId = selected,
                    selectedTrackId = selectedTrackId,
                    canAddTrack = meta.tracks.size < VideoEdit.MAX_TRACKS &&
                        doc.layerCount() < _state.value.layerLimit,
                    playing = previous?.playing == true && videoPlayJob != null,
                    loopPreview = previous?.loopPreview ?: false,
                    snapEnabled = previous?.snapEnabled ?: true,
                    audioPreparing = previous?.audioPreparing ?: false,
                    audioPreviewUnavailable = previous?.audioPreviewUnavailable ?: false,
                    audioMessage = previous?.audioMessage,
                    recordingAudio = previous?.recordingAudio ?: false,
                    recordingMs = previous?.recordingMs ?: 0L,
                ),
            )
        }
    }

    /** Cancels the preview without touching the document; used when the video block or the document goes. */
    private fun cancelVideoPlayback() {
        videoPlayToken++
        videoPlayJob?.cancel()
        videoPlayJob = null
        videoPreviewActive = false
        videoEditingActiveId = null
        audioMixToken++
        audioMixJob?.cancel()
        audioMixJob = null
        audioMixFile = null
        audioMixKey = null
        audioPreview.release()
    }

    /** Previous and next onion frames with their bitmaps; returns the cache when the pixels did not change. */
    private fun onionFrames(
        frames: List<RasterLayer>,
        index: Int,
        meta: AnimationMeta,
    ): List<OnionFrameUi> {
        val before = (1..meta.onionBefore).mapNotNull { d -> frames.getOrNull(index - d)?.let { d to it } }
        val after = (1..meta.onionAfter).mapNotNull { d -> frames.getOrNull(index + d)?.let { d to it } }
        val wanted = before + after
        if (wanted.isEmpty()) return emptyList()
        var signature = (index.toLong() shl 32) xor (meta.onionBefore.toLong() shl 8) xor meta.onionAfter.toLong()
        signature = signature * 31 + doc.width
        signature = signature * 31 + doc.height
        for ((_, frame) in wanted) {
            signature = signature * 31 + frame.id.hashCode()
            for ((key, tile) in frame.pixels.entries()) {
                signature = signature * 31 + key.packed + tile.version
            }
        }
        if (signature == onionSignature) return onionCache
        val out = ArrayList<OnionFrameUi>(wanted.size)
        for ((distance, frame) in before) {
            if (frame.pixels.keys().isEmpty()) continue
            val bitmap = gridToBitmap(frame.pixels, doc.width, doc.height, maxSide = ONION_MAX_SIDE).asImageBitmap()
            out.add(OnionFrameUi(bitmap, before = true, distance = distance))
        }
        for ((distance, frame) in after) {
            if (frame.pixels.keys().isEmpty()) continue
            val bitmap = gridToBitmap(frame.pixels, doc.width, doc.height, maxSide = ONION_MAX_SIDE).asImageBitmap()
            out.add(OnionFrameUi(bitmap, before = false, distance = distance))
        }
        onionSignature = signature
        onionCache = out
        return out
    }

    /** True when [id] is a frame layer of the animation or of any drawing track in video mode. */
    private fun isAnimationFrame(id: String): Boolean {
        val video = doc.video
        if (video != null) {
            return video.tracks.any { track -> Video.frames(doc, track).any { it.id == id } }
        }
        return doc.animation != null && Animation.frames(doc).any { it.id == id }
    }

    override fun setPaperColor(color: Rgba) {
        doc.paper.color = color
        markDirty()
        _state.update { it.copy(paperColor = color) }
        canvas?.invalidate(null, null)
    }

    override fun setPaperVisible(visible: Boolean) {
        doc.paper.visible = visible
        markDirty()
        _state.update { it.copy(paperVisible = visible) }
        canvas?.invalidate(null, null)
    }

    override fun setLightBackground(light: Boolean) {
        prefs?.lightBackground = light
        _state.update { it.copy(lightBackground = light) }
        canvas?.setLightBackground(light)
    }

    override fun setDoubleTapFits(enabled: Boolean) {
        prefs?.doubleTapFits = enabled
        _state.update { it.copy(doubleTapFits = enabled) }
        canvas?.doubleTapFits = enabled
    }

    override fun setGammaCorrect(on: Boolean) {
        if (doc.gammaCorrect == on) return
        doc.gammaCorrect = on
        markDirty()
        _state.update { it.copy(gammaCorrect = on) }
        // Every tile is composited differently now: the scene snapshot change makes the renderer redo them all.
        canvas?.invalidate(null, null)
    }

    /**
     * Runs [params] over the active layer (spec/filters.md). The layer is filtered on a private copy on a worker
     * thread; the result is committed with one [TilePatchCommand], so a large radius never blocks the UI and the
     * whole filter is a single undo step.
     */
    override fun applyFilter(params: FilterParams) {
        if (rejectVectorRasterEdit()) return
        if (filterBusy || stroke != null) return
        // A filter edits the frame on screen: stop the preview without jumping to another frame.
        if (videoPreviewActive || _state.value.video?.playing == true) commitVideoPreviewFrame()
        finishShape(commit = true)
        finishTransform(apply = true)
        finishGradient(apply = true)
        finishLiquify(commit = true)
        commitPendingOpacity()
        val layer = doc.activeRaster ?: return
        if (layer is FilterLayer) return
        if (!layer.visible || layer.effectivelyLocked) return
        val id = layer.id
        val copy = layer.pixels.copy()
        val selection = doc.selection.coverageOrNull()?.copy()
        val alphaLock = layer.alphaLock
        val threads = STROKE_THREADS
        renderRasterEdit(layer, "Filter: ${params.kind}") {
            Filters.apply(id, copy, params, selection, alphaLock, threads)
        }
    }

    /** All worker patches share the same stale-result and history rules, including patterns and materials. */
    private fun renderRasterEdit(layer: RasterLayer, name: String, render: () -> TilePatch?) {
        val document = doc
        val revision = document.modified
        val pixels = layer.pixels
        val width = doc.width
        val height = doc.height
        val alphaLock = layer.alphaLock
        setFilterBusy(true)
        // Main.immediate can run a very fast worker's completion inside the action that started it.
        viewModelScope.launch(Dispatchers.Main) {
            val patch = try {
                withContext(Dispatchers.Default) { render() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            } finally {
                setFilterBusy(false)
            }
            if (patch == null || patch.after.isEmpty()) return@launch
            // A patch contains before-pixels too: applying it after another edit corrupts undo as well.
            if (doc !== document || doc.modified != revision || doc.width != width || doc.height != height ||
                doc.findNode(layer.id) !== layer || layer.pixels !== pixels || layer.alphaLock != alphaLock ||
                !layer.visible || layer.effectivelyLocked
            ) return@launch
            history.execute(doc, TilePatchCommand(patch, name))
            canvas?.invalidate(layer.id, patch.after.keys)
        }
    }

    private fun setFilterBusy(busy: Boolean) {
        filterBusy = busy
        _state.update {
            it.copy(
                filterBusy = busy,
                canUndo = !busy && !videoExportBusy && history.canUndo,
                canRedo = !busy && !videoExportBusy && history.canRedo,
            )
        }
    }

    // ---- guides ----

    /** Symmetry published to the overlay, null while it is off. */
    private fun symmetryUi(): SymmetryUi? = guides.symmetry.toUi()

    /** View state of a symmetry config; null when the symmetry is off. */
    private fun SymmetryConfig.toUi(): SymmetryUi? =
        if (!on) null else SymmetryUi(type, axes, center.x, center.y, angleDeg, effectivePlanes, crop, locked)

    /** Ruler published to the overlay, null while it is off. */
    private fun rulerUi(): RulerUi? = guides.lines.toUi()

    /** View state of a ruler config; null when the ruler is off. */
    private fun LinesConfig.toUi(): RulerUi? =
        if (!on) null else RulerUi(a.x, a.y, b.x, b.y, perpendicular, magnet, locked)

    /** Ellipse published to the overlay, null while it is off. */
    private fun ellipseUi(): EllipseUi? = guides.ellipse.toUi()

    /** View state of an ellipse config; null when the ellipse is off. */
    private fun EllipseConfig.toUi(): EllipseUi? =
        if (!on) null else EllipseUi(c.x, c.y, rx, rx * ratio, angleDeg, magnet, locked)

    /** Lazy rope published to the bar, null while it is off. */
    private fun lazyUi(): LazyUi? = guides.lazy.toUi()

    /** View state of a lazy rope config; null when the lazy rope is off. */
    private fun LazyConfig.toUi(): LazyUi? = if (!on) null else LazyUi(radius)

    /** Perspective grid published to the overlay, null while it is off. */
    private fun perspectiveUi(): PerspectiveUi? = guides.perspective.toUi()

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
            screenToDoc = 1f / _state.value.canvasTransform.zoom,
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

    override fun setSymmetry(type: SymmetryType?, axes: MirrorAxes) {
        val current = guides.symmetry
        applyGuides(guides.copy(symmetry = current.copy(on = type != null, type = type ?: current.type, axes = axes)))
    }

    override fun setSymmetryPlanes(n: Int) {
        val current = guides.symmetry
        if (current.type == SymmetryType.MIRROR) return
        val clamped = current.copy(planes = n.coerceIn(2, SymmetryConfig.MAX_COPIES))
        applyGuides(guides.copy(symmetry = clamped.copy(planes = clamped.effectivePlanes)))
    }

    override fun setSymmetryLocked(locked: Boolean) =
        applyGuides(guides.copy(symmetry = guides.symmetry.copy(locked = locked)))

    override fun setSymmetryCrop(crop: Boolean) = applyGuides(guides.copy(symmetry = guides.symmetry.copy(crop = crop)))

    override fun moveSymmetryCenter(x: Float, y: Float) {
        if (!guides.symmetry.on) return
        applyGuides(guides.copy(symmetry = guides.symmetry.copy(center = Vec2(clampX(x), clampY(y)))))
    }

    override fun setSymmetryAngle(deg: Float) {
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

    override fun setLazy(on: Boolean) = applyGuides(guides.copy(lazy = guides.lazy.copy(on = on)))

    override fun setLazyRadius(radius: Float) =
        applyGuides(guides.copy(lazy = guides.lazy.copy(radius = radius.coerceIn(0f, MAX_LAZY_RADIUS))))

    override fun setRuler(on: Boolean) {
        var lines = guides.lines
        // A ruler that was never placed starts as a horizontal segment across the canvas (spec G2.1).
        if (on && lines.a == LinesConfig().a && lines.b == LinesConfig().b) {
            lines = LinesConfig.defaultFor(DocRect(0f, 0f, doc.width.toFloat(), doc.height.toFloat()))
        }
        applyGuides(guides.copy(lines = lines.copy(on = on)))
    }

    override fun moveRulerEnd(end: Int, x: Float, y: Float) {
        val lines = guides.lines
        if (!lines.on) return
        val p = Vec2(clampX(x), clampY(y))
        applyGuides(guides.copy(lines = if (end == 0) lines.copy(a = p) else lines.copy(b = p)))
    }

    override fun moveRuler(dx: Float, dy: Float) {
        val lines = guides.lines
        if (!lines.on) return
        val moved = lines.copy(a = Vec2(lines.a.x + dx, lines.a.y + dy), b = Vec2(lines.b.x + dx, lines.b.y + dy))
        applyGuides(guides.copy(lines = moved))
    }

    override fun setRulerPerpendicular(on: Boolean) =
        applyGuides(guides.copy(lines = guides.lines.copy(perpendicular = on)))

    override fun setRulerMagnet(on: Boolean) = applyGuides(guides.copy(lines = guides.lines.copy(magnet = on)))

    override fun setRulerLocked(on: Boolean) = applyGuides(guides.copy(lines = guides.lines.copy(locked = on)))

    override fun setEllipseGuide(on: Boolean) {
        var ellipse = guides.ellipse
        // An ellipse that was never placed starts as a circle in the middle of the canvas (spec G2.2).
        if (on && ellipse.c == EllipseConfig().c && ellipse.rx == EllipseConfig().rx) {
            ellipse = EllipseConfig.defaultFor(DocRect(0f, 0f, doc.width.toFloat(), doc.height.toFloat()))
        }
        applyGuides(guides.copy(ellipse = ellipse.copy(on = on)))
    }

    override fun moveEllipse(dx: Float, dy: Float) {
        val ellipse = guides.ellipse
        if (!ellipse.on) return
        applyGuides(guides.copy(ellipse = ellipse.copy(c = Vec2(ellipse.c.x + dx, ellipse.c.y + dy))))
    }

    override fun setEllipseRadii(rx: Float, ry: Float) {
        val ellipse = guides.ellipse
        if (!ellipse.on) return
        val r = maxOf(rx, 4f)
        // Kept above MIN_RATIO so the minor axis never collapses on the major one (spec G2.2).
        val ratio = (ry / r).coerceAtLeast(EllipseConfig.MIN_RATIO)
        applyGuides(guides.copy(ellipse = ellipse.copy(rx = r, ratio = ratio)))
    }

    override fun setEllipseAngle(deg: Float) {
        if (!guides.ellipse.on) return
        applyGuides(guides.copy(ellipse = guides.ellipse.copy(angleDeg = snapAngle(deg))))
    }

    override fun setEllipseMagnet(on: Boolean) = applyGuides(guides.copy(ellipse = guides.ellipse.copy(magnet = on)))

    override fun setEllipseLocked(on: Boolean) = applyGuides(guides.copy(ellipse = guides.ellipse.copy(locked = on)))

    // ---- perspective ----

    override fun setPerspective(type: PerspectiveType?) {
        if (type == null) {
            applyGuides(guides.copy(perspective = guides.perspective.copy(on = false)))
            return
        }
        // A grid is always placed from the defaults of the canvas (spec G5): the previous points are dropped.
        applyGuides(guides.copy(perspective = PerspectiveConfig.defaults(type, doc.width, doc.height)))
    }

    override fun moveVanishingPoint(index: Int, x: Float, y: Float) {
        val cfg = guides.perspective
        if (!cfg.on || index !in cfg.vp.indices) return
        // Vanishing points are not clamped: they may be dragged outside the canvas.
        val vp = cfg.vp.toMutableList()
        vp[index] = Vec2(x, y)
        applyGuides(guides.copy(perspective = cfg.copy(vp = vp)))
    }

    override fun setPerspectiveSnap(on: Boolean) =
        applyGuides(guides.copy(perspective = guides.perspective.copy(snap = on)))

    override fun setPerspectiveVisible(on: Boolean) =
        applyGuides(guides.copy(perspective = guides.perspective.copy(visible = on)))

    override fun setPerspectiveLocked(on: Boolean) =
        applyGuides(guides.copy(perspective = guides.perspective.copy(locked = on)))

    // ---- options ----

    override fun openHome() {
        if (videoExportBusy) return
        // A running recording is finalized into the document before the project is written.
        if (_state.value.video?.recordingAudio == true) stopAudioRecording()
        // Leaving the studio restores the editing frame before the project is written.
        leaveVideoPreview()
        _state.update { it.copy(videoPanelOpen = false) }
        viewModelScope.launch {
            transitionLock.withLock {
                if (flushBeforeTransition()) {
                    save(refreshList = true, autoSync = true)
                    if (flushBeforeTransition()) homeRequest.value = true
                }
            }
        }
    }

    /** Wait for every queued write and keep the current document open on failure. */
    private suspend fun flushBeforeTransition(): Boolean {
        if (_state.value.video?.recordingAudio == true) stopAudioRecording()
        if (stroke != null || filterBusy) {
            saveError.value = uiString(R.string.save_project_busy)
            return false
        }
        commitDocumentEdits()
        while (true) {
            if (dirtySinceSave) save(refreshList = false)
            val pending = saveJob
            pending?.join()
            if (pending !== saveJob) continue
            if (!lastSaveSucceeded) return false
            if (stroke != null || filterBusy) {
                saveError.value = uiString(R.string.save_project_busy)
                return false
            }
            if (!dirtySinceSave && savedRevision == editRevision) return true
        }
    }

    override fun save() {
        // The app is going to the background: finalize a running microphone recording now (no background capture).
        if (_state.value.video?.recordingAudio == true) stopAudioRecording()
        commitDocumentEdits()
        save(refreshList = true, autoSync = true)
    }

    /** Commits the interactive tools so their pixels are part of the document before it is written. */
    private fun commitDocumentEdits() {
        publishDrying()
        commitPendingOpacity()
        adjustSession?.let { commitAdjust(it.first) }
        if (_state.value.animation?.playing == true) stopAnimationPlayback()
        // Saving keeps the preview frame the user is looking at as the editing frame.
        if (videoPreviewActive || _state.value.video?.playing == true) commitVideoPreviewFrame()
        finishShape(commit = true)
        finishTransform(apply = true)
        finishGradient(apply = true)
        finishLiquify(commit = true)
    }

    /**
     * Writes the document in the background if it changed. [refreshList] also reloads the project list
     * (thumbnails), which autosave skips: the list is only visible on Home.
     *
     * Pixels of the tiles that changed since the last successful save are copied here, on the main thread,
     * and the writer reuses the stored files of every untouched grid (debt 10). [withThumbnail] = false keeps
     * the previous `thumb.png` during autosave; a project without one still gets it rendered.
     */
    private fun save(refreshList: Boolean, withThumbnail: Boolean = true, autoSync: Boolean = false) {
        // A running MediaRecorder owns a file under audio/; moving the project tree now would break it.
        if (_state.value.video?.recordingAudio == true) return
        autosaveJob?.cancel()
        autosaveJob = null
        commitPendingOpacity()
        // A frame group removed by undo leaves the metadata behind until redo; a save commits that removal.
        // The selected drawing track keeps its own editing frame when the document is in video mode.
        if (doc.animation != null) normalizeEditingAnimation(clearOrphaned = true)
        // Keep clips of a frame that an undo can still restore; the loader prunes them after a reload.
        doc.video = doc.video?.let { Video.normalize(it, doc, clearOrphaned = false) }
        if (!dirtySinceSave) {
            // Autosave may already have written the latest state; Home still needs fresh thumbnails. An explicit
            // save still backs the project up: the usual case is that autosave emptied the dirty flag first.
            if (withThumbnail && thumbStale) {
                updateThumbnailOnly(refreshList, autoSync)
            } else {
                if (refreshList) refreshProjects()
                if (autoSync) scheduleDriveAutoSync()
            }
            return
        }
        dirtySinceSave = false
        val docRef = doc
        val revision = editRevision
        val (snapshot, delta, versions) = try {
            prepareDocumentSave(docRef, saveTracker, onDisk = docOnDisk, savePending = saveJob?.isActive == true)
        } catch (error: Exception) {
            dirtySinceSave = true
            lastSaveSucceeded = false
            saveError.value = uiString(R.string.save_project_failed)
            return
        }
        val dir = store.dirFor(docRef.id)
        val thumbNeeded = withThumbnail || !ProjectIO.thumbnailFile(dir).isFile
        val previous = saveJob
        saveJob = viewModelScope.launch {
            previous?.join()
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    ioLock.withLock {
                        if (delta != null) {
                            ProjectIO.saveDelta(
                                snapshot,
                                dir,
                                delta,
                                thumbnail = if (thumbNeeded) { written -> renderThumbnailPng(written) } else null,
                            )
                        } else {
                            val thumbnail = if (thumbNeeded) {
                                renderThumbnailPng(snapshot)
                            } else {
                                ProjectIO.thumbnailFile(dir).takeIf { it.isFile }?.readBytes()
                            }
                            ProjectIO.save(snapshot, dir, thumbnail)
                        }
                    }
                }
            }.isSuccess
            lastSaveSucceeded = ok
            if (ok && autoSync) scheduleDriveAutoSync(docRef.id, snapshot.name)
            // A completed write of the previous project must not replace the new project's tracker.
            if (doc !== docRef) {
                if (ok && refreshList) refreshProjects()
                return@launch
            }
            if (ok) {
                // Only now are the collected tiles known to be on disk; a failure keeps them dirty.
                if (delta != null) saveTracker.commit(delta) else saveTracker.commitVersions(versions!!)
                savedRevision = revision
                dirtySinceSave = savedRevision != editRevision
                docOnDisk = true
                thumbStale = !thumbNeeded
                if (refreshList) refreshProjects()
            } else {
                dirtySinceSave = true
                saveError.value = uiString(R.string.save_project_failed)
            }
        }
    }

    /** Refreshes `thumb.png` of a project whose tiles are already saved (an autosave kept the old preview). */
    private fun updateThumbnailOnly(refreshList: Boolean, autoSync: Boolean = false) {
        val docRef = doc
        val dir = store.dirFor(docRef.id)
        val previous = saveJob
        saveJob = viewModelScope.launch {
            previous?.join()
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    ioLock.withLock { ProjectIO.updateThumbnail(dir, ::renderThumbnailPng) }
                }
            }.isSuccess
            lastSaveSucceeded = ok
            if (!ok) saveError.value = uiString(R.string.save_project_failed)
            if (ok && doc === docRef) thumbStale = false
            if (refreshList) refreshProjects()
            if (ok && autoSync) scheduleDriveAutoSync(docRef.id, docRef.name)
        }
    }

    /**
     * Marks the document changed and (re)starts the autosave timer: the project is written
     * [AUTOSAVE_DELAY_MS] after the last change, so a killed process loses at most that much work.
     */
    private fun markDirty() {
        // Project recency in the gallery comes from the manifest: strokes are pushed to history without
        // going through Command.apply, so they have to stamp the document here.
        doc.modified = maxOf(System.currentTimeMillis(), doc.modified + 1)
        editRevision++
        dirtySinceSave = true
        autosaveJob?.cancel()
        autosaveJob = viewModelScope.launch {
            delay(AUTOSAVE_DELAY_MS)
            // A stroke, a transform session or a gradient preview may already have touched layer tiles and
            // hold pixels outside history: save only once all of them are done.
            while (stroke != null || transformSession != null || gradientLayerId != null ||
                liquify?.session?.touched?.isNotEmpty() == true
            ) delay(AUTOSAVE_DELAY_MS)
            autosaveJob = null
            save(refreshList = false, withThumbnail = false)
        }
    }

    override fun exportImage() {
        // The dialog picks the format, the JPG quality and the transparent background (spec T10).
        exportOptions.value = pendingExport ?: ExportOptions()
    }

    override fun shareImage() {
        // A shape, transform, gradient or liquify in progress is part of the drawing the user sees.
        commitDocumentEdits()
        shareRequest.value = true
    }

    override fun exportPsd() {
        publishDrying()
        psdRequest.value = true
    }

    /** PSD bytes of the open document; called by the activity after the user picked a destination. */
    suspend fun encodePsd(): ByteArray = withContext(Dispatchers.Default) {
        val out = ByteArrayOutputStream()
        PsdIO.write(doc, out)
        out.toByteArray()
    }

    /**
     * Imports a PSD as a new project (raster layers, names, opacity and blend modes) and returns its id.
     * The caller opens the returned project.
     */
    suspend fun importPsd(fileName: String, bytes: ByteArray): String = withContext(Dispatchers.IO) {
        val imported = PsdIO.read(java.io.ByteArrayInputStream(bytes))
        imported.name = fileName.substringBeforeLast('.').ifBlank { uiString(R.string.imported_psd_name) }
        val dir = store.dirFor(imported.id)
        ioLock.withLock { ProjectIO.save(imported, dir, null) }
        refreshProjects()
        imported.id
    }

    override fun startExport(options: ExportOptions) {
        publishDrying()
        pendingExport = options
        exportOptions.value = null
        exportRequest.value = true
    }

    override fun dismissExport() {
        exportOptions.value = null
    }

    /** Encodes the flattened image; used by the activity after the user picked a destination. */
    suspend fun encodeComposite(format: Bitmap.CompressFormat, quality: Int, transparent: Boolean): ByteArray =
        doc.encodeBitmap(format, quality, transparent)

    /** CMYK TIFF for the M4 export option (8-bit, uncompressed, paper composited). */
    suspend fun encodeCmyk(): ByteArray = withContext(Dispatchers.Default) {
        TiffCmyk.encode(Compositor.flatten(doc, includePaper = true), doc.width, doc.height)
    }

    val documentName: String get() = doc.name

    // ---- liquify ----

    private fun liquifyDown(x: Float, y: Float) {
        val layer = doc.activeRaster ?: return
        if (layer is FilterLayer || !layer.visible || layer.effectivelyLocked) return
        val s = _state.value
        val existing = liquify
        val draft = if (existing != null && existing.layer === layer) existing else {
            finishLiquify(commit = true)
            LiquifyDraft(layer, LiquifySession(layer.pixels, s.liquifySize, s.liquifyStrength))
        }
        liquify = draft
        draft.session.begin(clampX(x), clampY(y))
    }

    private fun liquifyMove(x: Float, y: Float) {
        val (layer, session) = liquify ?: return
        if (doc.activeRaster !== layer) return
        session.move(clampX(x), clampY(y))
        val keys = session.takeDirty()
        if (keys.isNotEmpty()) canvas?.invalidate(layer.id, keys)
    }

    /**
     * Live filter layer (M3): added above the active root layer and filters the composite of every sibling
     * below it. Its pixels are a cache recomputed after each change; the node properties (visibility, opacity,
     * blend) stay editable and undoable, while the cache itself is derived state.
     */
    override fun addFilterLayer(params: FilterParams) {
        finishShape(commit = true)
        finishTransform(apply = true)
        finishGradient(apply = true)
        commitPendingOpacity()
        val layer = FilterLayer(
            newNodeId(),
            "Filter: ${params.kind}",
            params,
            TileGrid(doc.width, doc.height),
        )
        history.execute(doc, AddLayer(layer))
        refreshFilterLayers()
        canvas?.invalidate(null, null)
    }

    /** Recomputes the cache of every visible root filter layer, bottom-to-top. */
    private fun refreshFilterLayers() {
        val filters = doc.root.children.filterIsInstance<FilterLayer>()
        if (filters.isEmpty()) return
        for (filter in filters) {
            if (!filter.visible) continue
            val index = doc.root.indexOf(filter)
            if (index <= 0) {
                filter.pixels.clear()
                canvas?.invalidate(filter.id, null)
                continue
            }
            val below = doc.root.children.subList(0, index)
            Compositor.flattenInto(doc, below, includePaper = true, dst = filter.pixels)
            Filters.applyToGrid(filter.pixels, filter.params, threads = STROKE_THREADS)
            canvas?.invalidate(filter.id, null)
        }
    }

    override fun setLiquifySize(size: Float) {
        val v = size.coerceIn(8f, 800f)
        liquify?.session?.size = v
        _state.update { it.copy(liquifySize = v) }
    }

    override fun setLiquifyStrength(strength: Float) {
        val v = strength.coerceIn(0f, 1f)
        liquify?.session?.strength = v
        _state.update { it.copy(liquifyStrength = v) }
    }

    override fun finishLiquify(commit: Boolean) {
        val (layer, session) = liquify ?: return
        liquify = null
        if (doc.findNode(layer.id) !== layer) return
        val keys = session.touched
        if (keys.isEmpty()) return
        if (!commit) {
            for ((key, tile) in session.beforeTiles) layer.pixels.put(key, tile?.copy())
            canvas?.invalidate(layer.id, keys)
            return
        }
        val after = LinkedHashMap<TileKey, Tile?>(keys.size)
        for (key in keys) after[key] = layer.pixels.get(key)?.copy()
        val before = LinkedHashMap<TileKey, Tile?>(keys.size)
        for ((key, tile) in session.beforeTiles) before[key] = tile?.copy()
        history.push(TilePatchCommand(TilePatch(layer.id, before, after), "Liquify"))
        canvas?.invalidate(layer.id, keys)
    }

    /**
     * Text tool (M3): rasterizes [text] at [sizePx] with the current colour and stamps it at the centre of the
     * canvas, clipped by the selection, as one undo step. The Transform tool moves it afterwards.
     */
    override fun stampText(text: String, sizePx: Float) {
        if (rejectVectorRasterEdit()) return
        finishShape(commit = true)
        finishTransform(apply = true)
        finishGradient(apply = true)
        commitPendingOpacity()
        val layer = doc.activeRaster ?: return
        if (!layer.visible || layer.effectivelyLocked) return
        val stamp = renderTextStamp(text, sizePx, _state.value.color) ?: return
        val ox = (doc.width - stamp.width) / 2
        val oy = (doc.height - stamp.height) / 2
        val keys = layer.pixels.keysInRect(ox, oy, ox + stamp.width, oy + stamp.height)
        if (keys.isEmpty()) return
        val before = snapshotTiles(layer.pixels, keys)
        val sel = doc.selection.coverageOrNull()
        val px = FloatArray(4)
        for (y in 0 until stamp.height) {
            val dy = oy + y
            if (dy !in 0 until doc.height) continue
            for (x in 0 until stamp.width) {
                val dx = ox + x
                if (dx !in 0 until doc.width) continue
                stamp.getPixel(x, y, px)
                if (px[3] <= 0f) continue
                val k = if (sel != null) sel.value(dx, dy) else 1f
                if (k <= 0f) continue
                layer.pixels.setPixel(dx, dy, px[0] * k, px[1] * k, px[2] * k, px[3] * k)
            }
        }
        val after = snapshotTiles(layer.pixels, keys)
        history.push(TilePatchCommand(TilePatch(layer.id, before, after), "Text"))
        canvas?.invalidate(layer.id, keys)
    }

    override fun fitView() {
        canvas?.fitToScreen()
    }

    // ---- canvas operations (M3) ----

    override fun cropCanvas(rect: RectUi) {
        val r = clampCrop(doc, IntRect(
            rect.left.roundToInt(),
            rect.top.roundToInt(),
            rect.right.roundToInt(),
            rect.bottom.roundToInt(),
        )) ?: return
        applyCanvasOp(CanvasOp.Crop(r), "Crop")
    }

    override fun resizeCanvas(width: Int, height: Int, scaleContent: Boolean, anchorX: Float, anchorY: Float) {
        val w = width.coerceIn(1, 16384)
        val h = height.coerceIn(1, 16384)
        if (w == doc.width && h == doc.height && !scaleContent) return
        applyCanvasOp(CanvasOp.CanvasSize(w, h, scaleContent, anchorX, anchorY), "Canvas size")
    }

    override fun straightenCanvas(angleDeg: Float) {
        val a = angleDeg.coerceIn(-45f, 45f)
        if (abs(a) < 0.01f) return
        applyCanvasOp(CanvasOp.Straighten(a), "Straighten")
    }

    private fun applyCanvasOp(op: CanvasOp, name: String) {
        finishShape(commit = true)
        finishTransform(apply = true)
        finishGradient(apply = true)
        finishLiquify(commit = true)
        commitPendingOpacity()
        try {
            val cmd = canvasCommand(doc, op, name)
            history.execute(doc, cmd)
        } catch (_: VectorOperationException) {
            saveError.value = uiString(R.string.vector_operation_unsupported)
            return
        }
        lastCanvasWidth = doc.width
        lastCanvasHeight = doc.height
        canvas?.setDocument(doc)
        _state.update { it.copy(canvasWidth = doc.width, canvasHeight = doc.height) }
        refreshLayers()
        refreshSelection()
    }

    /** The GL renderer allocated its tiles for [lastCanvasWidth] x [lastCanvasHeight]; reset after an undo. */
    private fun syncCanvasSize() {
        if (lastCanvasWidth != doc.width || lastCanvasHeight != doc.height) {
            lastCanvasWidth = doc.width
            lastCanvasHeight = doc.height
            canvas?.setDocument(doc)
            _state.update { it.copy(canvasWidth = doc.width, canvasHeight = doc.height) }
        }
    }

    override fun openEditingTools() {}
    override fun openOptions() {}

    override fun openSettings() = _state.update { it.copy(settingsOpen = true) }

    override fun closeSettings() = _state.update { it.copy(settingsOpen = false) }

    // ---- timelapse (M3) ----

    override fun setManuscriptGuides(on: Boolean) = _state.update { it.copy(manuscriptGuides = on) }
    override fun setRadialGuides(on: Boolean) = _state.update { it.copy(radialGuides = on) }
    override fun setArrayGuides(on: Boolean) = _state.update { it.copy(arrayGuides = on) }

    override fun setTimelapseEnabled(enabled: Boolean) {
        prefs?.timelapseEnabled = enabled
        _state.update { it.copy(timelapseEnabled = enabled) }
        if (enabled) scheduleTimelapse(force = true)
    }

    // ---- Google Drive (M4) ----

    override fun openDrivePanel() {
        val hasProject = docOnDisk || doc.width > 1 || doc.height > 1
        _driveState.update { it.copy(open = true, canSyncCurrent = hasProject) }
        if (_driveState.value.account != null) refreshDriveBackups(showMessage = false)
    }

    override fun closeDrivePanel() = _driveState.update { it.copy(open = false) }

    override fun driveConnect() = driveOperation {
        val repo = drive ?: throw DriveException(0, uiString(R.string.drive_unavailable))
        val account = repo.connect()
        _driveState.update { it.copy(account = account.toUi(), lastSyncMs = repo.lastSyncMs) }
        val backups = repo.listBackups()
        _driveState.update {
            it.copy(backups = backups.map { backup -> backup.toUi() }, loaded = true, lastSyncMs = repo.lastSyncMs)
        }
        uiString(R.string.drive_connected)
    }

    override fun driveDisconnect() = driveOperation {
        val repo = drive ?: throw DriveException(0, uiString(R.string.drive_unavailable))
        autoSyncJob?.cancel()
        autoSyncJob = null
        pendingAutoSync.clear()
        repo.disconnect()
        _driveState.update {
            it.copy(account = null, backups = emptyList(), loaded = false, lastSyncMs = 0L)
        }
        uiString(R.string.drive_signed_out)
    }

    override fun driveSetAutoSync(on: Boolean) {
        driveSettings.autoSync = on
        _driveState.update { it.copy(autoSync = on) }
        if (on) drive?.let(::startPendingAutoSync)
    }

    override fun driveSyncCurrent() = driveOperation {
        val repo = drive ?: throw DriveException(0, uiString(R.string.drive_unavailable))
        if (_state.value.video?.recordingAudio == true) stopAudioRecording()
        commitDocumentEdits()
        val target = doc
        save(refreshList = true)
        saveJob?.join()
        if (doc !== target || dirtySinceSave || !docOnDisk) throw DriveException(0, "The project could not be saved before backup")
        val backup = repo.backup(target.id, target.name, store.dirFor(target.id))
        _driveState.update { it.copy(lastSyncMs = repo.lastSyncMs) }
        upsertDriveBackup(backup.toUi())
        uiString(R.string.drive_backed_up, backup.name)
    }

    override fun driveSyncAll() = driveOperation {
        val repo = drive ?: throw DriveException(0, uiString(R.string.drive_unavailable))
        if (_state.value.video?.recordingAudio == true) stopAudioRecording()
        commitDocumentEdits()
        val target = doc
        save(refreshList = true)
        saveJob?.join()
        if (doc !== target || dirtySinceSave || !docOnDisk) throw DriveException(0, "The project could not be saved before backup")
        val projects = withContext(Dispatchers.IO) { ioLock.withLock { store.list() } }
        if (projects.isEmpty()) return@driveOperation uiString(R.string.drive_no_projects)
        projects.forEachIndexed { index, project ->
            _driveState.update {
                it.copy(
                    busy = true,
                    message = uiString(R.string.drive_backing_up, index + 1, projects.size),
                    error = false,
                )
            }
            repo.backup(project.id, project.name, store.dirFor(project.id))
        }
        val backups = repo.listBackups()
        _driveState.update {
            it.copy(
                backups = backups.map { backup -> backup.toUi() },
                loaded = true,
                lastSyncMs = repo.lastSyncMs,
            )
        }
        uiQuantity(R.plurals.drive_backed_up_all, projects.size)
    }

    override fun driveSaveDrawing() = driveOperation {
        val repo = drive ?: throw DriveException(0, uiString(R.string.drive_unavailable))
        if (_driveState.value.account == null) throw DriveException(0, uiString(R.string.drive_not_connected))
        val drawing = doc
        val png = drawing.encodeBitmap(Bitmap.CompressFormat.PNG, 100, transparent = false)
        val stamp = SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.ROOT).format(Date())
        val name = driveFileName(drawing.name) + " " + stamp + ".png"
        val file = repo.uploadDrawing(name, "image/png", png)
        _driveState.update { it.copy(lastSyncMs = repo.lastSyncMs) }
        uiString(R.string.drive_drawing_saved, file.name)
    }

    override fun driveRefreshBackups() = refreshDriveBackups(showMessage = true)

    override fun driveRestore(id: String) = driveOperation {
        val repo = drive ?: throw DriveException(0, uiString(R.string.drive_unavailable))
        val archive = java.io.File.createTempFile(
            "boundless-drive-",
            ".pnt",
            getApplication<Application>().cacheDir,
        )
        try {
            repo.download(id, archive)
            withContext(Dispatchers.IO) {
                ioLock.withLock {
                    archive.inputStream().use { input ->
                        store.importArchive(input) { name -> uiString(R.string.drive_restored_name, name) }
                    }
                }
            }
            refreshProjects()
            uiString(R.string.drive_restored)
        } finally {
            archive.delete()
        }
    }

    private fun refreshDriveBackups(showMessage: Boolean) {
        driveOperation(showSuccess = showMessage) {
            val repo = drive ?: throw DriveException(0, uiString(R.string.drive_unavailable))
            val backups = repo.listBackups()
            _driveState.update {
                it.copy(backups = backups.map { backup -> backup.toUi() }, loaded = true)
            }
            uiQuantity(R.plurals.drive_backups_loaded, backups.size)
        }
    }

    private fun upsertDriveBackup(backup: app.painter.ui.drive.DriveBackupUi) {
        _driveState.update {
            it.copy(
                backups = (it.backups.filterNot { row -> row.id == backup.id } + backup)
                    .sortedByDescending { row -> row.modifiedMs },
                loaded = true,
            )
        }
    }

    /**
     * Backs the open project up after an explicit save when an account is linked and auto-sync is on.
     * It is called at the end of a successful write, so the upload reads the archive of the saved state;
     * autosave and project switches do not trigger it, which keeps Drive traffic to deliberate saves.
     */
    private fun scheduleDriveAutoSync(id: String = doc.id, name: String = doc.name) {
        val repo = drive ?: return
        if (!driveSettings.autoSync || _driveState.value.account == null) return
        pendingAutoSync[id] = name
        startPendingAutoSync(repo)
    }

    private fun startPendingAutoSync(repo: DriveRepository) {
        if (autoSyncJob?.isActive == true || _driveState.value.busy || pendingAutoSync.isEmpty()) return
        autoSyncJob = viewModelScope.launch {
            while (pendingAutoSync.isNotEmpty() && driveSettings.autoSync && _driveState.value.account != null) {
                val (id, name) = pendingAutoSync.entries.first().let { it.key to it.value }
                pendingAutoSync.remove(id)
                _driveState.update { it.copy(busy = true, error = false) }
                try {
                    saveJob?.join()
                    if (doc.id == id && (dirtySinceSave || !docOnDisk)) {
                        throw DriveException(0, "The project could not be saved before backup")
                    }
                    val backup = repo.backup(id, name, store.dirFor(id))
                    _driveState.update { it.copy(busy = false, lastSyncMs = repo.lastSyncMs, error = false) }
                    upsertDriveBackup(backup.toUi())
                } catch (e: CancellationException) {
                    pendingAutoSync.putIfAbsent(id, name)
                    _driveState.update { it.copy(busy = false) }
                    throw e
                } catch (error: Exception) {
                    pendingAutoSync.putIfAbsent(id, name)
                    _driveState.update { it.copy(busy = false, message = driveErrorText(error), error = true) }
                    break
                }
            }
        }
    }

    /** Runs a Drive operation with the busy flag; token prompts happen on the main thread before network I/O. */
    private fun driveOperation(showSuccess: Boolean = true, block: suspend () -> String) {
        if (_driveState.value.busy) return
        viewModelScope.launch {
            _driveState.update { it.copy(busy = true, message = null, error = false) }
            runCatching { block() }
                .onSuccess { message ->
                    _driveState.update {
                        it.copy(
                            busy = false,
                            message = if (showSuccess) message else null,
                            error = false,
                        )
                    }
                }
                .onFailure { error ->
                    _driveState.update {
                        it.copy(busy = false, message = driveErrorText(error), error = true)
                    }
                }
            drive?.let(::startPendingAutoSync)
        }
    }

    private fun driveErrorText(error: Throwable): String = when {
        error is DriveAuthCancelledException -> uiString(R.string.drive_cancelled)
        error is DriveException && error.code == 401 -> uiString(R.string.drive_reauth)
        else -> uiString(R.string.drive_failed, error.message ?: error.javaClass.simpleName)
    }

    private fun uiString(resId: Int, vararg args: Any): String =
        getApplication<Application>().getString(resId, *args)

    private fun uiQuantity(resId: Int, quantity: Int): String =
        getApplication<Application>().resources.getQuantityString(resId, quantity, quantity)

    /** Keeps a drawing name safe for a Drive file; the timestamp already makes it unique. */
    private fun driveFileName(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|]"""), "-").trim().ifBlank { uiString(R.string.drawing_default_name) }

    /** Records a frame after a change, at most twice a second; a newer change replaces a pending capture. */
    private fun scheduleTimelapse(force: Boolean = false) {
        if (!_state.value.timelapseEnabled) return
        val now = SystemClock.elapsedRealtime()
        val wait = if (force) 0L else (TIMELAPSE_MIN_INTERVAL_MS - (now - lastTimelapseFrameAt)).coerceAtLeast(0L)
        timelapseJob?.cancel()
        timelapseJob = viewModelScope.launch {
            if (wait > 0) delay(wait)
            val store = timelapseStore ?: return@launch
            // Copy on the main thread, encode off it: the document must not change under the encoder.
            val snapshot = snapshotDocument(doc, pixels = true)
            lastTimelapseFrameAt = SystemClock.elapsedRealtime()
            val count = withContext(Dispatchers.IO) { ioLock.withLock { store.capture(snapshot) } }
            _state.update { it.copy(timelapseFrames = count) }
        }
    }

    override suspend fun encodeTimelapse(durationSec: Int, maxSide: Int): ByteArray? {
        val store = timelapseStore ?: return null
        val frames = withContext(Dispatchers.IO) { store.frames() }
        if (frames.isEmpty()) return null
        val out = java.io.File(getApplication<Application>().cacheDir, "timelapse-${doc.id}.mp4")
        return withContext(Dispatchers.IO) {
            runCatching {
                TimelapseEncoder.encode(frames, out, maxSide.coerceIn(480, 3840), durationSec)
                out.readBytes()
            }.onFailure {
                android.util.Log.e("PainterTimelapse", "encode failed", it)
            }.getOrNull()
        }
    }

    // ---- helpers ----

    private fun exec(cmd: Command) {
        finishShape(commit = true)
        finishTransform(apply = true)
        finishGradient(apply = true)
        finishLiquify(commit = true)
        commitPendingOpacity()
        history.execute(doc, cmd)
        canvas?.invalidate(null, null)
    }

    private fun props(
        id: String,
        newName: String? = null,
        visible: Boolean? = null,
        blendMode: BlendMode? = null,
        clipped: Boolean? = null,
        alphaLock: Boolean? = null,
    ) = exec(SetNodeProps(id, newName, visible, null, blendMode, clipped, alphaLock))

    private fun currentParams(): BrushParams =
        when (_state.value.mode) {
            BrushModeUi.ERASE -> eraseParams
            BrushModeUi.BLEND -> blendParams
            BrushModeUi.PAINT -> paintParams
        }

    private fun updateParams(f: (BrushParams) -> BrushParams) {
        when (_state.value.mode) {
            BrushModeUi.ERASE -> eraseParams = f(eraseParams)
            BrushModeUi.BLEND -> blendParams = f(blendParams)
            BrushModeUi.PAINT -> paintParams = f(paintParams)
        }
        syncBrushState()
    }

    private fun syncBrushState() {
        val p = currentParams()
        _state.update {
            it.copy(
                brushSize = p.size,
                brushSizeMax = p.sizeMax,
                opacity = p.opacity,
                flow = p.flow,
                hardness = p.hardness,
                currentBrushId = currentBrush?.id,
            )
        }
    }

    // ---- persisted tool settings ----

    // ---- stylus input: the calibration of every device and the stylus settings (spec/tools/m2-brush.md §4.3) ----
    /** Loads the per-device stylus calibration and the stylus settings saved by [saveInputSettings] at start-up. */
    private fun restoreInputSettings() {
        val s = input ?: return
        val stored = s.load()
        calibrations.putAll(stored.devices)
        _stylusSettings.value = stored.stylus
        _state.update { it.copy(stylusSettings = stored.stylus) }
        // The stored curve preset is the source of truth for the pressure curve of every device (§4.3).
        stored.stylus.applyTo(calibrations.values)
        panelDevice = stored.devices.keys.firstOrNull()
        publishCalibration()
    }

    /**
     * Replaces the stylus settings (spec/tools/m2-brush.md §4.3): the pen buttons, the finger rule and the palm
     * mode reach the router at once, the curve preset is written into the calibration of every known device and
     * the result is saved for the next session. Called by the stylus settings panel.
     */
    override fun setStylusSettings(settings: StylusSettings) {
        _stylusSettings.value = settings
        _state.update { it.copy(stylusSettings = settings) }
        settings.applyTo(calibrations.values)
        canvas?.stylusSettings = settings
        saveInputSettings()
    }

    /**
     * Device whose calibration the stylus panel reports: the last pen that drew or was calibrated. Null until
     * the first pen stroke, when the panel shows the defaults.
     */
    private var panelDevice: String? = null

    /**
     * Fixes the pressure range the calibration wizard found (spec/tools/m2-brush.md §4.3) and saves it: auto
     * off, so the range holds until [resetCalibration]. A null [descriptor] means the pad could not read an
     * `InputDevice`; the range then goes to every known pen, which is all that is left to identify it by.
     */
    override fun applyCalibration(descriptor: String?, min: Float, max: Float) {
        if (descriptor == null && calibrations.isEmpty()) calibrationFor(CanvasInputListener.DEVICE_DEFAULT)
        val targets: Collection<InputCalibration> =
            if (descriptor == null) calibrations.values else listOf(calibrationFor(descriptor))
        targets.forEach { it.setManual(min, max) }
        panelDevice = descriptor ?: panelDevice ?: calibrations.keys.firstOrNull()
        publishCalibration()
        saveInputSettings()
    }

    /** "Reset to auto" (spec §4.3): every known pen back to the full automatic range, then saved. */
    override fun resetCalibration() {
        calibrations.values.forEach { it.resetToAuto() }
        publishCalibration()
        saveInputSettings()
    }

    /** Publishes the calibration of [panelDevice] to the stylus panel; the defaults while no pen is known. */
    private fun publishCalibration() {
        val device = panelDevice?.let { calibrations[it] }
        val ui = if (device == null) {
            CalibrationUi()
        } else {
            CalibrationUi(device.auto, device.minPressure, device.maxPressure)
        }
        _state.update { it.copy(calibration = ui) }
    }

    /** Calibration of input device [descriptor]; a device seen for the first time starts from the defaults. */
    private fun calibrationFor(descriptor: String): InputCalibration =
        calibrations.getOrPut(descriptor) { InputCalibration() }

    /** Writes the calibration of the device that drew the finished stylus stroke (spec §4.4), off the main thread. */
    private fun saveInputSettingsAfterStroke() {
        if (strokeDevice == null) return
        strokeDevice = null
        saveInputSettings()
    }

    /** Writes the calibrations and the stylus settings of the session to `input.json` (spec §4.4). */
    private fun saveInputSettings() {
        val settings = input ?: return
        val stored = InputSettings.Stored(calibrations.toMap(), _stylusSettings.value)
        viewModelScope.launch(Dispatchers.IO) { ioLock.withLock { settings.save(stored) } }
    }

    /** Restores the color, the palette and the material settings; the per-mode brushes follow in [loadBrushes]. */
    private fun restoreToolPrefs() {
        val p = prefs ?: return
        val savedPalette = p.palette
        _state.update {
            it.copy(
                color = p.color,
                palette = savedPalette.ifEmpty { it.palette },
                materialSpec = p.materialSpec,
                materialMode = p.materialMode,
                materialFavourites = p.materialFavourites,
                materialRecent = p.materialRecent,
            )
        }
    }

    /** Re-reads the material settings, so the dialog opens on the values the last session confirmed. */
    private fun restoreMaterialPrefs() {
        val p = prefs ?: return
        _state.update {
            it.copy(
                materialSpec = p.materialSpec,
                materialMode = p.materialMode,
                materialFavourites = p.materialFavourites,
                materialRecent = p.materialRecent,
            )
        }
    }

    /**
     * Stores the confirmed material settings and moves its kind to the front of the recent list. Values are
     * clamped first, so a spec assembled by an out-of-range caller cannot leave the tools their limits.
     */
    private fun rememberMaterial(spec: MaterialSpec, mode: MaterialMode) {
        val clamped = MaterialPrefsCodec.clamp(spec)
        val recent = MaterialPrefsCodec.addRecent(_state.value.materialRecent, clamped.kind)
        _state.update {
            it.copy(materialSpec = clamped, materialMode = mode, materialRecent = recent)
        }
        prefs?.let {
            it.materialSpec = clamped
            it.materialMode = mode
            it.materialRecent = recent
        }
    }

    /**
     * Applies the saved preset and the size/opacity the user set to every brush mode. A preset id the
     * catalog no longer has (the brush set changed between releases) is dropped silently, so the mode keeps
     * the default preset it was seeded with.
     */
    private fun restoreBrushPrefs() {
        val p = prefs ?: return
        p.brushId(BrushModeUi.PAINT)?.let { id -> brushes.find(id)?.let { paintBrush = it; paintParams = it.params } }
        p.brushId(BrushModeUi.ERASE)?.let { id -> brushes.find(id)?.let { eraseBrush = it; eraseParams = it.params } }
        paintParams = paintParams.withSaved(p.brushSize(BrushModeUi.PAINT), p.brushOpacity(BrushModeUi.PAINT))
        eraseParams = eraseParams.withSaved(p.brushSize(BrushModeUi.ERASE), p.brushOpacity(BrushModeUi.ERASE))
        blendParams = blendParams.withSaved(p.brushSize(BrushModeUi.BLEND), p.brushOpacity(BrushModeUi.BLEND))
    }

    /** Writes the preset, size and opacity of the current mode to [prefs]. */
    private fun saveBrushPrefs() {
        val p = prefs ?: return
        val params = currentParams()
        p.saveBrush(_state.value.mode, currentBrush?.id, params.size, params.opacity)
    }

    /** [BrushParams] with the user's saved size/opacity applied on top of the preset, clamped to its limits. */
    private fun BrushParams.withSaved(savedSize: Float?, savedOpacity: Float?): BrushParams = copy(
        size = (savedSize ?: size).coerceIn(sizeMin, sizeMax),
        opacity = (savedOpacity ?: opacity).coerceIn(0f, 1f),
    )

    private var hudJob: Job? = null

    private fun showHud(hud: HudUi) {
        _state.update { it.copy(hud = hud) }
        hudJob?.cancel()
        hudJob = viewModelScope.launch {
            delay(900)
            _state.update { it.copy(hud = null) }
        }
    }

    private fun rememberColor(c: Rgba) = _state.update { s ->
        s.copy(recentColors = (listOf(c) + s.recentColors.filter { it != c }).take(10))
    }

    private val thumbCache = HashMap<String, Pair<Long, ImageBitmap?>>()

    /** Publishes the selection presence and bounds from the document mask. */
    private fun refreshSelection() {
        val coverage = doc.selection.coverageOrNull()
        publishSelectionContour(coverage)
        val b = coverage?.bounds()
        _state.update {
            it.copy(
                hasSelection = coverage != null,
                selectionBounds = b?.let { r -> RectUi(r.x0.toFloat(), r.y0.toFloat(), r.x1.toFloat(), r.y1.toFloat()) },
            )
        }
    }

    /**
     * Publishes the marching-ants outline of [coverage] (iso-0.5 contour segments per mask tile, document
     * pixels) so the overlay can draw the real selection shape. Cached by tile version/identity: the
     * contour is only recomputed when the mask content changed, and a newer pass cancels an older one.
     */
    private fun publishSelectionContour(coverage: MaskGrid?) {
        if (coverage == null) {
            contourJob?.cancel()
            contourJob = null
            contourSig = null
            contourRev++
            if (_state.value.selectionContour != null) _state.update { it.copy(selectionContour = null) }
            return
        }
        val sig = selectionFingerprint(coverage)
        if (sig == contourSig) return
        contourSig = sig
        contourRev++
        val rev = contourRev
        contourJob?.cancel()
        // The bounding-box fallback stays visible until the real outline is ready.
        if (_state.value.selectionContour != null) _state.update { it.copy(selectionContour = null) }
        contourJob = viewModelScope.launch {
            val contours = withContext(Dispatchers.Default) {
                val keys = coverage.keys().filter { coverage.isInBounds(it.tx, it.ty) }.sortedBy { it.packed }
                val parts = ArrayList<FloatArray>(keys.size)
                var total = 0
                for (k in keys) {
                    if (!isActive) return@withContext null
                    val c = MaskOps.contour(coverage, k)
                    if (c.isNotEmpty()) { parts.add(c); total += c.size }
                }
                if (parts.isEmpty()) return@withContext emptyList()
                val flat = FloatArray(total)
                var at = 0
                for (p in parts) { p.copyInto(flat, at); at += p.size }
                chainSegments(flat)
            } ?: return@launch
            if (rev != contourRev || contours.isEmpty()) return@launch
            _state.update { it.copy(selectionContour = contours) }
        }
    }

    /**
     * Joins marching-squares segments (`x0, y0, x1, y1` quadruples in [flat]) into open polylines so the
     * dashed outline can march along the edge instead of restarting on every one-pixel segment.
     */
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

    /** Cheap content fingerprint of [m]: per-tile key, tile version and tile identity. */
    private fun selectionFingerprint(m: MaskGrid): List<Long> {
        val keys = m.keys().sortedBy { it.packed }
        val sig = ArrayList<Long>(keys.size * 2)
        for (k in keys) {
            val t = m.get(k) ?: continue
            sig.add((k.packed shl 32) or (t.version and 0xFFFF_FFFFL))
            sig.add(System.identityHashCode(t).toLong())
        }
        return sig
    }

    private fun refreshLayers() {
        refreshSelection()
        // Frames of an animation are ordinary layers: restoring their visibility first keeps the rows in sync.
        refreshAnimation()
        refreshVideo()
        publishLayerRows()
    }

    /**
     * Rebuilds the layer rows without restoring the animation invariant. Video playback and a paused video
     * preview may deliberately hide every frame (a blank clip), so normalizing here would show an unwanted
     * frame. Used once when the preview stops; playback never rebuilds rows per tick.
     */
    private fun refreshLayerRowsAfterPreview() {
        publishLayerRows()
    }

    private fun publishLayerRows() {
        val rows = ArrayList<LayerUi>()
        fun visit(group: GroupNode, depth: Int) {
            for (n in group.children.asReversed()) {
                rows.add(n.toUi(depth))
                if (n is GroupNode && n.expanded) visit(n, depth + 1)
            }
        }
        visit(doc.root, 0)
        _state.update {
            it.copy(
                layers = rows,
                activeLayerId = doc.activeId,
                canUndo = !filterBusy && !videoExportBusy && history.canUndo,
                canRedo = !filterBusy && !videoExportBusy && history.canRedo,
                projectName = doc.name,
                layerLimit = layerLimitFor(doc.width, doc.height),
                // Drop the editor when its node was deleted or undone away; otherwise keep it in sync.
                adjustmentEditor = it.adjustmentEditor?.let { ed ->
                    (doc.findNode(ed.nodeId) as? AdjustmentLayer)?.let { n ->
                        ed.copy(kind = n.params.kind, params = n.params)
                    }
                },
            )
        }
    }

    private fun Node.toUi(depth: Int) = LayerUi(
        id = id,
        name = name,
        visible = visible,
        opacity = opacity,
        blendMode = blendMode,
        clipped = clipped,
        alphaLock = (this as? RasterLayer)?.alphaLock ?: false,
        thumbnail = (this as? RasterLayer)?.let(::thumbnailOf),
        depth = depth,
        isGroup = this is GroupNode,
        expanded = (this as? GroupNode)?.expanded ?: false,
        hasMask = mask != null,
        maskEnabled = mask?.enabled ?: true,
        colorTag = colorTag,
        locked = locked,
        reference = reference,
        isActiveTargetMask = id == doc.activeId && doc.activeTarget == EditTarget.MASK && mask != null,
        // Adjustment layers have no pixels: the row shows a kind badge instead of a thumbnail.
        isAdjustment = this is AdjustmentLayer,
        adjustKind = (this as? AdjustmentLayer)?.params?.kind,
        isVector = this is VectorLayer,
        isFilter = this is FilterLayer,
    )

    private fun thumbnailOf(layer: RasterLayer): ImageBitmap? {
        val grid = layer.pixels
        val stamp = grid.entries().sumOf { it.value.version + it.key.packed } + grid.keys().size
        thumbCache[layer.id]?.let { (s, bmp) -> if (s == stamp) return bmp }
        val bmp = if (grid.keys().isEmpty()) null
        else gridToBitmap(grid, grid.width, grid.height, maxSide = 96).asImageBitmap()
        thumbCache[layer.id] = stamp to bmp
        return bmp
    }

    /** Layer limit per spec/GAPS.md: 40% of the large heap, and the GPU tiles get their own budget (debt 6). */
    fun layerLimitFor(w: Int, h: Int): Int =
        LayerLimit.maxLayers(w, h, largeHeapBytes() * 4L / 10L)

    /** `ActivityManager.largeMemoryClass` in bytes; 0 when the service is unavailable. */
    private fun largeHeapBytes(): Long =
        getApplication<Application>().getSystemService(ActivityManager::class.java)
            ?.largeMemoryClass?.toLong()?.times(1024L * 1024L) ?: 0L

    private fun renderThumbnailPng(d: Document): ByteArray {
        val grid = Compositor.flatten(d, includePaper = true)
        val bmp = gridToBitmap(grid, d.width, d.height, maxSide = 512)
        return ByteArrayOutputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it); it.toByteArray() }
    }

    /** Releases the microphone and the audio player so a finishing ViewModel leaves no device handle open. */
    override fun onCleared() {
        publishDrying()
        canvas?.let(::detachCanvas)
        audioRecordJob?.cancel()
        audioRecordJob = null
        audioRecorder?.release()
        audioRecorder = null
        audioMixJob?.cancel()
        audioMixJob = null
        audioPreview.release()
    }
}

/** Delay after the last change before the project is written. */
private const val AUTOSAVE_DELAY_MS = 2_000L

/** At most one timelapse frame per this interval (spec: no more than 30/s; two per second is plenty). */
private const val TIMELAPSE_MIN_INTERVAL_MS = 500L

private fun StudioViewModel.defaultLayerName(n: Int): String =
    getApplication<android.app.Application>().getString(R.string.layer_default_name, n)

private fun StudioViewModel.defaultVectorLayerName(n: Int): String =
    getApplication<android.app.Application>().getString(R.string.vector_layer_default_name, n)

private const val STUDIO_BRUSH_ID = "studio.round"

/** Keys of the mode favourites in `presets/index.json`: the initial preset of PAINT and of ERASE. */
private const val FAVORITE_PAINT = "PAINT"
private const val FAVORITE_ERASE = "ERASE"

/** Longest lazy rope radius, in screen px (spec G2.4). */
private const val MAX_LAZY_RADIUS = 200f

/** Minimum delay between two live transform previews (about 30 fps). */
private const val PREVIEW_FRAME_MS = 33L

/** Debounce of the brush editor live preview: re-render 100 ms after the last change (spec §4.2). */
private const val EDITOR_PREVIEW_DELAY_MS = 100L

/** Longest side of the bitmap painted as onion skin; larger frames are sampled down. */
private const val ONION_MAX_SIDE = 512

/** Squared distance below which a material gesture point adds nothing to the stamp spacing (0.5 px). */
private const val MATERIAL_POINT_SLOP_SQ = 0.25f

/** Distance of the transform rotate handle from the top edge, in dp on screen. */
private const val ROTATE_HANDLE_DP = 26f

/** Stroke worker threads: leave cores for UI and GL. */
private val STROKE_THREADS = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(1, 4)
