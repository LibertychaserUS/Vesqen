package io.github.sumirenokai.vesqen

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Boundaries the compiler cannot see, checked in the production sources. Every source set except the
 * GitHub flavor's and the tests' reaches a Play build.
 */
class SourceBoundaryTest {
    @Test fun `GitHub-only features stay out of the source sets the Play build uses`() {
        val shared = sources(sharedWithPlay())
        assertTrue("No shared sources found", shared.keys.any { it.startsWith("src/main/") })
        val violations = GITHUB_ONLY.mapValues { (_, pattern) -> shared.filterValues(pattern::containsMatchIn).keys }
            .filterValues(Set<String>::isNotEmpty)
        assertEquals("Move these to src/github: $violations", emptyMap<String, Set<String>>(), violations)
    }

    @Test fun `no manifest asks for legacy external storage`() {
        // #465: when an update newly asks for it, Android revokes the storage and music permissions,
        // so every 1.x user would open 2.0 to an empty library. Android 10 has no whole-storage scan.
        val manifests = sources(sharedWithPlay() + "github").filterKeys { it.endsWith("AndroidManifest.xml") }
        assertTrue("No manifests found", manifests.keys.any { it.startsWith("src/main/") })
        val violations = manifests.filterValues(LEGACY_STORAGE::containsMatchIn).keys
        assertEquals("Remove requestLegacyExternalStorage (#465): $violations", emptySet<String>(), violations)
    }

    @Test fun `UI code imports no Android media, USB or ExoPlayer API`() {
        // Android and player probes stay behind PlaybackTelemetry and PlaybackController, so the UI
        // shows evidence snapshots with their confidence instead of reading the platform itself.
        val ui = sources(sharedWithPlay() + "github").filterKeys { "/vesqen/ui/" in it }
        assertTrue("No UI sources found", ui.isNotEmpty())
        val violations = ui.filterValues(PLATFORM_PROBE_IMPORT::containsMatchIn).keys
        assertEquals("Read these through PlaybackTelemetry or PlaybackController: $violations", emptySet<String>(), violations)
    }

    private fun sharedWithPlay(): List<String> = File("src").listFiles().orEmpty()
        .filter { it.isDirectory && listOf("github", "test", "androidTest").none(it.name::startsWith) }
        .map(File::getName)

    private fun sources(sourceSets: List<String>): Map<String, String> = sourceSets.map { File("src/$it") }
        .filter(File::isDirectory)
        .flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java", "xml") }.toList() }
        .associate { it.invariantSeparatorsPath to it.readText() }

    private companion object {
        /** What Google Play's policies do not allow in the Play build (docs/VERSIONING.md). */
        val GITHUB_ONLY = mapOf(
            "self-updater" to Regex(
                """REQUEST_INSTALL_PACKAGES|\bPackageInstaller\b|canRequestPackageInstalls|ACTION_INSTALL_PACKAGE|""" +
                    """application/vnd\.android\.package-archive|""" +
                    """\b(?:class|object|interface)\s+(?:GitHubAppUpdater|GitHubUpdateRuntime|AndroidUpdateInstaller|""" +
                    """UpdateInstaller|UpdateInstallActivity|HttpsUpdateTransport|UpdateTransport|UpdateManifest)\b""",
            ),
            "website activation" to Regex(
                """\b(?:class|object|interface)\s+(?:ActivationLinkActivity|ActivationCodeVerifier|ActivationCodeBook|ActivationKeys)\b""",
            ),
            "support payment link" to Regex("""buymeacoffee\.com"""),
            "all-files access" to Regex("""<uses-permission[^>]*MANAGE_EXTERNAL_STORAGE"""),
        )

        val LEGACY_STORAGE = Regex("""requestLegacyExternalStorage\s*=\s*"true"""")

        val PLATFORM_PROBE_IMPORT = Regex(
            """^\s*import\s+(?:androidx\.media3\.exoplayer|android\.media|android\.hardware\.usb)\.""",
            RegexOption.MULTILINE,
        )
    }
}
