package io.github.sumirenokai.vesqen.updates

import org.junit.Assert.assertThrows
import org.junit.Test

class UpdateManifestTest {
    private val githubApk = "https://github.com/Sumire-no-kai/Vesqen/releases/download/v2.0.0/app.apk"

    @Test fun `release manifests accept Vesqen GitHub releases and project hosts`() {
        validateUrls(
            githubApk,
            "https://GitHub.com:443/sumire-no-kai/vesqen/releases/download/v2.0.0/app.apk",
            "https://sumirenokai.com/app.apk",
            "https://vesqen.sumirenokai.com/app.apk",
        )
    }

    @Test fun `one unapproved APK URL makes the entire manifest invalid`() {
        assertThrows(IllegalArgumentException::class.java) {
            validateUrls(githubApk, "https://example.org/app.apk")
        }
    }

    @Test fun `GitHub APK entries must point to this repository's release path`() {
        val invalid = listOf(
            "https://github.com/example/Other/releases/download/v2.0.0/app.apk",
            "https://github.com/Sumire-no-kai/Vesqen/releases/tag/v2.0.0",
            "https://github.com:8443/Sumire-no-kai/Vesqen/releases/download/v2.0.0/app.apk",
            "https://github.com/Sumire-no-kai/Vesqen/releases/download/../app.apk",
            "https://github.com/Sumire-no-kai/Vesqen/releases/download/%2E%2E/app.apk",
            "https://github.com/Sumire-no-kai/Vesqen/releases/download/dir%2Fapp.apk",
        )
        for (url in invalid) {
            assertThrows(url, IllegalArgumentException::class.java) { validateUrls(url) }
        }
    }

    @Test fun `host matching uses DNS label boundaries`() {
        for (host in listOf("not-sumirenokai.com", "sumirenokai.com.example.org", "github.com.example.org", "localhost")) {
            assertThrows(host, IllegalArgumentException::class.java) { validateUrls("https://$host/app.apk") }
        }
    }

    @Test fun `project hosts accept only the default HTTPS port`() {
        for (host in listOf("sumirenokai.com", "vesqen.sumirenokai.com")) {
            validateUrls("https://$host:443/app.apk")
            val otherPort = "https://$host:8443/app.apk"
            assertThrows(host, IllegalArgumentException::class.java) { validateUrls(otherPort) }
        }
    }

    @Test fun `GitHub CDN hosts are only valid after a redirect`() {
        for (host in listOf("release-assets.githubusercontent.com", "objects.githubusercontent.com")) {
            assertThrows(host, IllegalArgumentException::class.java) { validateUrls("https://$host/app.apk") }
        }
    }

    private fun validateUrls(vararg urls: String) {
        UpdateManifest.validate(UpdateRelease(
            versionName = "2.0.0",
            versionCode = 1000,
            minimumAndroidApi = 28,
            apkUrls = urls.toList(),
            sha256 = "a".repeat(64),
            releaseNotes = mapOf(UpdateLanguage.ENGLISH to "Updates", UpdateLanguage.SIMPLIFIED_CHINESE to "更新"),
        ), allowLocalhost = false)
    }
}
