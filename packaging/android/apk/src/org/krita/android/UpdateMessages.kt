package org.krita.android

import android.content.Context
import org.krita.R

internal object UpdateMessages {
    fun failure(context: Context, error: Exception, fallback: Int): String {
        val message = error.message.orEmpty()
        val resource = when (message) {
            "Cannot create update cache" -> R.string.update_cache_failed
            "Unexpected update package or version" -> R.string.update_invalid_package
            context.getString(R.string.update_certificate_mismatch) -> R.string.update_certificate_mismatch
            context.getString(R.string.update_wrong_architecture) -> R.string.update_wrong_architecture
            context.getString(R.string.update_invalid_package) -> R.string.update_invalid_package
            else -> null
        }
        if (resource != null) return context.getString(resource)
        Regex("(?:GitHub API|Download) HTTP (\\d+).*", RegexOption.DOT_MATCHES_ALL).matchEntire(message)?.let {
            return context.getString(R.string.update_http_failed, it.groupValues[1])
        }
        if (message.startsWith("Downloaded ")) return context.getString(R.string.update_size_mismatch)
        return context.getString(fallback)
    }
}
