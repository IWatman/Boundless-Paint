package org.krita.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import app.painter.update.*
import kotlinx.coroutines.*
import java.io.File
import java.util.zip.ZipFile

class UpdateActivity : Activity() {
    private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val installer by lazy { UpdateInstaller(this) }
    private lateinit var message: TextView
    private var pending: UpdateInfo? = null
    private var requestingPermission = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        message = TextView(this).apply { textSize = 18f; setPadding(48, 48, 48, 48) }
        setContentView(message)
        message.text = "Checking GitHub…"
        ui.launch {
            try {
                val info = check(applicationContext)
                if (info == null) {
                    showMessage("No compatible updates available")
                    return@launch
                }
                pending = info
                AlertDialog.Builder(this@UpdateActivity)
                    .setTitle("Boundless Paint ${info.version}")
                    .setMessage(info.notes.take(12000))
                    .setPositiveButton("Download") { _, _ -> download() }
                    .setNegativeButton("Later") { _, _ -> finish() }
                    .setOnCancelListener { finish() }.show()
            } catch (failure: Exception) {
                if (failure !is CancellationException) showMessage(failure.message ?: "Update check failed")
            }
        }
    }

    private fun showMessage(text: String) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton("Close") { _, _ -> finish() }
            .setOnCancelListener { finish() }.show()
    }

    override fun onResume() {
        super.onResume()
        if (requestingPermission) {
            requestingPermission = false
            if (installer.canInstall()) download() else finish()
        }
    }

    private fun download() {
        val info = pending ?: return
        if (Build.VERSION.SDK_INT >= 26 && !installer.canInstall()) {
            requestingPermission = true
            try {
                installer.requestInstallPermission()
            } catch (failure: Exception) {
                requestingPermission = false
                showMessage(failure.message ?: "Cannot open install permission settings")
            }
            return
        }
        ui.launch {
            var file: File? = null
            try {
                file = installer.download(info) { count, total ->
                    if (total > 0) message.post { message.text = "${count * 100 / total}%" }
                }
                withContext(Dispatchers.IO) { verify(file) }
                installer.install(file)
                finish()
            } catch (failure: Exception) {
                if (failure !is CancellationException) showMessage(failure.message ?: "Installation failed")
            } finally {
                file?.delete()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun verify(file: File) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
                    else PackageManager.GET_SIGNATURES
        val current = packageManager.getPackageInfo(packageName, flags)
        val candidate = requireNotNull(packageManager.getPackageArchiveInfo(file.absolutePath, flags))
        require(candidate.packageName == packageName && candidate.versionCode > current.versionCode)
        val expected = if (Build.VERSION.SDK_INT >= 28) current.signingInfo?.apkContentsSigners else current.signatures
        val actual = if (Build.VERSION.SDK_INT >= 28) candidate.signingInfo?.apkContentsSigners else candidate.signatures
        require(!expected.isNullOrEmpty() && !actual.isNullOrEmpty() && expected.toSet() == actual.toSet()) {
            "The update certificate does not match"
        }
        ZipFile(file).use { apk ->
            require(apk.getEntry("lib/${abi()}/libkrita_${abi()}.so") != null) { "Incorrect architecture" }
        }
    }

    override fun onDestroy() {
        ui.cancel()
        super.onDestroy()
    }

    companion object {
        private val checks = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private fun abi() = Build.SUPPORTED_ABIS.first { it == "arm64-v8a" || it == "x86_64" }

        private suspend fun check(context: Context): UpdateInfo? {
            val name = context.packageName
            if (name !in setOf("app.painter.krita", "app.painter.krita.preview")) return null
            val current = context.packageManager.getPackageInfo(name, 0).versionName ?: return null
            return UpdateChecker("IWatman/Boundless-Paint").checkKrita(current, abi(), name.endsWith(".preview"))
        }

        @JvmStatic fun open(activity: Activity) {
            activity.runOnUiThread { activity.startActivity(Intent(activity, UpdateActivity::class.java)) }
        }

        @JvmStatic fun checkOnLaunch(activity: Activity) {
            val prefs = activity.getSharedPreferences("updates", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            if (now - prefs.getLong("checked", 0) < 86400000L) return
            checks.launch {
                val info = runCatching { check(activity.applicationContext) }.getOrElse { return@launch }
                prefs.edit().putLong("checked", now).apply()
                if (info != null) activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        android.widget.Toast.makeText(activity, "Update ${info.version} available", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }
}
