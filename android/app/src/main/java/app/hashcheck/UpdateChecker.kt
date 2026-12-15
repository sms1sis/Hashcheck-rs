package app.hashcheck

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * `/releases/latest` redirects to `/releases/tag/<tag>` of the newest release.
 * Reading that redirect needs no API call, so it is not subject to the GitHub
 * API's 60-requests-per-hour-per-IP limit (which shared mobile and VPN
 * addresses hit easily and which answers with HTTP 403).
 */
private const val LATEST_RELEASE_URL = "https://github.com/sms1sis/Hashcheck-rs/releases/latest"
private const val TAG_MARKER = "/releases/tag/"

sealed interface UpdateResult {
    data class Available(val version: String, val url: String) : UpdateResult
    data object UpToDate : UpdateResult
    data class Failed(val reason: String) : UpdateResult
}

/**
 * Ask GitHub which release is the latest. This is the app's only network
 * request, made only when the user chooses "Check for updates".
 */
suspend fun checkForUpdate(installed: String): UpdateResult = withContext(Dispatchers.IO) {
    try {
        val connection = URL(LATEST_RELEASE_URL).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "HEAD"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("User-Agent", "HashCheckerRS")
            when (val code = connection.responseCode) {
                HttpURLConnection.HTTP_MOVED_PERM,
                HttpURLConnection.HTTP_MOVED_TEMP,
                HttpURLConnection.HTTP_SEE_OTHER,
                307,
                308 -> {
                    val location = connection.getHeaderField("Location").orEmpty()
                    val tag = location.substringAfter(TAG_MARKER, "").substringBefore('?')
                    if (tag.isEmpty()) {
                        // Redirected somewhere other than a tag page: no release yet.
                        UpdateResult.Failed("No published release found.")
                    } else {
                        val latest = tag.removePrefix("v")
                        if (isNewer(latest, installed)) {
                            UpdateResult.Available(latest, location)
                        } else {
                            UpdateResult.UpToDate
                        }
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
