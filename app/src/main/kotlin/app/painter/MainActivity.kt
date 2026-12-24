package app.painter

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.painter.drive.DriveAuthController
import app.painter.render.CanvasView
import app.painter.share.ImageShare
import app.painter.studio.ExportFormat
import app.painter.studio.ExportOptions
import app.painter.studio.StudioViewModel
import app.painter.ui.drive.DriveDialog
import app.painter.ui.drive.DriveUiState
import app.painter.ui.home.GalleryScreen
import app.painter.ui.home.HomeScreen
import app.painter.ui.home.NewCanvasScreen
import app.painter.ui.home.UpdateDialog
import app.painter.ui.studio.CanvasViewportProvider
import app.painter.ui.studio.ExportDialog
import app.painter.ui.studio.StudioScreen
import app.painter.ui.studio.BrushModeUi
import app.painter.ui.theme.PainterTheme
import app.painter.update.UpdateViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    /** Registers its activity-result launcher in the constructor, before the activity is started. */
    private val driveAuth = DriveAuthController(this)
    private val vm: StudioViewModel by viewModels { StudioViewModel.factory(application, driveAuth) }
    private val updateVm: UpdateViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vm.bindDriveTokens(driveAuth)
        setContent {
            PainterTheme {
                // Android 15 lays content behind the system bars when targeting API 35.
                val padding = if (android.os.Build.VERSION.SDK_INT >= 35) Modifier.safeDrawingPadding() else Modifier
                Box(padding, propagateMinConstraints = true) { App(vm, updateVm) }
            }
        }
    }

    override fun onDestroy() {
        vm.unbindDriveTokens(driveAuth)
        driveAuth.close()
        super.onDestroy()
    }

    /** Pen hover and pen buttons go to the canvas before Compose, which filters them (see CanvasView.onPenInAir). */
    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        CanvasView.active?.onPenInAir(ev)
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (CanvasView.active?.onPenKey(event) == true) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        updateVm.onResume()
    }

    /** Hardware-keyboard shortcuts of the studio (M3): undo/redo, brush modes, brush size and fit. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (CanvasView.active?.onPenKey(event) == true) return true
        if (event.isCtrlPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_Z -> {
                    if (event.isShiftPressed) vm.redo() else vm.undo()
                    return true
                }
                KeyEvent.KEYCODE_Y -> {
                    vm.redo()
                    return true
                }
            }
        }
        when (keyCode) {
            KeyEvent.KEYCODE_B -> {
                vm.setMode(BrushModeUi.PAINT)
                return true
            }
            KeyEvent.KEYCODE_E -> {
                vm.setMode(BrushModeUi.ERASE)
                return true
            }
            KeyEvent.KEYCODE_LEFT_BRACKET -> {
                vm.setBrushSize(vm.state.value.brushSize / 1.15f)
                return true
            }
            KeyEvent.KEYCODE_RIGHT_BRACKET -> {
                vm.setBrushSize(vm.state.value.brushSize * 1.15f)
                return true
            }
            KeyEvent.KEYCODE_F -> {
                vm.fitView()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) vm.releaseFreeBuffers()
    }

    override fun onStop() {
        super.onStop()
        vm.releaseFreeBuffers()
        vm.save()
    }
}

private enum class Screen { HOME, GALLERY, NEW, STUDIO }

@Composable
private fun App(vm: StudioViewModel, updateVm: UpdateViewModel) {
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    var showUpdates by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val projects by vm.projects.collectAsState()
    val homeRequest by vm.homeRequest.collectAsState()
    val saveError by vm.saveError.collectAsState()
    val updateState by updateVm.state.collectAsState()
    val drive by vm.driveState.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val resources = LocalResources.current
    val importPsd = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val (id, flattened) = withContext(Dispatchers.IO) {
                    val resolver = context.contentResolver
                    val name = runCatching {
                        resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { if (it.moveToFirst()) it.getString(0) else null }
                    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()
                    requireNotNull(resolver.openInputStream(uri)).use { vm.importArtwork(name, it) }
                }
                vm.openDocument(id)
                screen = Screen.STUDIO
                Toast.makeText(context, if (flattened) R.string.kra_imported else R.string.psd_imported, Toast.LENGTH_SHORT).show()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, R.string.psd_import_failed, Toast.LENGTH_LONG).show()
            } catch (_: OutOfMemoryError) {
                Toast.makeText(context, R.string.psd_import_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    LaunchedEffect(homeRequest) {
        if (homeRequest) {
            vm.homeRequest.value = false
            screen = Screen.HOME
        }
    }

    LaunchedEffect(saveError) {
        saveError?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            vm.saveError.value = null
        }
    }

    BackHandler(enabled = screen != Screen.HOME) {
        if (screen == Screen.STUDIO) vm.openHome() else screen = Screen.HOME
    }

    val open: (String) -> Unit = { id ->
        scope.launch {
            runCatching { vm.openDocument(id) }
                .onSuccess { screen = Screen.STUDIO }
                .onFailure {
                    val reason = it.message ?: resources.getString(R.string.unknown_error)
                    Toast.makeText(context, resources.getString(R.string.open_project_failed, reason), Toast.LENGTH_LONG).show()
                }
        }
    }

    when (screen) {
        Screen.HOME -> HomeScreen(
            onNewCanvas = { screen = Screen.NEW },
            onOpenGallery = { vm.refreshProjects(); screen = Screen.GALLERY },
            onOpenUpdates = { showUpdates = true },
            onOpenDrive = vm::openDrivePanel,
            onImportPsd = { importPsd.launch(arrayOf("*/*")) },
            recent = projects.take(8),
            onOpenProject = open,
        )
        Screen.GALLERY -> GalleryScreen(
            projects = projects,
            onOpen = open,
            onRename = vm::renameProject,
            onDuplicate = vm::duplicateProject,
            onDelete = vm::deleteProject,
            onNew = { screen = Screen.NEW },
            onBack = { screen = Screen.HOME },
        )
        Screen.NEW -> {
            val windowSize = LocalWindowInfo.current.containerSize
            NewCanvasScreen(
                onCreate = { name, w, h ->
                    scope.launch {
                        if (vm.createDocument(name, w, h)) screen = Screen.STUDIO
                    }
                },
                screenW = windowSize.width,
                screenH = windowSize.height,
                layerLimitFor = vm::layerLimitFor,
                onBack = { screen = Screen.HOME },
            )
        }
        Screen.STUDIO -> Studio(vm, drive)
    }

    if (showUpdates) {
        UpdateDialog(
            state = updateState,
            currentVersion = updateVm.currentVersion,
            onCheck = updateVm::check,
            onUpdate = updateVm::update,
            onDismiss = {
                showUpdates = false
                updateVm.dismiss()
            },
        )
    }

    if (drive.open) {
        DriveDialog(state = drive, actions = vm, onDismiss = vm::closeDrivePanel)
    }
}

