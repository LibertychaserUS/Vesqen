package io.github.sumirenokai.vesqen.updates

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.UnknownHostException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UpdateTransportTest {
    private val apkUrl = "https://vesqen.sumirenokai.com/app.apk"

    private class Response(url: URL, private val code: Int = 200, private val body: ByteArray = byteArrayOf(),
                           private val location: String? = null, private val length: Long = body.size.toLong()) : HttpURLConnection(url) {
        var closed = false
        override fun connect() = Unit
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun getResponseCode() = code
        override fun getInputStream() = ByteArrayInputStream(body)
        override fun getHeaderField(name: String?) = if (name == "Location") location else null
        override fun getHeaderFieldLong(name: String?, default: Long) = if (name == "Content-Length") length else default
    }

    @Test fun redirectsMustRemainHttpsAndAllConnectionsClose() = runBlocking {
        val response = Response(URL("https://example.org/"), 302, location = "http://example.org/app.apk")
        val transport = HttpsUpdateTransport(allocatableBytes = { Long.MAX_VALUE }) { response }
        try { transport.manifest("https://example.org/"); fail("HTTP downgrade accepted") }
        catch (failure: UpdateOperationException) { assertEquals(UpdateFailure.INVALID_MANIFEST, failure.reason) }
        assertTrue(response.closed)
        assertEquals("", response.getRequestProperty("User-Agent"))
        assertFalse(response.instanceFollowRedirects)
    }

    @Test fun apkDownloadChecksEveryRedirectBeforeConnecting() = runBlocking {
        val github = "https://github.com/Sumire-no-kai/Vesqen/releases/download/v2.0.0/app.apk"
        val cdn = "https://release-assets.githubusercontent.com/app.apk?download=1"
        val unapproved = "https://example.org/app.apk"
        val responses = mutableListOf<Response>()
        val requests = mutableListOf<String>()
        val transport = HttpsUpdateTransport(allocatableBytes = { Long.MAX_VALUE }, allowLocalhost = false) {
            val request = it.toString()
            requests += request
            when (request) {
                github -> Response(it, 302, location = cdn)
                cdn -> Response(it, 307, location = unapproved)
                else -> Response(it, body = byteArrayOf(1))
            }.also(responses::add)
        }
        val directory = Files.createTempDirectory("update-redirect").toFile()
        val file = directory.resolve("app.apk")
        try {
            try { transport.download(github, file) { _, _ -> }; fail("Unapproved APK redirect followed") }
            catch (failure: UpdateOperationException) { assertEquals(UpdateFailure.DOWNLOAD_FAILED, failure.reason) }
            assertEquals(listOf(github, cdn), requests)
            assertTrue(responses.all { it.closed })
            assertFalse(file.exists())
        } finally { directory.deleteRecursively() }
    }

    @Test fun unapprovedInitialApkUrlIsRejectedBeforeConnecting() = runBlocking {
        val directory = Files.createTempDirectory("update-initial-url").toFile()
        val file = directory.resolve("app.apk")
        val transport = HttpsUpdateTransport(allocatableBytes = { Long.MAX_VALUE }, allowLocalhost = false) {
            error("Opened a connection to an unapproved APK host")
        }
        try {
            try { transport.download("https://example.org/app.apk", file) { _, _ -> }; fail("Unapproved APK URL accepted") }
            catch (failure: UpdateOperationException) { assertEquals(UpdateFailure.DOWNLOAD_FAILED, failure.reason) }
            assertFalse(file.exists())
        } finally { directory.deleteRecursively() }
    }

    @Test fun sizeLimitAndTruncatedDownloadAreRejected() = runBlocking {
        val large = Response(URL("https://example.org/"), body = ByteArray(UpdateManifest.MAX_BYTES + 1))
        try { HttpsUpdateTransport(allocatableBytes = { Long.MAX_VALUE }) { large }.manifest("https://example.org/"); fail("Unbounded manifest") }
        catch (failure: UpdateOperationException) { assertEquals(UpdateFailure.INVALID_MANIFEST, failure.reason) }
        assertTrue(large.closed)
        val short = Response(URL(apkUrl), body = byteArrayOf(1), length = 2)
        val file = Files.createTempFile("update-transport", ".apk").toFile()
        try {
            try { HttpsUpdateTransport(allocatableBytes = { Long.MAX_VALUE }) { short }.download(apkUrl, file) { _, _ -> }; fail("Truncated APK") }
            catch (_: IOException) { assertTrue(short.closed) }
        } finally { file.delete() }
    }
    @Test fun httpErrorsAreInvalidManifestsOrFailedDownloadsRatherThanConnectionFailures() = runBlocking {
        val file = Files.createTempFile("update-http", ".apk").toFile()
        try {
            for (code in listOf(204, 403, 404, 500, 503)) {
                val manifest = Response(URL("https://example.org/"), code)
                val transport = HttpsUpdateTransport(allocatableBytes = { Long.MAX_VALUE }) { manifest }
                try { transport.manifest("https://example.org/"); fail("HTTP $code accepted") }
                catch (failure: UpdateOperationException) { assertEquals(UpdateFailure.INVALID_MANIFEST, failure.reason) }
                assertTrue(manifest.closed)
                val download = Response(URL(apkUrl), code)
                try {
                    HttpsUpdateTransport(allocatableBytes = { Long.MAX_VALUE }) { download }
                        .download(apkUrl, file) { _, _ -> }
                    fail("HTTP $code accepted as APK")
                } catch (failure: UpdateOperationException) { assertEquals(UpdateFailure.DOWNLOAD_FAILED, failure.reason) }
                assertTrue(download.closed)
            }
        } finally { file.delete() }
    }

    @Test fun connectionFailureRemainsAnIoFailure() = runBlocking {
        val cause = UnknownHostException("unreachable")
        val transport = HttpsUpdateTransport(allocatableBytes = { Long.MAX_VALUE }) { throw cause }
        try { transport.manifest("https://example.org/"); fail("Connection failure accepted") }
        catch (failure: IOException) { assertSame(cause, failure) }
    }

    @Test fun missingMalformedAndExhaustedRedirectsAreInvalidManifests() = runBlocking {
        for (location in listOf(null, "https://[invalid", "/loop")) {
            val responses = mutableListOf<Response>()
            val transport = HttpsUpdateTransport(allocatableBytes = { Long.MAX_VALUE }) {
                Response(it, 302, location = location).also(responses::add)
            }
            try { transport.manifest("https://example.org/"); fail("Invalid redirect accepted") }
            catch (failure: UpdateOperationException) { assertEquals(UpdateFailure.INVALID_MANIFEST, failure.reason) }
            assertTrue(responses.all { it.closed })
            if (location == "/loop") assertEquals(6, responses.size)
        }
    }

    @Test fun insufficientAllocatableSpaceStopsBeforeWritingAndQueryErrorsRemainStorageFailures() = runBlocking {
        val directory = Files.createTempDirectory("update-space").toFile()
        val file = java.io.File(directory, "update.apk")
        try {
            val response = Response(URL(apkUrl), body = byteArrayOf(1, 2))
            val transport = HttpsUpdateTransport(allocatableBytes = { path ->
                assertEquals(directory, path)
                1L
            }) { response }
            try { transport.download(apkUrl, file) { _, _ -> }; fail("Insufficient space accepted") }
            catch (failure: UpdateOperationException) { assertEquals(UpdateFailure.INSUFFICIENT_STORAGE, failure.reason) }
            assertFalse(file.exists())
            assertTrue(response.closed)
            val queryFailure = IOException("unavailable volume")
            val unavailable = HttpsUpdateTransport(allocatableBytes = { throw queryFailure }) { response }
            try { unavailable.download(apkUrl, file) { _, _ -> }; fail("Unavailable storage accepted") }
            catch (failure: UpdateOperationException) {
                assertEquals(UpdateFailure.STORAGE_UNAVAILABLE, failure.reason)
                assertSame(queryFailure, failure.cause)
            }
            assertFalse(file.exists())
        } finally { directory.deleteRecursively() }
    }

    @Test fun writeFailureRetainsOriginalCauseWhenSpaceQueryAlsoFails() = runBlocking {
        val directory = Files.createTempDirectory("update-write-failure").toFile()
        val queryFailure = IOException("space query failed")
        val response = Response(URL(apkUrl), length = -1)
        try {
            val transport = HttpsUpdateTransport(allocatableBytes = { throw queryFailure }) { response }
            // A directory cannot be opened as the APK output file.
            try { transport.download(apkUrl, directory) { _, _ -> }; fail("Write failure accepted") }
            catch (failure: UpdateOperationException) {
                assertEquals(UpdateFailure.STORAGE_UNAVAILABLE, failure.reason)
                assertTrue(failure.cause is java.io.FileNotFoundException)
                assertSame(queryFailure, failure.cause!!.suppressed.single())
            }
            assertTrue(response.closed)
        } finally { directory.deleteRecursively() }
    }

    /** A server that keeps each read under the read timeout with a byte now and then; a disconnect ends it as a closed socket does. */
    private class TrickleResponse(url: URL, private val length: Long = -1) : HttpURLConnection(url) {
        @Volatile var closed = false
        override fun connect() = Unit
        override fun disconnect() { closed = true }
        override fun usingProxy() = false
        override fun getResponseCode() = 200
        override fun getHeaderField(name: String?): String? = null
        override fun getHeaderFieldLong(name: String?, default: Long) = if (name == "Content-Length" && length > 0) length else default
        override fun getInputStream() = object : InputStream() {
            override fun read(): Int {
                Thread.sleep(20)
                if (closed) throw IOException("Socket closed")
                return ' '.code
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b[off] = read().toByte()
                return 1
            }
        }
    }

    @Test fun aServerThatSendsAByteNowAndThenIsCutOffAtTheDeadline() = runBlocking {
        val manifest = TrickleResponse(URL("https://example.org/"))
        try {
            HttpsUpdateTransport(allocatableBytes = { Long.MAX_VALUE }, responseDeadlineMs = 300) { manifest }.manifest("https://example.org/")
            fail("A trickled version file held the updater")
        } catch (_: IOException) { assertTrue(manifest.closed) }
        // 300 ms for the headers, then 1 ms for the body at the minimum rate given here.
        val download = TrickleResponse(URL(apkUrl), length = 1_000_000)
        val file = Files.createTempFile("update-trickle", ".apk").toFile()
        try {
            HttpsUpdateTransport(allocatableBytes = { Long.MAX_VALUE }, responseDeadlineMs = 300, minimumBytesPerSecond = 1_000_000_000) { download }
                .download(apkUrl, file) { _, _ -> }
            fail("A trickled download held the updater")
        } catch (_: IOException) {
            assertTrue(download.closed)
        } finally { file.delete() }
    }
}
