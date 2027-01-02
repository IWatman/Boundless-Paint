package org.krita.android

import android.content.Context
import app.painter.drive.DriveException
import app.painter.drive.DriveAuthorizationFailure
import com.google.android.gms.common.api.CommonStatusCodes
import org.krita.R

/** Keep protocol and persisted errors stable; resolve user-facing text in the current locale. */
internal object DriveMessages {
    fun failure(context: Context, error: Exception): String {
        if (error is DriveAuthorizationFailure) {
            return when {
                error.unregistered -> context.getString(R.string.drive_unregistered, context.packageName)
                error.status == CommonStatusCodes.NETWORK_ERROR -> context.getString(R.string.drive_network)
                error.status == null -> context.getString(R.string.drive_google_auth_failed)
                else -> context.getString(R.string.drive_google_status, error.status, context.packageName)
            }
        }
        val known = resource(error.message)
        if (known != null) return context.getString(known)
        // Instance validation errors already contain text from the current resources.
        for (resource in intArrayOf(R.string.drive_save_first, R.string.drive_png_size,
                R.string.drive_png_incomplete, R.string.drive_png_invalid)) {
            if (error.message == context.getString(resource)) return context.getString(resource)
        }
        if (error is DriveException && error.code > 0) return context.getString(R.string.drive_http_failed, error.code)
        return stored(context, error.message.orEmpty())
    }

    fun stored(context: Context, message: String): String {
        resource(message)?.let { return context.getString(it) }
        if (message.startsWith("Google returned an invalid response")) return context.getString(R.string.drive_invalid_response)
        return context.getString(R.string.drive_failed)
    }

    private fun resource(message: String?): Int? = when (message) {
        "Connect Google Drive first" -> R.string.drive_connect_first
        "Connect the correct Google account first" -> R.string.drive_correct_account
        "Invalid KRA archive" -> R.string.drive_invalid_archive
        "Remote copy changed. Restore it before overwriting." -> R.string.drive_conflict
        "Reconnect Google Drive to retry" -> R.string.drive_reconnect
        "Drive upload failed" -> R.string.drive_upload_failed
        "Google Drive authorization failed" -> R.string.drive_auth_failed
        "Google authorization failed" -> R.string.drive_google_auth_failed
        "Google sign-in was cancelled" -> R.string.drive_auth_cancelled
        "Google returned no access token" -> R.string.drive_no_token
        "Another Google authorization is already running" -> R.string.drive_auth_running
        "Google authorization needs a resolution" -> R.string.drive_auth_resolution
        "Google Drive did not return an account address" -> R.string.drive_no_address
        "Google Drive saved the drawing without an id" -> R.string.drive_drawing_no_id
        "Google Drive created a folder without an id" -> R.string.drive_folder_no_id
        else -> null
    }
}
