package io.github.sumirenokai.vesqen

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Boundaries the compiler cannot see, checked in the production sources. A source set listed here
 * reaches the Play build or the UI; `src/github` is the only one that ships the self-updater.
 */
class SourceBoundaryTest {
    @Test fun `the self-updater and its install permission stay in the GitHub flavor`() {
        // Google Play rejects REQUEST_INSTALL_PACKAGES for a music player and forbids self-updates.
        val violations = sources(SHARED_WITH_PLAY).filterValues { text ->
            INSTALLER_API.containsMatchIn(text) || GITHUB_UPDATER_TYPE.containsMatchIn(text)
        }.keys
        assertEquals("Move these to src/github: $violations", emptySet<String>(), violations)
    }

    @Test fun `the UI reads playback and output state through the controller and telemetry`() {
        // Android and player probes stay behind PlaybackTelemetry and PlaybackController, so the UI
        // shows evidence snapshots with their confidence instead of reading the platform itself.
        val ui = sources(PRODUCTION).filterKeys { "/vesqen/ui/" in it }
        assertTrue("No UI sources found", ui.isNotEmpty())
        val violations = ui.filterValues(PLATFORM_PROBE::containsMatchIn).keys
        assertEquals("Read these through PlaybackTelemetry or PlaybackController: $violations", emptySet<String>(), violations)
    }

    private fun sources(sourceSets: List<String>): Map<String, String> = sourceSets.map { File("src/$it") }
        .filter(File::isDirectory)
        .flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java", "xml") }.toList() }
        .associate { it.invariantSeparatorsPath to it.readText() }

    private companion object {
        val SHARED_WITH_PLAY = listOf("main", "play", "debug", "profile", "deviceTest")
        val PRODUCTION = SHARED_WITH_PLAY + "github"

        val INSTALLER_API = Regex(
            """REQUEST_INSTALL_PACKAGES|\bPackageInstaller\b|canRequestPackageInstalls|ACTION_INSTALL_PACKAGE|application/vnd\.android\.package-archive""",
        )

        /** The GitHub build's updater types; `AppUpdater` and `UpdateRuntime` are the shared seam. */
        val GITHUB_UPDATER_TYPE = Regex(
            """\b(?:class|object|interface)\s+(?:GitHubAppUpdater|GitHubUpdateRuntime|AndroidUpdateInstaller|UpdateInstaller|""" +
                """UpdateInstallActivity|HttpsUpdateTransport|UpdateTransport|UpdateManifest)\b""",
        )

        val PLATFORM_PROBE = Regex("""\b(?:androidx\.media3\.exoplayer|android\.media|android\.hardware\.usb)\.""")
    }
}
