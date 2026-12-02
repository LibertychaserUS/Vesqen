package io.github.sumirenokai.vesqen.library

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AlbumArtworkCacheLifecycleTest {
    @Test
    fun `ordinary scans preserve cover tints while access changes invalidate them`() {
        val tintRevision = AlbumArtworkLoader.tintCacheRevision.value
        val imageRevision = AlbumArtworkLoader.imageCacheRevision.value

        AlbumArtworkLoader.clearForLibraryRefresh()
        assertEquals(tintRevision, AlbumArtworkLoader.tintCacheRevision.value)
        assertEquals(imageRevision + 1, AlbumArtworkLoader.imageCacheRevision.value)

        AlbumArtworkLoader.clearMemoryCache()
        assertEquals(tintRevision + 1, AlbumArtworkLoader.tintCacheRevision.value)
        assertEquals(imageRevision + 2, AlbumArtworkLoader.imageCacheRevision.value)
    }
}
