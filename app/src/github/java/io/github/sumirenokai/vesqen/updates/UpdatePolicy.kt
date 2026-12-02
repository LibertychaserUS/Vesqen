package io.github.sumirenokai.vesqen.updates

import java.net.URI
import java.net.URISyntaxException

internal const val UPDATE_CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L

internal data class UpdatePreferences(
    val automatic: Boolean,
    val skippedVersion: Long? = null,
    val lastSuccess: Long? = null,
    val lastAutomaticAttempt: Long? = null,
)

internal interface UpdatePreferencesStore {
    fun read(): UpdatePreferences
    fun write(value: UpdatePreferences)
}

internal fun automaticCheckDue(now: Long, preferences: UpdatePreferences): Boolean =
    preferences.automatic && listOfNotNull(preferences.lastSuccess, preferences.lastAutomaticAttempt)
        // A stamp more than a day ahead was written while the clock was wrong. Kept, it would stop
        // automatic checks until real time caught up, and users without statistics have no other check.
        .filter { it - now <= UPDATE_CHECK_INTERVAL_MS }
        .all { now > it && now - it > UPDATE_CHECK_INTERVAL_MS }

private fun httpsDownloadUri(value: String): URI? = try {
    URI(value).takeIf {
        it.scheme == "https" && !it.host.isNullOrBlank() && it.rawUserInfo == null && it.rawFragment == null
    }
} catch (_: URISyntaxException) { null }

internal fun isHttpsDownloadUrl(value: String): Boolean = httpsDownloadUri(value) != null

internal fun isAllowedApkUrl(value: String, allowLocalhost: Boolean): Boolean =
    isAllowedApkSource(value, allowLocalhost, allowGitHubAssetHosts = false)

internal fun isAllowedApkDownloadHop(value: String, allowLocalhost: Boolean): Boolean =
    isAllowedApkSource(value, allowLocalhost, allowGitHubAssetHosts = true)

private fun isAllowedApkSource(value: String, allowLocalhost: Boolean, allowGitHubAssetHosts: Boolean): Boolean {
    val uri = httpsDownloadUri(value) ?: return false
    val host = requireNotNull(uri.host).lowercase()
    if (host == "localhost") return allowLocalhost
    if (uri.port != -1 && uri.port != 443) return false
    if (host == "sumirenokai.com" || host.endsWith(".sumirenokai.com")) return true
    return when (host) {
        "github.com" -> isVesqenReleasePath(uri)
        "release-assets.githubusercontent.com", "objects.githubusercontent.com" -> allowGitHubAssetHosts
        else -> false
    }
}

private fun isVesqenReleasePath(uri: URI): Boolean {
    val path = uri.rawPath
    // Reject ambiguous dot segments or separators before comparing the normalized GitHub path.
    if (path.split('/').any { it == ".." } ||
        listOf("%2e", "%2f", "%5c").any { path.contains(it, ignoreCase = true) }
    ) return false
    return uri.normalize().rawPath.startsWith("/Sumire-no-kai/Vesqen/releases/download/", ignoreCase = true)
}

/** The UI renders notes as plain text and consults this before opening a user-selected link. */
fun isAllowedUpdateNotesLink(value: String): Boolean = try {
    val uri = URI(value)
    uri.scheme == "https" && uri.rawUserInfo == null &&
        uri.host?.lowercase() in setOf("vesqen.sumirenokai.com", "github.com")
} catch (_: java.net.URISyntaxException) { false }

internal data class ApkIdentity(val packageName: String, val versionCode: Long, val signers: Set<String>)

internal fun validateApkIdentity(installed: ApkIdentity, archive: ApkIdentity, release: UpdateRelease) {
    when {
        archive.packageName != installed.packageName -> throw UpdateOperationException(UpdateFailure.PACKAGE_MISMATCH)
        archive.versionCode != release.versionCode || archive.versionCode <= installed.versionCode ->
            throw UpdateOperationException(UpdateFailure.VERSION_MISMATCH)
        installed.signers.isEmpty() || archive.signers != installed.signers ->
            throw UpdateOperationException(UpdateFailure.SIGNATURE_MISMATCH)
    }
}

internal class UpdateOperationException(val reason: UpdateFailure, cause: Throwable? = null) :
    Exception(reason.name, cause)
