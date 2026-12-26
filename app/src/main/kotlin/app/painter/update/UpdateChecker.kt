package app.painter.update

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A published APK build that is newer than the running app. */
data class UpdateInfo(
    val version: Version,
    val tagName: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
)

/** Reads GitHub Releases of [repo] (`owner/name`) and picks the newest release APK. */
class UpdateChecker(private val repo: String) {

    /**
     * Returns the newest release when it is newer than [currentVersion], `null` when the app
     * is up to date. Network errors are thrown as [IOException].
     */
    suspend fun check(currentVersion: String): UpdateInfo? = withContext(Dispatchers.IO) {
        latestExperimentalUpdate(fetchReleases(), currentVersion, repo)
    }

    suspend fun checkKrita(currentVersion: String, abi: String, preview: Boolean): UpdateInfo? =
        withContext(Dispatchers.IO) { latestKritaUpdate(fetchReleases(), currentVersion, repo, abi, preview) }

    private fun fetchReleases(): String {
        val connection = URL("$API_URL/repos/$repo/releases?per_page=$MAX_RELEASES")
            .openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", USER_AGENT)
            val code = connection.responseCode
            // 404 means the repository has no releases yet, not a network problem.
            if (code == HttpURLConnection.HTTP_NOT_FOUND) return "[]"
            if (code !in 200..299) {
                val detail = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IOException("GitHub API HTTP $code ${detail.take(160)}".trim())
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val API_URL = "https://api.github.com"
        const val TIMEOUT_MS = 10_000
        const val MAX_RELEASES = 100
        const val USER_AGENT = "BoundlessPaint-Android"
    }
}

/**
 * Picks the first non-draft release of the GitHub releases [json] array that has an `.apk`
 * asset and is newer than [currentVersion].
 */
internal fun latestUpdate(json: String, currentVersion: String): UpdateInfo? {
    val current = Version.parse(currentVersion) ?: return null
    val releases = runCatching { Json.parseToJsonElement(json).jsonArray }.getOrNull() ?: return null
    val release = releases.map { it.jsonObject }.firstOrNull { it["draft"]?.jsonPrimitive?.booleanOrNull != true }
        ?: return null
    val tagName = release.stringOrNull("tag_name")?.trim().orEmpty()
    val version = Version.parse(tagName) ?: return null
    if (version <= current) return null
    val asset = release["assets"]?.jsonArray?.map { it.jsonObject }.orEmpty()
        .firstOrNull { it.stringOrNull("name")?.endsWith(".apk", ignoreCase = true) == true }
        ?: return null
    val apkUrl = asset.stringOrNull("browser_download_url") ?: return null
    return UpdateInfo(
        version = version,
        tagName = tagName.ifEmpty { version.toString() },
        notes = release.stringOrNull("body").orEmpty(),
        apkUrl = apkUrl,
        apkSize = asset["size"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
    )
}

/** Selects only published Krita prereleases with the exact experimental APK URL. */
internal fun latestExperimentalUpdate(json: String, currentVersion: String, repo: String): UpdateInfo? {
    val current = Version.parse(currentVersion.removePrefix("krita-")) ?: return null
    val releases = runCatching { Json.parseToJsonElement(json) as? JsonArray }.getOrNull() ?: return null
    val tagPattern = Regex("""krita-((0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)-alpha\.(0|[1-9][0-9]*))""")
    return releases.take(100).mapNotNull { element ->
        val release = element as? JsonObject ?: return@mapNotNull null
        if ((release["draft"] as? JsonPrimitive)?.booleanOrNull != false ||
            (release["prerelease"] as? JsonPrimitive)?.booleanOrNull != true
        ) return@mapNotNull null
        val tag = release.stringOrNull("tag_name") ?: return@mapNotNull null
        val match = tagPattern.matchEntire(tag) ?: return@mapNotNull null
        if ((2..4).any { match.groupValues[it].length > 2 } || match.groupValues[5].length > 3) return@mapNotNull null
        val versionText = match.groupValues[1]
        val version = Version.parse(versionText) ?: return@mapNotNull null
        if (version <= current) return@mapNotNull null
        val name = "boundless-paint-experimental-$versionText.apk"
        val url = "https://github.com/$repo/releases/download/$tag/$name"
        val assets = release["assets"] as? JsonArray ?: return@mapNotNull null
        val asset = assets.mapNotNull { it as? JsonObject }.firstOrNull {
            it.stringOrNull("name") == name && it.stringOrNull("browser_download_url") == url
        } ?: return@mapNotNull null
        UpdateInfo(
            version = version,
            tagName = tag,
            notes = release.stringOrNull("body").orEmpty(),
            apkUrl = url,
            apkSize = asset.stringOrNull("size")?.toLongOrNull() ?: 0L,
        )
    }.maxByOrNull { it.version }
}

internal fun latestKritaUpdate(
    json: String, currentVersion: String, repo: String, abi: String, preview: Boolean,
): UpdateInfo? {
    val current = Version.parse(currentVersion) ?: return null
    if (abi !in setOf("arm64-v8a", "x86_64")) return null
    val releases = runCatching { Json.parseToJsonElement(json) as? JsonArray }.getOrNull() ?: return null
    val tagPattern = Regex("""bp-krita-v((?:0|[1-9]\d?)\.(?:0|[1-9]\d?)\.(?:0|[1-9]\d?)(?:-alpha\.(?:0|[1-9]\d{0,2}))?)""")
    return releases.take(100).mapNotNull { item ->
        val release = item as? JsonObject ?: return@mapNotNull null
        if ((release["draft"] as? JsonPrimitive)?.booleanOrNull != false ||
            (release["prerelease"] as? JsonPrimitive)?.booleanOrNull != preview) return@mapNotNull null
        val tag = release.stringOrNull("tag_name") ?: return@mapNotNull null
        val text = tagPattern.matchEntire(tag)?.groupValues?.get(1) ?: return@mapNotNull null
        val version = Version.parse(text) ?: return@mapNotNull null
        if (version <= current || (version.preRelease != null) != preview) return@mapNotNull null
        val name = "boundless-paint-krita-$text-$abi.apk"
        val url = "https://github.com/$repo/releases/download/$tag/$name"
        val asset = (release["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.firstOrNull {
            it.stringOrNull("name") == name && it.stringOrNull("browser_download_url") == url
        } ?: return@mapNotNull null
        val size = asset.stringOrNull("size")?.toLongOrNull() ?: return@mapNotNull null
        if (size !in 1..1_000_000_000L) return@mapNotNull null
        UpdateInfo(version, tag, release.stringOrNull("body").orEmpty(), url, size)
    }.maxByOrNull { it.version }
}

private fun JsonObject.stringOrNull(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
