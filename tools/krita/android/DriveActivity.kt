package org.krita.android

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
    private val api = DriveApi(archiveExtension = "kra")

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
        button("Connect Google Drive") {
            val token = auth.requestToken()
            val account = withContext(Dispatchers.IO) {
                val user = api.about(token)
                val folders = api.ensureFolders(token)
                settings.clear()
                settings.folders = folders
                settings.account = user
                user
            }
            status.text = account.email
        }
        controls.addView(Switch(this).apply {
            text = "Sync after saving"
            isChecked = settings.autoSync
            setOnCheckedChangeListener { _, checked -> settings.autoSync = checked }
        })
        button("Back up saved project") {
            require(source.isNotBlank()) { "Save the current project as a KRA first" }
            val token = auth.requestToken()
            withContext(Dispatchers.IO) { upload(applicationContext, source, token) }
            status.text = "Project saved to Drive"
        }
        button("Export saved drawing as PNG") {
            require(source.isNotBlank()) { "Save the current project as a KRA first" }
            val token = auth.requestToken()
            withContext(Dispatchers.IO) {
                val folders = checkedFolders(settings, token)
                val uri = Uri.parse(source)
                val name = uri.lastPathSegment?.substringAfterLast('/')?.removeSuffix(".kra") ?: "Drawing"
                val temp = copyProject(applicationContext, source)
                try {
                    ZipFile(temp).use { archive ->
                        val png = requireNotNull(archive.getEntry("mergedimage.png"))
                        require(png.size in 1..67108864) { "PNG is too large for this export" }
                        val bytes = archive.getInputStream(png).use { it.readBytes() }
                        api.uploadDrawing(token, folders.drawingsId, "$name-${System.currentTimeMillis()}.png",
                            "image/png", bytes)
                    }
                } finally {
                    temp.delete()
                }
            }
            status.text = "Drawing saved to Drive"
        }
        button("Restore a copy") {
            val token = auth.requestToken()
            val backups = withContext(Dispatchers.IO) {
                val folders = checkedFolders(settings, token)
                api.listBackups(token, folders.projectsId)
            }
            if (backups.isEmpty()) {
                status.text = "No KRA backups"
            } else {
                AlertDialog.Builder(this).setTitle("Restore a copy")
                    .setItems(backups.map { it.name }.toTypedArray()) { _, index ->
                        runOperation { restore(token, backups[index]) }
                    }.show()
            }
        }
        button("Disconnect") {
            settings.clear()
            status.text = "Disconnected"
        }
        button("Close") { finish() }
        val last = settings.lastSyncMs.takeIf { it > 0 }?.let { java.util.Date(it).toString() }
        status.text = listOfNotNull(settings.account?.email ?: "Google Drive", last,
            preferences(this).getString("error", null)).joinToString("\n")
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
        status.text = "Working…"
        ui.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                status.text = error.message ?: "Drive operation failed"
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
        private fun preferences(context: Context) = context.getSharedPreferences("kra_drive", Context.MODE_PRIVATE)

        @JvmStatic fun open(activity: Activity, path: String) {
            activity.runOnUiThread {
                activity.startActivity(Intent(activity, DriveActivity::class.java).putExtra("source", path))
            }
        }

        @JvmStatic fun saved(activity: Activity, path: String) {
            val context = activity.applicationContext
            val settings = DriveSettings(context)
            if (settings.account == null || !settings.autoSync) return
            val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DRIVE_SCOPE))).build()
            Identity.getAuthorizationClient(context).authorize(request)
                .addOnSuccessListener { result ->
                    val token = result.accessToken
                    if (token.isNullOrEmpty()) {
                        error(context, "Reconnect Google Drive to retry")
                    } else {
                        io.launch {
                            try {
                                upload(context, path, token)
                            } catch (failure: Exception) {
                                error(context, failure.message ?: "Drive upload failed")
                            }
                        }
                    }
                }.addOnFailureListener { error(context, "Google Drive authorization failed") }
        }

        private fun error(context: Context, message: String) {
            preferences(context).edit().putString("error", message).apply()
        }

        private fun checkedFolders(settings: DriveSettings, token: String): DriveFolders {
            val api = DriveApi(archiveExtension = "kra")
            require(settings.account?.email == api.about(token).email) { "Connect the correct Google account first" }
            return settings.folders ?: api.ensureFolders(token).also { settings.folders = it }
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

        private suspend fun upload(context: Context, path: String, token: String) = lock.withLock {
            val settings = DriveSettings(context)
            val api = DriveApi(archiveExtension = "kra")
            val folders = checkedFolders(settings, token)
            val uri = Uri.parse(path)
            val id = UUID.nameUUIDFromBytes(path.toByteArray()).toString()
            val file = copyProject(context, path)
            try {
                val existing = api.listBackups(token, folders.projectsId).firstOrNull { it.projectId == id }
                val prefs = preferences(context)
                val key = "${settings.account?.email}:$id"
                if (existing != null && prefs.getLong(key, -1) != existing.modifiedMs) {
                    throw DriveException(0, "Remote copy changed. Restore it before overwriting.")
                }
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "Project"
                val uploaded = api.uploadProject(token, folders.projectsId, id, name, file, existing?.id)
                prefs.edit().putLong(key, uploaded.modifiedMs).remove("error").apply()
                settings.lastSyncMs = System.currentTimeMillis()
            } finally {
                file.delete()
            }
        }
    }
}
