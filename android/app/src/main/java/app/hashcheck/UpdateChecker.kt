package app.hashcheck

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val LATEST_RELEASE_API =
    "https://api.github.com/repos/sms1sis/Hashcheck-rs/releases/latest"

sealed interface UpdateResult {
    data class Available(val version: String, val url: String) : UpdateResult
    data object UpToDate : UpdateResult
    data class Failed(val reason: String) : UpdateResult
}

/**
 * Ask GitHub for the latest published release. This is the app's only network
 * request, made only when the user chooses "Check for updates".
 */
suspend fun checkForUpdate(installed: String): UpdateResult = withContext(Dispatchers.IO) {
    try {
        val connection = URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "HashCheckerRS")
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val release = JSONObject(body)
                    val latest = release.getString("tag_name").removePrefix("v")
                    if (isNewer(latest, installed)) {
                        UpdateResult.Available(latest, release.getString("html_url"))
                    } else {
                        UpdateResult.UpToDate
                    }
                }
                HttpURLConnection.HTTP_NOT_FOUND -> UpdateResult.Failed("No published release found.")
                else -> UpdateResult.Failed("GitHub returned error $code. Try again later.")
            }
        } finally {
            connection.disconnect()
        }
    } catch (e: Exception) {
        UpdateResult.Failed("Could not check for updates. Check your internet connection.")
    }
}

/** Compare dotted version numbers, so that 0.10.0 is newer than 0.9.0. */
private fun isNewer(latest: String, installed: String): Boolean {
    fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
    val a = parts(latest)
    val b = parts(installed)
    for (i in 0 until maxOf(a.size, b.size)) {
        val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (difference != 0) return difference > 0
    }
    return false
}
