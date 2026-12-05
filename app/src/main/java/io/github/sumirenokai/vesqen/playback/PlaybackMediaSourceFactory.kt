package io.github.sumirenokai.vesqen.playback

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.ExtractorsFactory
import java.util.concurrent.atomic.AtomicReference

@androidx.annotation.OptIn(UnstableApi::class)
internal class PlaybackMediaSourceFactory(
    private val dataSources: DataSource.Factory,
    private val extractors: ExtractorsFactory,
) : MediaSource.Factory {
    private val defaults = DefaultMediaSourceFactory(dataSources, extractors)
    private var loadPolicy: LoadErrorHandlingPolicy = DefaultLoadErrorHandlingPolicy()

    override fun getSupportedTypes(): IntArray = defaults.supportedTypes

    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory = apply {
        defaults.setDrmSessionManagerProvider(provider)
    }

    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory = apply {
        loadPolicy = policy
        defaults.setLoadErrorHandlingPolicy(policy)
    }

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val uri = mediaItem.handoffUri() ?: return defaults.createMediaSource(mediaItem)
        val location = AtomicReference(uri)
        val files = ResolvingDataSource.Factory(dataSources) { spec -> spec.withUri(location.get()) }
        val source = ProgressiveMediaSource.Factory(files, extractors)
            .setLoadErrorHandlingPolicy(loadPolicy)
            .createMediaSource(mediaItem)
        return HandoffMediaSource(source, location)
    }
}

/**
 * A catalog handoff keeps the same file and queue entry. Keep the active period and its open
 * input. A new open reads the latest location even when a seek reuses the old period.
 */
@androidx.annotation.OptIn(UnstableApi::class)
private class HandoffMediaSource(
    source: ProgressiveMediaSource,
    private val location: AtomicReference<Uri>,
) : WrappingMediaSource(source) {
    override fun canUpdateMediaItem(mediaItem: MediaItem): Boolean {
        if (super.canUpdateMediaItem(mediaItem)) return true
        val current = this.mediaItem
        return mediaItem.mediaId == current.mediaId && mediaItem.queueEntryId() == current.queueEntryId() &&
            mediaItem.handoffUri() != null &&
            super.canUpdateMediaItem(mediaItem.buildUpon().setUri(current.localConfiguration?.uri).build())
    }

    override fun updateMediaItem(mediaItem: MediaItem) {
        location.set(checkNotNull(mediaItem.localConfiguration).uri)
        super.updateMediaItem(mediaItem)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun MediaItem.handoffUri(): Uri? {
    val config = localConfiguration ?: return null
    if (mediaMetadata.extras?.getString(PLAYBACK_OCCURRENCE_EXTRA) == null ||
        config.uri.scheme !in setOf("file", "content") ||
        Util.inferContentTypeForUriAndMimeType(config.uri, config.mimeType) != C.CONTENT_TYPE_OTHER ||
        config.drmConfiguration != null || config.adsConfiguration != null || config.subtitleConfigurations.isNotEmpty() ||
        clippingConfiguration != MediaItem.ClippingConfiguration.UNSET
    ) return null
    return config.uri
}