@Composable
private fun Studio(vm: StudioViewModel, drive: DriveUiState) {
    val state by vm.state.collectAsState()
    val exportRequest by vm.exportRequest.collectAsState()
    val shareRequest by vm.shareRequest.collectAsState()
    val exportOptions by vm.exportOptions.collectAsState()
    val videoExportRequest by vm.videoExportRequest.collectAsState()
    val audioImportRequest by vm.audioImportRequest.collectAsState()
    val recordPermissionRequest by vm.recordPermissionRequest.collectAsState()
    val psdRequest by vm.psdRequest.collectAsState()
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val resources = LocalResources.current

    // The dialog picks format/quality/transparency (spec T10); the result is written when the picker returns.
    val writeExport: (android.net.Uri?) -> Unit = { uri ->
        if (uri != null) scope.launch {
            val opts = vm.pendingExport ?: ExportOptions()
            val ok = runCatching {
                val bytes = if (opts.format == ExportFormat.CMYK_TIFF) {
                    vm.encodeCmyk()
                } else {
                    val format = when (opts.format) {
                        ExportFormat.JPG -> Bitmap.CompressFormat.JPEG
                        else -> Bitmap.CompressFormat.PNG
                    }
                    vm.encodeComposite(format, opts.quality, opts.transparentBackground)
                }
                (context.contentResolver.openOutputStream(uri) ?: error("no output stream")).use { it.write(bytes) }
            }.isSuccess
            Toast.makeText(context, if (ok) R.string.export_done else R.string.export_failed, Toast.LENGTH_SHORT).show()
        }
    }
    val pngLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.PNG.mime),
        writeExport,
    )
    val jpgLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.JPG.mime),
        writeExport,
    )
    val cmykLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(ExportFormat.CMYK_TIFF.mime),
        writeExport,
    )
    val psdLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/vnd.adobe.photoshop"),
    ) { uri ->
        if (uri != null) scope.launch {
            val ok = runCatching {
                val bytes = vm.encodePsd()
                (context.contentResolver.openOutputStream(uri) ?: error("no output stream")).use { it.write(bytes) }
            }.isSuccess
            Toast.makeText(context, if (ok) R.string.psd_exported else R.string.psd_export_failed, Toast.LENGTH_LONG).show()
        }
    }

    // The video dialog checked encoder capabilities before this picker opens. Encoding then streams a cache
    // temp file to the picked document; the ViewModel owns progress, cancel and cleanup.
    val videoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("video/mp4"),
    ) { uri ->
        if (uri != null) vm.startVideoExport(uri) else vm.cancelVideoExportPick()
    }

    LaunchedEffect(videoExportRequest) {
        if (videoExportRequest) {
            vm.videoExportRequest.value = false
            videoLauncher.launch("${vm.documentName}-video.mp4")
        }
    }

    // Audio import copies the picked file into the project; validation happens on an IO thread in the ViewModel.
    val audioLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importAudio(uri)
    }

    LaunchedEffect(audioImportRequest) {
        if (audioImportRequest) {
            vm.audioImportRequest.value = false
            audioLauncher.launch(arrayOf("audio/*"))
        }
    }

    // RECORD_AUDIO is requested on the first record tap; a denial leaves import available.
    val recordPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> vm.onRecordPermissionResult(granted) }

    LaunchedEffect(recordPermissionRequest) {
        if (!recordPermissionRequest) return@LaunchedEffect
        vm.recordPermissionRequest.value = false
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            vm.onRecordPermissionResult(true)
        } else {
            recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(psdRequest) {
        if (psdRequest) {
            vm.psdRequest.value = false
            psdLauncher.launch("${vm.documentName}.psd")
        }
    }

    LaunchedEffect(exportRequest) {
        if (exportRequest) {
            vm.exportRequest.value = false
            val opts = vm.pendingExport ?: ExportOptions()
            val name = "${vm.documentName}.${opts.format.extension}"
            when (opts.format) {
                ExportFormat.JPG -> jpgLauncher.launch(name)
                ExportFormat.CMYK_TIFF -> cmykLauncher.launch(name)
                ExportFormat.PNG -> pngLauncher.launch(name)
            }
        }
    }

    LaunchedEffect(shareRequest) {
        if (!shareRequest) return@LaunchedEffect
        val ok = runCatching {
            // Share what the studio shows: the paper belongs to the image, so a drawing on a light canvas
            // does not turn into white-on-transparent in the receiving app.
            val bytes = vm.encodeComposite(Bitmap.CompressFormat.PNG, 100, transparent = false)
            val file = withContext(Dispatchers.IO) {
                ImageShare.write(
                    context.cacheDir,
                    vm.documentName,
                    bytes,
                    resources.getString(R.string.drawing_default_name),
                )
            }
            ImageShare.send(context, file)
        }.isSuccess
        if (!ok) Toast.makeText(context, R.string.share_failed, Toast.LENGTH_SHORT).show()
        // Reset last: clearing the flag restarts this effect, which would cancel the encode still in flight.
        vm.shareRequest.value = false
    }

    CanvasViewportProvider(vm.viewport) {
        StudioScreen(state = state, actions = vm, drive = drive) {
            AndroidView(
                factory = { ctx -> CanvasView(ctx).also(vm::attachCanvas) },
                onRelease = vm::detachCanvas,
            )
        }
    }

    exportOptions?.let { opts ->
        ExportDialog(
            options = opts,
            onChange = { vm.exportOptions.value = it },
            onDismiss = vm::dismissExport,
            onConfirm = { vm.startExport(opts) },
        )
    }
}
