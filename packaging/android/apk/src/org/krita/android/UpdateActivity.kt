package org.krita.android

import org.krita.R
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
        message.text = getString(R.string.update_checking)
        ui.launch {
            try {
                // Only the private startup path can supply a pre-checked release.
                // Never accept a download URL or version from another activity.
                val info = if (intent.getBooleanExtra(STARTUP, false)) startupInfo ?: check(applicationContext)
                           else check(applicationContext)
                if (info == null) {
                    if (intent.getBooleanExtra(STARTUP, false)) finish()
                    else showMessage(getString(if (supportsUpdates(packageName)) R.string.update_none else R.string.update_debug))
                    return@launch
                }
                pending = info
                message.text = ""
                AlertDialog.Builder(this@UpdateActivity)
                    .setTitle(getString(R.string.update_available, info.version.toString()))
                    .setMessage(info.displayNotes(getString(R.string.update_no_notes)))
                    .setPositiveButton(getString(R.string.update_now)) { _, _ -> download() }
                    .setNegativeButton(getString(R.string.update_later)) { _, _ -> finish() }
                    .setOnCancelListener { finish() }.show()
                recordCheck(applicationContext)
            } catch (failure: Exception) {
                if (failure !is CancellationException) showMessage(UpdateMessages.failure(this@UpdateActivity, failure, R.string.update_check_failed))
            }
        }
    }

    private fun showMessage(text: String) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(getString(R.string.update_close)) { _, _ -> finish() }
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
        message.text = getString(R.string.update_progress, 0)
        if (Build.VERSION.SDK_INT >= 26 && !installer.canInstall()) {
            requestingPermission = true
            try {
                installer.requestInstallPermission()
            } catch (failure: Exception) {
                requestingPermission = false
                showMessage(UpdateMessages.failure(this@UpdateActivity, failure, R.string.update_permission_failed))
            }
            return
        }
        ui.launch {
            var file: File? = null
            try {
                file = installer.download(info) { count, total ->
                    if (total > 0) message.post { message.text = getString(R.string.update_progress, count * 100 / total) }
                }
                withContext(Dispatchers.IO) { verify(file) }
                installer.install(file)
                finish()
            } catch (failure: Exception) {
                if (failure !is CancellationException) showMessage(UpdateMessages.failure(this@UpdateActivity, failure, R.string.update_install_failed))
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
        val candidate = requireNotNull(packageManager.getPackageArchiveInfo(file.absolutePath, flags)) { getString(R.string.update_invalid_package) }
        require(candidate.packageName == packageName && candidate.versionCode > current.versionCode) { getString(R.string.update_invalid_package) }
        val expected = if (Build.VERSION.SDK_INT >= 28) current.signingInfo?.apkContentsSigners else current.signatures
        val actual = if (Build.VERSION.SDK_INT >= 28) candidate.signingInfo?.apkContentsSigners else candidate.signatures
        require(!expected.isNullOrEmpty() && !actual.isNullOrEmpty() && expected.toSet() == actual.toSet()) {
            getString(R.string.update_certificate_mismatch)
        }
        ZipFile(file).use { apk ->
            require(apk.getEntry("lib/${abi()}/libkrita_${abi()}.so") != null) { getString(R.string.update_wrong_architecture) }
        }
    }

    override fun onDestroy() {
        ui.cancel()
        super.onDestroy()
    }

    companion object {
        private const val STARTUP = "startup"
        private val checks = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var launchCheck: Job? = null
        private var startupInfo: UpdateInfo? = null
        private fun abi() = Build.SUPPORTED_ABIS.first { it == "arm64-v8a" || it == "x86_64" }

        private suspend fun check(context: Context): UpdateInfo? {
            val name = context.packageName
            if (!supportsUpdates(name)) return null
            val current = context.packageManager.getPackageInfo(name, 0).versionName ?: return null
            return UpdateChecker("IWatman/Boundless-Paint").checkKrita(current, abi(), name.endsWith(".preview"))
        }

        @JvmStatic fun open(activity: Activity) {
            activity.runOnUiThread {
                launchCheck?.cancel()
                startupInfo = null
                activity.startActivity(Intent(activity, UpdateActivity::class.java))
            }
        }

        @JvmStatic fun openStartup(activity: Activity) {
            activity.runOnUiThread {
                if (startupInfo == null || activity.isFinishing || activity.isDestroyed ||
                    !activity.hasWindowFocus()) return@runOnUiThread
                activity.startActivity(Intent(activity, UpdateActivity::class.java).putExtra(STARTUP, true))
            }
        }

        private fun recordCheck(context: Context) {
            context.getSharedPreferences("updates", Context.MODE_PRIVATE).edit()
                .putLong("checked", System.currentTimeMillis()).apply()
        }

        @JvmStatic fun checkOnLaunch(activity: Activity) {
            val context = activity.applicationContext
            if (!supportsUpdates(context.packageName)) return
            activity.runOnUiThread {
                val last = context.getSharedPreferences("updates", Context.MODE_PRIVATE).getLong("checked", 0)
                if (!startupCheckDue(last, System.currentTimeMillis()) || launchCheck?.isActive == true) return@runOnUiThread
                launchCheck = checks.launch {
                    val info = runCatching { check(context) }.getOrElse { return@launch }
                    ensureActive()
                    if (info == null) {
                        recordCheck(context)
                        return@launch
                    }
                    startupInfo = info
                    JNIWrappers.showStartupUpdate()
                }
            }
        }
    }
}
