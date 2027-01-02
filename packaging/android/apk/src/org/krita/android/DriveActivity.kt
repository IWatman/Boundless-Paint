package org.krita.android

import org.krita.R
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.ScrollView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import app.painter.drive.*
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

class DriveActivity : ComponentActivity() {
    private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var auth: DriveAuthController
    private lateinit var settings: DriveSettings
    private lateinit var status: TextView
    private lateinit var controls: LinearLayout
    private val source by lazy { intent.getStringExtra("source").orEmpty() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        auth = DriveAuthController(this)
        settings = DriveSettings(this)
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        setContentView(ScrollView(this).apply { addView(controls) })
        status = TextView(this).apply { textSize = 18f }
        controls.addView(status)
        button(getString(R.string.drive_connect)) {
            val token = auth.requestToken()
            val account = withContext(Dispatchers.IO) {
                val user = api.about(token)
                val folders = api.ensureFolders(token)
                currentCoroutineContext().ensureActive()
                synchronized(stateGuard) {
                    sessionVersion++
                    settings.clear()
                    settings.folders = folders
                    settings.account = user
                    preferences(applicationContext).edit().remove("error").apply()
                }
                user
            }
            status.text = getString(R.string.drive_connected, account.email)
        }
        controls.addView(Switch(this).apply {
            text = getString(R.string.drive_auto_sync)
            isChecked = settings.autoSync
            setOnCheckedChangeListener { _, checked ->
                synchronized(stateGuard) {
                    sessionVersion++
                    settings.autoSync = checked
                }
            }
        })
        button(getString(R.string.drive_back_up)) {
            require(source.isNotBlank()) { getString(R.string.drive_save_first) }
            val session = captureSession(settings)
            val token = auth.requestToken()
            withContext(Dispatchers.IO) { upload(applicationContext, source, token, session) }
            status.text = getString(R.string.drive_project_saved)
        }
        button(getString(R.string.drive_export_png)) {
            require(source.isNotBlank()) { getString(R.string.drive_save_first) }
            val token = auth.requestToken()
            withContext(Dispatchers.IO) {
                val folders = checkedFolders(settings, token)
                val uri = Uri.parse(source)
                val name = uri.lastPathSegment?.substringAfterLast('/')?.removeSuffix(".kra") ?: "Drawing"
                val temp = copyProject(applicationContext, source)
                try {
                    ZipFile(temp).use { archive ->
                        val png = requireNotNull(archive.getEntry("mergedimage.png"))
                        require(png.size in 1..64L * 1024 * 1024) { getString(R.string.drive_png_size) }
                        val bytes = ByteArray(png.size.toInt())
                        archive.getInputStream(png).use { input ->
                            var offset = 0
                            while (offset < bytes.size) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(bytes, offset, minOf(65536, bytes.size - offset))
                                require(count > 0) { getString(R.string.drive_png_incomplete) }
                                offset += count
                            }
                            require(input.read() == -1) { getString(R.string.drive_png_invalid) }
                        }
                        currentCoroutineContext().ensureActive()
                        api.uploadDrawing(token, folders.drawingsId, "$name-${System.currentTimeMillis()}.png",
                            "image/png", bytes)
                    }
                } finally {
                    temp.delete()
                }
            }
            status.text = getString(R.string.drive_drawing_saved)
        }
        button(getString(R.string.drive_restore)) {
            val token = auth.requestToken()
            val backups = withContext(Dispatchers.IO) {
                val folders = checkedFolders(settings, token)
                api.listBackups(token, folders.projectsId)
            }
            if (backups.isEmpty()) {
                status.text = getString(R.string.drive_no_backups)
            } else {
                status.text = getString(R.string.drive_choose_backup)
                AlertDialog.Builder(this).setTitle(getString(R.string.drive_restore))
                    .setItems(backups.map { it.name }.toTypedArray()) { _, index ->
                        runOperation { restore(token, backups[index]) }
                    }.setOnCancelListener { status.text = getString(R.string.drive_restore_cancelled) }.show()
            }
        }
        button(getString(R.string.drive_disconnect)) {
            synchronized(stateGuard) {
                sessionVersion++
                settings.clear()
                preferences(applicationContext).edit().remove("error").apply()
            }
            status.text = getString(R.string.drive_disconnected)
        }
        button(getString(R.string.drive_close)) { finish() }
        val last = settings.lastSyncMs.takeIf { it > 0 }?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it)) }
        status.text = listOfNotNull(settings.account?.email ?: getString(R.string.drive_service), last,
            preferences(this).getString("error", null)?.let { DriveMessages.stored(this, it) }).joinToString("\n")
    }

    private fun button(label: String, action: suspend () -> Unit) {
        controls.addView(Button(this).apply {
            text = label
            setOnClickListener { runOperation(action) }
        })
    }

    private fun runOperation(action: suspend () -> Unit) {
        if (!controls.isEnabled) return
        controls.isEnabled = false
        status.text = getString(R.string.drive_working)
        ui.launch {
            try {
                action()
            } catch (error: CancellationException) {
                status.text = getString(R.string.drive_cancelled)
                throw error
            } catch (error: Exception) {
                val description = DriveMessages.failure(this@DriveActivity, error)
                status.text = description
                if (!isFinishing && !isDestroyed && error !is DriveAuthCancelledException) {
                    AlertDialog.Builder(this@DriveActivity)
                        .setTitle(R.string.drive_service)
                        .setMessage(description)
                        .setPositiveButton(android.R.string.ok, null).show()
                }
            } finally {
                controls.isEnabled = true
            }
        }
    }

    private suspend fun restore(token: String, backup: DriveBackup) {
        val copy = withContext(Dispatchers.IO) {
            val file = File.createTempFile("restored-", ".kra", filesDir)
            try {
                file.outputStream().use { api.download(token, backup.id, it) }
                validateProject(file)
                file
            } catch (error: Exception) {
                file.delete()
                throw error
            }
        }
        JNIWrappers.openFileFromIntent(copy.absolutePath)
        finish()
    }

    override fun onDestroy() {
        auth.close()
        ui.cancel()
        super.onDestroy()
    }

    companion object {
        private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val lock = Mutex()
        private val api = DriveApi(archiveExtension = "kra")
        // Authorization callbacks and queued uploads can outlive a link or auto-sync change.
        // Guard their preference writes together with those changes, including reconnects to the same email.
        private val stateGuard = Any()
        private var sessionVersion = 0L
        private data class Session(val email: String, val version: Long, val automatic: Boolean)

        private fun captureSession(settings: DriveSettings, automatic: Boolean = false): Session = synchronized(stateGuard) {
            val email = requireNotNull(settings.account?.email) { "Connect Google Drive first" }
            Session(email, sessionVersion, automatic)
        }

        private fun isCurrent(settings: DriveSettings, session: Session): Boolean =
            session.version == sessionVersion && settings.account?.email == session.email &&
                (!session.automatic || settings.autoSync)

        private fun requireCurrent(settings: DriveSettings, session: Session) = synchronized(stateGuard) {
            if (!isCurrent(settings, session)) throw CancellationException("Drive settings changed")
        }
        private fun preferences(context: Context) = context.getSharedPreferences("kra_drive", Context.MODE_PRIVATE)

        @JvmStatic fun open(activity: Activity, path: String) {
            activity.runOnUiThread {
                activity.startActivity(Intent(activity, DriveActivity::class.java).putExtra("source", path))
            }
        }

        @JvmStatic fun saved(activity: Activity, path: String) {
            val context = activity.applicationContext
            val settings = DriveSettings(context)
            val session = synchronized(stateGuard) {
                if (settings.account == null || !settings.autoSync) return
                captureSession(settings, automatic = true)
            }
            val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DRIVE_SCOPE))).build()
            Identity.getAuthorizationClient(context).authorize(request)
                .addOnSuccessListener { result ->
                    val token = result.accessToken
                    if (token.isNullOrEmpty()) {
                        error(context, session, "Reconnect Google Drive to retry")
                    } else {
                        io.launch {
                            try {
                                upload(context, path, token, session)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                error(context, session, failure.message ?: "Drive upload failed")
                            }
                        }
                    }
                }.addOnFailureListener { error(context, session, "Google Drive authorization failed") }
        }

        private fun error(context: Context, session: Session, message: String) = synchronized(stateGuard) {
            if (isCurrent(DriveSettings(context), session)) {
                preferences(context).edit().putString("error", message).apply()
            }
        }

        private fun checkedFolders(
            settings: DriveSettings, token: String, session: Session = captureSession(settings),
        ): DriveFolders {
            requireCurrent(settings, session)
            require(session.email == api.about(token).email) { "Connect the correct Google account first" }
            val cached = synchronized(stateGuard) {
                requireCurrent(settings, session)
                settings.folders
            }
            if (cached != null) return cached
            val folders = api.ensureFolders(token)
            synchronized(stateGuard) {
                requireCurrent(settings, session)
                settings.folders = folders
            }
            return folders
        }

        private fun validateProject(file: File) {
            ZipFile(file).use { archive ->
                require(archive.getEntry("maindoc.xml") != null) { "Invalid KRA archive" }
            }
        }

        private fun copyProject(context: Context, path: String): File {
            val uri = Uri.parse(path)
            val file = File.createTempFile("backup-", ".kra", context.cacheDir)
            try {
                val input = if (uri.scheme == "content") context.contentResolver.openInputStream(uri)
                    else File(uri.path ?: path).inputStream()
                requireNotNull(input).use { stream -> file.outputStream().use { stream.copyTo(it) } }
                validateProject(file)
                return file
            } catch (error: Exception) {
                file.delete()
                throw error
            }
        }

        private suspend fun upload(context: Context, path: String, token: String, session: Session) = lock.withLock {
            currentCoroutineContext().ensureActive()
            val settings = DriveSettings(context)
            val folders = checkedFolders(settings, token, session)
            val uri = Uri.parse(path)
            val id = UUID.nameUUIDFromBytes(path.toByteArray()).toString()
            val file = copyProject(context, path)
            try {
                val existing = api.listBackups(token, folders.projectsId).firstOrNull { it.projectId == id }
                val prefs = preferences(context)
                val key = "${session.email}:$id"
                if (existing != null && prefs.getLong(key, -1) != existing.modifiedMs) {
                    throw DriveException(0, "Remote copy changed. Restore it before overwriting.")
                }
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Project"
                currentCoroutineContext().ensureActive()
                requireCurrent(settings, session)
                val uploaded = api.uploadProject(token, folders.projectsId, id, name, file, existing?.id)
                // A completed upload belongs to its original account even if the UI was closed.
                // Keep its revision for conflict checks, without changing another account's status.
                prefs.edit().putLong(key, uploaded.modifiedMs).apply()
                synchronized(stateGuard) {
                    requireCurrent(settings, session)
                    prefs.edit().remove("error").apply()
                    settings.lastSyncMs = System.currentTimeMillis()
                }
            } finally {
                file.delete()
            }
        }
    }
}
