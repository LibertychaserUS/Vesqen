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
        val before = AlbumArtworkLoader.memoryCacheRevision.value

        AlbumArtworkLoader.clearForLibraryRefresh()
        assertEquals(before, AlbumArtworkLoader.memoryCacheRevision.value)

        AlbumArtworkLoader.clearMemoryCache()
        assertEquals(before + 1, AlbumArtworkLoader.memoryCacheRevision.value)
    }
}
