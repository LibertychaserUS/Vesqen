package io.github.sumirenokai.vesqen.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sumirenokai.vesqen.R
import io.github.sumirenokai.vesqen.library.AudioTrack
import io.github.sumirenokai.vesqen.library.DSD_CODEC_LABEL
import io.github.sumirenokai.vesqen.library.dsdRateLabel
import io.github.sumirenokai.vesqen.lyrics.TrackLyrics
import io.github.sumirenokai.vesqen.playback.PlaybackOrderMode
import io.github.sumirenokai.vesqen.playback.DirectUsbVolume
import io.github.sumirenokai.vesqen.playback.PlaybackSnapshot
import io.github.sumirenokai.vesqen.playback.UsbOutputMode
import io.github.sumirenokai.vesqen.playback.UsbOutputPhase
import io.github.sumirenokai.vesqen.telemetry.PlaybackTelemetry
import io.github.sumirenokai.vesqen.telemetry.TelemetryEvidence
import io.github.sumirenokai.vesqen.telemetry.TelemetryMetric
import io.github.sumirenokai.vesqen.telemetry.TelemetryMetricCatalog
import io.github.sumirenokai.vesqen.telemetry.TelemetryMetricId
import io.github.sumirenokai.vesqen.telemetry.TelemetryMetricSelection
import io.github.sumirenokai.vesqen.telemetry.TelemetryObservation
import io.github.sumirenokai.vesqen.telemetry.TelemetryReading
import io.github.sumirenokai.vesqen.ui.chain.OutputRouteKind
import io.github.sumirenokai.vesqen.ui.chain.bluetoothCodecNeedsPermission
import io.github.sumirenokai.vesqen.ui.chain.bluetoothCodecSummary
import io.github.sumirenokai.vesqen.ui.chain.bluetoothCodecUnavailableText
import io.github.sumirenokai.vesqen.ui.chain.formatTelemetryReading
import io.github.sumirenokai.vesqen.ui.chain.outputRoute
import io.github.sumirenokai.vesqen.ui.chain.telemetryConfidenceLabel
import io.github.sumirenokai.vesqen.ui.components.AlbumArtwork
import io.github.sumirenokai.vesqen.ui.components.BluetoothCodecPermissionButton
import io.github.sumirenokai.vesqen.ui.components.ConfirmDestructiveDialog
import io.github.sumirenokai.vesqen.ui.components.OutputStatusChip
import io.github.sumirenokai.vesqen.ui.components.PlaybackControls
import io.github.sumirenokai.vesqen.ui.components.QueueSheet
import io.github.sumirenokai.vesqen.ui.components.ScrollableDialogBody
import io.github.sumirenokai.vesqen.ui.components.TrackDetailsSheet
import io.github.sumirenokai.vesqen.ui.components.outputDeclarationLabel
import io.github.sumirenokai.vesqen.ui.components.rememberAlbumBackground
import io.github.sumirenokai.vesqen.ui.formatDuration
import io.github.sumirenokai.vesqen.ui.theme.LocalVesqenColors
import io.github.sumirenokai.vesqen.ui.theme.VesqenDataStyle
import io.github.sumirenokai.vesqen.ui.theme.VesqenMotionPolicy
import io.github.sumirenokai.vesqen.ui.theme.VesqenRadii
import io.github.sumirenokai.vesqen.ui.theme.VesqenSpacing
import io.github.sumirenokai.vesqen.ui.theme.serif
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch

private val PaperEasing = CubicBezierEasing(.22f, 1f, .36f, 1f)
private const val COVER_MAX_DP = 360

/** Liner-note rows reuse the Chain core metrics, observed only while the notes are open. */
private val NotesMetricIds = setOf(
    TelemetryMetricCatalog.SOURCE_CODEC_LABEL,
    TelemetryMetricCatalog.SOURCE_BIT_DEPTH,
    TelemetryMetricCatalog.SOURCE_SAMPLE_RATE,
    TelemetryMetricCatalog.SOURCE_AVERAGE_BITRATE,
    TelemetryMetricCatalog.PLAYBACK_AUDIO_TRACK_ENCODING,
    TelemetryMetricCatalog.PLAYBACK_AUDIO_TRACK_SAMPLE_RATE,
    TelemetryMetricCatalog.ROUTE_SELECTED_SYSTEM_NAME,
    TelemetryMetricCatalog.ROUTE_SELECTED_SYSTEM_TYPE,
    TelemetryMetricCatalog.ROUTE_ANTICIPATED_TYPE,
    TelemetryMetricCatalog.ROUTE_BLUETOOTH_CODEC,
    TelemetryMetricCatalog.ROUTE_BLUETOOTH_CONFIGURATION,
    TelemetryMetricCatalog.ROUTE_BLUETOOTH_CONFIGURED_BITRATE,
    TelemetryMetricCatalog.PLAYBACK_UNDERRUN_COUNT,
    // Vesqen's own USB output (local only): what it sends the DAC and the engine's underruns.
    TelemetryMetricCatalog.USB_DIRECT_WIRE_BIT_DEPTH,
    TelemetryMetricCatalog.USB_DIRECT_WIRE_SAMPLE_RATE,
    TelemetryMetricCatalog.USB_DIRECT_UNDERRUNS,
)

@Immutable
private data class NowTrackPresentation(
    val trackId: Long?,
    val title: String,
    val artist: String,
    val album: String,
    val artworkTrack: AudioTrack?,
    val animationIdentity: NowTrackAnimationIdentity,
)

/**
 * The Now transitions target [NowTrackAnimationIdentity] alone. Given a new target under an
 * unchanged content key, AnimatedContent rewrites its visible list on every recomposition until
 * the transition settles, and a stopped activity pauses animations, so during background playback
 * a play count update recomposed the screen on every frame (#51). The content reads its
 * presentation here instead: the current track follows catalog updates, and a track that is
 * fading out keeps the last presentation it showed.
 */
@Composable
private fun shownPresentation(
    identity: NowTrackAnimationIdentity,
    latest: State<NowTrackPresentation>,
): NowTrackPresentation {
    val shown = remember { ShownPresentation(latest.value) }
    latest.value.takeIf { it.animationIdentity == identity }?.let { shown.value = it }
    return shown.value
}

/** A plain holder: keeping the last value must not invalidate the composition that reads it. */
private class ShownPresentation(var value: NowTrackPresentation)

/**
 * Track-change motion follows listening/artwork identity, not mutable catalog annotations.
 * Favorites and listening history live on [AudioTrack], but neither changes what the listener is
 * hearing or the bitmap being shown, so they must not restart the full-player transitions.
 */
@Immutable
internal data class NowTrackAnimationIdentity(
    val trackId: Long?,
    val artwork: NowArtworkIdentity?,
)

@Immutable
internal data class NowArtworkIdentity(
    val contentUri: String,
    val albumArtworkUri: String?,
    val dateModifiedSeconds: Long,
    val artworkRevision: Long,
)

internal fun nowTrackAnimationIdentity(
    trackId: Long?,
    artworkTrack: AudioTrack?,
): NowTrackAnimationIdentity = NowTrackAnimationIdentity(
    trackId = trackId,
    artwork = artworkTrack?.let { track ->
        NowArtworkIdentity(
            contentUri = track.contentUri,
            albumArtworkUri = track.albumArtworkUri,
            dateModifiedSeconds = track.dateModifiedSeconds,
            artworkRevision = track.artworkRevision,
        )
    },
)

/**
 * Portrait sizing for Now. The page never scrolls (PRD F3): the cover takes what is left after
 * identity, progress, transport, the volume bar when there is one, and the liner-notes header, up to the content width and at most
 * 360 dp, and shrinks to at most 164 dp while the notes are open (B spec §4.2). A cover under 64 dp
 * is dropped rather than squeezed. Compact mode is for short windows and very large text. Height
 * the cover cannot use is shared above and below it, so the controls sit at the bottom.
 */
internal data class NowPortraitLayout(
    val artwork: Dp,
    val notesArtwork: Dp,
    val compact: Boolean,
)

internal fun nowPortraitLayout(height: Dp, width: Dp, fontScale: Float, volumeBar: Boolean = false): NowPortraitLayout {
    // The own USB output's volume bar is one more fixed row under the transport.
    val volumeRow = if (volumeBar) DirectUsbVolumeBarHeight.value else 0f
    val roomy = 236f + 78f * fontScale + maxOf(56f, 46f * fontScale) + volumeRow
    val compact = height.value < roomy + 64f
    // Measured on the compact page (2026-11-10): its rows need 228 + 52 x font scale. The earlier sum was
    // about 25 dp short at normal text, which squeezed the liner-notes row under a cover.
    val compactRows = maxOf(164f + 43f * fontScale + maxOf(48f, 40f * fontScale), 228f + 52f * fontScale)
    val fixed = if (compact) compactRows + volumeRow else roomy
    val available = height.value - fixed
    // Budget the three evidence rows and the claim chip; the rest of the open notes scrolls.
    val notesContent = 3 * maxOf(42f, 38f * fontScale) + 60f * fontScale
    val artwork = if (available >= 64f) minOf(available, width.value, COVER_MAX_DP.toFloat()) else 0f
    val notesArtwork = (available - notesContent).let { room -> if (room >= 96f) room.coerceAtMost(164f) else 0f }
    return NowPortraitLayout(artwork.dp, notesArtwork.dp, compact)
}

/** "FLAC 24/96" style file summary from catalog metadata; null when the file reports nothing. */
internal fun nowFormatSummary(track: AudioTrack?): String? {
    val codec = track?.codec?.takeIf(String::isNotBlank) ?: return null
    // #249: DSD is named by its rate multiple (DSD64), as releases label it, not by its 1-bit depth and MHz rate.
    if (codec == DSD_CODEC_LABEL) return dsdRateLabel(track.sampleRateHz?.toLong())
    val depth = track.bitDepth?.takeIf { it > 0 }
    val rate = track.sampleRateHz?.takeIf { it > 0 }?.let { hz ->
        if (hz % 1_000 == 0) "${hz / 1_000}" else String.format(Locale.ROOT, "%.1f", hz / 1_000.0)
    }
    return when {
        depth != null && rate != null -> "$codec $depth/$rate"
        rate != null -> "$codec $rate kHz"
        else -> codec
    }
}

@Composable
fun NowScreen(
    snapshot: PlaybackSnapshot,
    currentTrack: AudioTrack?,
    artworkTrack: AudioTrack?,
    onBackToLibrary: () -> Unit,
    onOpenChain: () -> Unit,
    onCyclePlaybackOrder: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPreviousFolder: () -> Unit = {},
    onNextFolder: () -> Unit = {},
    /** Seeks the given queue entry; the seek is dropped if another entry plays by then (#216). */
    onSeek: (positionMs: Long, queueEntryId: String?) -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onRemoveQueueItem: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onClearQueue: () -> Unit,
    onToggleOrientation: () -> Unit,
    showOrientationToggle: Boolean,
    isLandscape: Boolean,
    motionPolicy: VesqenMotionPolicy,
    modifier: Modifier = Modifier,
    playbackTelemetry: PlaybackTelemetry? = null,
    onToggleFavorite: (Long, Boolean) -> Unit = { _, _ -> },
    onSetUsbOutputMode: (UsbOutputMode) -> Unit = {},
    onExplainStrictUsbUnavailable: () -> Unit = {},
    onOpenAudioOutput: () -> Unit = {},
    lyrics: NowLyricsState = NowLyricsState(),
    loadLyrics: suspend (AudioTrack) -> TrackLyrics = { TrackLyrics.None(folderHint = false) },
    onToggleLyrics: () -> Unit = {},
    onImportLyrics: (AudioTrack) -> Unit = {},
    onRemoveLyrics: (Long) -> Unit = {},
    playbackPosition: State<Long>? = null,
) {
    if (!snapshot.hasActiveTrack) {
        NowEmbeddedEmptyState(modifier = modifier)
        return
    }

    // Keep the position state unread here so playback ticks stay in the controls that need it.
    val position = playbackPosition ?: rememberUpdatedState(snapshot.positionMs)

    // Null unless Vesqen's own USB output holds a DAC (D4).
    val usbVolumeControl = LocalDirectUsbVolume.current
    val fixedVolume = usbVolumeControl?.fixedOutput?.collectAsStateWithLifecycle()?.value == true
    val usbVolume = usbVolumeControl?.state?.collectAsStateWithLifecycle()?.value
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var showQueue by rememberSaveable { mutableStateOf(false) }
    var showOutputMode by rememberSaveable { mutableStateOf(false) }
    var notesOpen by rememberSaveable { mutableStateOf(false) }
    // The track the remove confirmation was opened for; playback may move on while it is open.
    var removeLyricsTrackId by rememberSaveable { mutableStateOf<Long?>(null) }
    // Read only while the lyrics or the track details show them (owner decision 12).
    val trackLyrics = rememberTrackLyrics(currentTrack?.takeIf { lyrics.shown || showDetails }, lyrics, loadLyrics)
    val hasImportedLyrics = currentTrack != null && currentTrack.id in lyrics.imported.trackIds
    val trackPresentation = NowTrackPresentation(
        trackId = snapshot.trackId,
        title = snapshot.title,
        artist = snapshot.artist,
        album = snapshot.album,
        artworkTrack = artworkTrack,
        animationIdentity = nowTrackAnimationIdentity(snapshot.trackId, artworkTrack),
    )
    val playbackOrderMode = snapshot.playbackOrderMode
    val playbackOrderFeedbackText = stringResource(
        R.string.playback_order_changed,
        playbackOrderStateLabel(playbackOrderMode),
    )
    var requestedPlaybackOrderMode by remember { mutableStateOf<PlaybackOrderMode?>(null) }
    var playbackOrderFeedback by remember { mutableStateOf<String?>(null) }

    // Controller updates are asynchronous. Announce the applied state only after Media3 has
    // returned a different mode, rather than predicting that a request will succeed.
    LaunchedEffect(playbackOrderMode, requestedPlaybackOrderMode) {
        val requestedMode = requestedPlaybackOrderMode
        if (requestedMode != null && requestedMode != playbackOrderMode) {
            playbackOrderFeedback = playbackOrderFeedbackText
            requestedPlaybackOrderMode = null
        }
    }
    LaunchedEffect(playbackOrderFeedback) {
        val feedback = playbackOrderFeedback ?: return@LaunchedEffect
        delay(1_500)
        if (playbackOrderFeedback == feedback) playbackOrderFeedback = null
    }
    val requestPlaybackOrder = {
        requestedPlaybackOrderMode = playbackOrderMode
        onCyclePlaybackOrder()
    }
    LaunchedEffect(currentTrack) {
        if (currentTrack == null) showDetails = false
    }
    LaunchedEffect(currentTrack?.id) {
        if (removeLyricsTrackId != currentTrack?.id) removeLyricsTrackId = null
    }
    BackHandler(enabled = showDetails || notesOpen) {
        if (showDetails) showDetails = false else notesOpen = false
    }

    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val background = rememberAlbumBackground(artworkTrack, dark, motionPolicy)
    NowSystemBars(immersive = isLandscape, lightBars = !dark)

    val actions = NowActions(
        onBack = onBackToLibrary,
        onOpenQueue = { showQueue = true },
        onOpenDetails = { if (currentTrack != null) showDetails = true },
        canOpenDetails = currentTrack != null,
        onOpenOutputMode = { showOutputMode = true },
        onOpenChain = onOpenChain,
        onToggleOrientation = onToggleOrientation,
        showOrientationToggle = showOrientationToggle,
        onToggleNotes = { notesOpen = !notesOpen },
        onCyclePlaybackOrder = requestPlaybackOrder,
        onPrevious = onPrevious,
        onPlayPause = onPlayPause,
        onNext = onNext,
        canSkipPreviousFolder = snapshot.canSkipPreviousFolder,
        canSkipNextFolder = snapshot.canSkipNextFolder,
        onPreviousFolder = onPreviousFolder,
        onNextFolder = onNextFolder,
        onSeek = onSeek,
        onToggleFavorite = onToggleFavorite,
        lyricsShown = lyrics.shown,
        onToggleLyrics = onToggleLyrics,
        onImportLyrics = currentTrack?.let { track -> { onImportLyrics(track) } },
        onRemoveLyrics = currentTrack?.takeIf { hasImportedLyrics }?.let { track -> { removeLyricsTrackId = track.id } },
    )

    Surface(
        modifier = modifier
            .fillMaxSize()
            .testTag("vesqen.now.focus-surface"),
        color = background,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            if (isLandscape && maxWidth > maxHeight) {
                NowLandscapePage(
                    snapshot = snapshot,
                    playbackPosition = position,
                    currentTrack = currentTrack,
                    presentation = trackPresentation,
                    trackLyrics = trackLyrics,
                    notesOpen = notesOpen,
                    telemetry = playbackTelemetry,
                    motionPolicy = motionPolicy,
                    actions = actions,
                    height = maxHeight,
                    usbVolume = usbVolume,
                    fixedVolume = fixedVolume,
                    onSetUsbVolume = usbVolumeControl?.let { it::set } ?: {},
                )
            } else {
                NowPortraitPage(
                    snapshot = snapshot,
                    playbackPosition = position,
                    currentTrack = currentTrack,
                    presentation = trackPresentation,
                    trackLyrics = trackLyrics,
                    notesOpen = notesOpen,
                    telemetry = playbackTelemetry,
                    motionPolicy = motionPolicy,
                    actions = actions,
                    usbVolume = usbVolume,
                    fixedVolume = fixedVolume,
                    onSetUsbVolume = usbVolumeControl?.let { it::set } ?: {},
                )
            }
            PlaybackOrderFeedback(
                text = playbackOrderFeedback,
                motionPolicy = motionPolicy,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 56.dp),
            )
        }
    }

    if (showOutputMode) {
        OutputModeDialog(
            snapshot = snapshot,
            onSetUsbOutputMode = onSetUsbOutputMode,
            onExplainStrictUsbUnavailable = onExplainStrictUsbUnavailable,
            onDismiss = { showOutputMode = false },
            onOpenAudioOutput = {
                showOutputMode = false
                onOpenAudioOutput()
            },
        )
    }
    if (showDetails && currentTrack != null) {
        TrackDetailsSheet(
            track = currentTrack,
            onToggleFavorite = { onToggleFavorite(currentTrack.id, !currentTrack.isFavorite) },
            onDismiss = { showDetails = false },
            // The track is already playing; "Play" would replace the queue with the whole library.
            onPlay = null,
            lyrics = trackLyrics,
            // The sheet closes first, as in the Library, so the import's result is not hidden behind it.
            onImportLyrics = actions.onImportLyrics?.let { importLyrics ->
                {
                    showDetails = false
                    importLyrics()
                }
            },
            onRemoveLyrics = actions.onRemoveLyrics?.let { removeLyrics ->
                {
                    showDetails = false
                    removeLyrics()
                }
            },
        )
    }
    removeLyricsTrackId?.let { trackId ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.lyrics_remove_confirm_title),
            body = stringResource(R.string.lyrics_remove_confirm_body),
            confirmLabel = stringResource(R.string.lyrics_remove_confirm_action),
            onConfirm = {
                removeLyricsTrackId = null
                onRemoveLyrics(trackId)
            },
            onDismiss = { removeLyricsTrackId = null },
            tag = "vesqen.now.remove-lyrics-confirm",
        )
    }
    if (showQueue) {
        QueueSheet(
            snapshot = snapshot,
            onDismiss = { showQueue = false },
            onPlayItem = onPlayQueueIndex,
            onRemoveItem = onRemoveQueueItem,
            onMoveItem = onMoveQueueItem,
            onClearQueue = onClearQueue,
        )
    }
}

private class NowActions(
    val onBack: () -> Unit,
    val onOpenQueue: () -> Unit,
    val onOpenDetails: () -> Unit,
    val canOpenDetails: Boolean,
    val onOpenOutputMode: () -> Unit,
    val onOpenChain: () -> Unit,
    val onToggleOrientation: () -> Unit,
    val showOrientationToggle: Boolean,
    val onToggleNotes: () -> Unit,
    val onCyclePlaybackOrder: () -> Unit,
    val onPrevious: () -> Unit,
    val onPlayPause: () -> Unit,
    val onNext: () -> Unit,
    val canSkipPreviousFolder: Boolean,
    val canSkipNextFolder: Boolean,
    val onPreviousFolder: () -> Unit,
    val onNextFolder: () -> Unit,
    val onSeek: (positionMs: Long, queueEntryId: String?) -> Unit,
    val onToggleFavorite: (Long, Boolean) -> Unit,
    val lyricsShown: Boolean,
    val onToggleLyrics: () -> Unit,
    /** Null until the catalog lists the playing track (#169). */
    val onImportLyrics: (() -> Unit)?,
    /** Only for lyrics the listener imported; it asks first. */
    val onRemoveLyrics: (() -> Unit)?,
)

@Composable
private fun FixedUsbVolumeLabel() {
    Text(
        stringResource(R.string.usb_fixed_volume_label),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("vesqen.usb-volume.fixed"),
    )
}

@Composable
private fun NowPortraitPage(
    snapshot: PlaybackSnapshot,
    playbackPosition: State<Long>,
    currentTrack: AudioTrack?,
    presentation: NowTrackPresentation,
    trackLyrics: TrackLyrics?,
    notesOpen: Boolean,
    telemetry: PlaybackTelemetry?,
    motionPolicy: VesqenMotionPolicy,
    actions: NowActions,
    usbVolume: DirectUsbVolume?,
    fixedVolume: Boolean,
    onSetUsbVolume: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("vesqen.now.player-page"),
    ) {
        NowTopBar(snapshot = snapshot, actions = actions, isLandscape = false)
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .padding(horizontal = VesqenSpacing.lg),
        ) {
            val layout = nowPortraitLayout(maxHeight, maxWidth, LocalDensity.current.fontScale, volumeBar = usbVolume != null || fixedVolume)
            val artworkSize by animateDpAsState(
                targetValue = if (notesOpen) layout.notesArtwork else layout.artwork,
                animationSpec = tween(motionPolicy.notesExpandMillis, easing = PaperEasing),
                label = "vesqen.now.cover-size",
            )
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(VesqenSpacing.xs))
                if (actions.lyricsShown) {
                    // Closed notes are not composed, so the lyrics can take the whole stage by
                    // weight. Open notes are measured first and would squeeze a weighted pane to
                    // nothing, so it takes the cover's open size, and like the cover it is left out
                    // when that size is too small.
                    val pane = @Composable { stage: Modifier ->
                        NowLyricsPane(
                            lyrics = trackLyrics,
                            playbackPosition = playbackPosition,
                            durationMs = snapshot.durationMs,
                            isPlaying = snapshot.isPlaying,
                            canSeek = snapshot.isControllerReady,
                            motionPolicy = motionPolicy,
                            onSeek = { actions.onSeek(it, snapshot.queueEntryId) },
                            onImportLyrics = actions.onImportLyrics,
                            onShowCover = actions.onToggleLyrics,
                            modifier = stage.fillMaxWidth(),
                        )
                    }
                    when {
                        !notesOpen && layout.artwork > 0.dp -> pane(Modifier.weight(1f))
                        notesOpen && artworkSize > 0.dp -> {
                            Spacer(Modifier.weight(1f).fillMaxWidth().stageTap(actions.onToggleLyrics))
                            pane(Modifier.height(artworkSize))
                            Spacer(Modifier.weight(1f).fillMaxWidth().stageTap(actions.onToggleLyrics))
                        }
                        else -> Spacer(Modifier.weight(1f))
                    }
                } else {
                    // Tall phones have height the cover cannot use; share it around the cover so the
                    // controls and the liner notes sit at the bottom instead of leaving a gap there.
                    val stageTap = if (artworkSize > 0.dp) Modifier.stageTap(actions.onToggleLyrics) else Modifier
                    Spacer(Modifier.weight(1f).fillMaxWidth().then(stageTap))
                    if (artworkSize > 0.dp) {
                        Box(Modifier.fillMaxWidth().then(stageTap), contentAlignment = Alignment.Center) {
                            NowCover(
                                presentation = presentation,
                                size = artworkSize,
                                showsPauseAction = snapshot.showsPauseAction,
                                motionPolicy = motionPolicy,
                                onClick = actions.onToggleLyrics,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f).fillMaxWidth().then(stageTap))
                }
                NowTrackIdentity(
                    presentation = presentation,
                    isControllerReady = snapshot.isControllerReady,
                    compact = layout.compact,
                    motionPolicy = motionPolicy,
                    modifier = Modifier.padding(top = if (layout.compact) VesqenSpacing.sm else 22.dp),
                )
                PlaybackProgress(
                    snapshot = snapshot,
                    playbackPosition = playbackPosition,
                    onSeek = actions.onSeek,
                    modifier = Modifier.padding(top = VesqenSpacing.sm),
                )
                NowTransport(
                    snapshot = snapshot,
                    currentTrack = currentTrack,
                    actions = actions,
                    motionPolicy = motionPolicy,
                    modifier = Modifier.padding(top = VesqenSpacing.xs),
                )
                if (usbVolume != null) DirectUsbVolumeBar(usbVolume, onSetUsbVolume)
                else if (fixedVolume) FixedUsbVolumeLabel()
                NowLinerNotes(
                    snapshot = snapshot,
                    currentTrack = currentTrack,
                    open = notesOpen,
                    telemetry = telemetry,
                    motionPolicy = motionPolicy,
                    actions = actions,
                    modifier = Modifier.padding(top = if (layout.compact) VesqenSpacing.xs else VesqenSpacing.md),
                )
            }
        }
    }
}

private val LANDSCAPE_VOLUME_BAR_MIN_HEIGHT = 360.dp

/** Landscape keeps the cover beside the controls; open notes take the cover's place. */
@Composable
private fun NowLandscapePage(
    snapshot: PlaybackSnapshot,
    playbackPosition: State<Long>,
    currentTrack: AudioTrack?,
    presentation: NowTrackPresentation,
    trackLyrics: TrackLyrics?,
    notesOpen: Boolean,
    telemetry: PlaybackTelemetry?,
    motionPolicy: VesqenMotionPolicy,
    actions: NowActions,
    height: Dp,
    usbVolume: DirectUsbVolume?,
    fixedVolume: Boolean,
    onSetUsbVolume: (Int) -> Unit,
) {
    val compressed = LocalDensity.current.fontScale >= 1.5f || height < 320.dp
    // A short landscape window has no room for one more row; the volume keys still change the level.
    val volumeBar = usbVolume?.takeIf { !compressed && height >= LANDSCAPE_VOLUME_BAR_MIN_HEIGHT }
    Row(
        modifier = Modifier
            .fillMaxSize()
            .testTag("vesqen.now.landscape-player"),
    ) {
      Row(Modifier.fillMaxSize().testTag("vesqen.now.player-page")) {
        BoxWithConstraints(
            modifier = Modifier
                .weight(.43f)
                .fillMaxHeight()
                .then(if (notesOpen || actions.lyricsShown) Modifier else Modifier.stageTap(actions.onToggleLyrics))
                .padding(VesqenSpacing.lg),
            contentAlignment = Alignment.Center,
        ) {
            // Open notes take the left pane over the lyrics; closing them brings the lyrics back.
            if (notesOpen) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    NowLinerNotesBody(snapshot, currentTrack, telemetry, actions)
                }
            } else if (actions.lyricsShown) {
                NowLyricsPane(
                    lyrics = trackLyrics,
                    playbackPosition = playbackPosition,
                    durationMs = snapshot.durationMs,
                    isPlaying = snapshot.isPlaying,
                    canSeek = snapshot.isControllerReady,
                    motionPolicy = motionPolicy,
                    onSeek = { actions.onSeek(it, snapshot.queueEntryId) },
                    onImportLyrics = actions.onImportLyrics,
                    onShowCover = actions.onToggleLyrics,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                NowCover(
                    presentation = presentation,
                    size = minOf(maxWidth, maxHeight, COVER_MAX_DP.dp),
                    showsPauseAction = snapshot.showsPauseAction,
                    motionPolicy = motionPolicy,
                    onClick = actions.onToggleLyrics,
                )
            }
        }
        Column(
            modifier = Modifier
                .weight(.57f)
                .fillMaxHeight()
                .padding(end = VesqenSpacing.lg, bottom = VesqenSpacing.xs)
                .testTag("vesqen.now.landscape-controls"),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            NowTopBar(snapshot = snapshot, actions = actions, isLandscape = true)
            NowTrackIdentity(
                presentation = presentation,
                isControllerReady = snapshot.isControllerReady,
                compact = true,
                motionPolicy = motionPolicy,
                showArtist = !compressed,
            )
            Spacer(Modifier.weight(1f))
            PlaybackProgress(snapshot = snapshot, playbackPosition = playbackPosition, onSeek = actions.onSeek)
            NowTransport(
                snapshot = snapshot,
                currentTrack = currentTrack,
                actions = actions,
                motionPolicy = motionPolicy,
                modifier = Modifier.widthIn(max = 400.dp),
            )
            if (volumeBar != null) DirectUsbVolumeBar(volumeBar, onSetUsbVolume, Modifier.widthIn(max = 400.dp))
            else if (fixedVolume) FixedUsbVolumeLabel()
            NowLinerNotesHeader(
                currentTrack = currentTrack,
                snapshot = snapshot,
                open = notesOpen,
                compact = true,
                motionPolicy = motionPolicy,
                onToggle = actions.onToggleNotes,
            )
        }
      }
    }
}

@Composable
private fun NowTopBar(
    snapshot: PlaybackSnapshot,
    actions: NowActions,
    isLandscape: Boolean,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = if (isLandscape) 0.dp else VesqenSpacing.xs),
    ) {
        Row(modifier = Modifier.align(Alignment.CenterStart)) {
            IconButton(
                onClick = actions.onBack,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("vesqen.now.back"),
            ) {
                Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.collapse_player))
            }
        }
        // Landscape gives the title row's height to the controls; the page header stays portrait-only.
        if (!isLandscape) Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 96.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.destination_now),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            snapshot.queuePosition?.let { position ->
                Text(
                    text = stringResource(R.string.queue_position, position, snapshot.queueSize),
                    style = VesqenDataStyle.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        Row(modifier = Modifier.align(Alignment.CenterEnd)) {
            IconButton(
                onClick = actions.onOpenQueue,
                modifier = Modifier.size(48.dp).testTag("vesqen.now.queue"),
            ) {
                Icon(Icons.AutoMirrored.Filled.QueueMusic, stringResource(R.string.queue))
            }
            NowMoreMenu(actions = actions, isLandscape = isLandscape)
        }
    }
}

/** Lyrics import and removal, track information and, on a phone that can rotate, the orientation (#169). */
@Composable
private fun NowMoreMenu(actions: NowActions, isLandscape: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.size(48.dp).testTag("vesqen.now.more"),
        ) {
            Icon(Icons.Filled.MoreVert, stringResource(R.string.now_more_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (actions.canSkipPreviousFolder || actions.canSkipNextFolder) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.folder_previous)) },
                    enabled = actions.canSkipPreviousFolder,
                    onClick = { expanded = false; actions.onPreviousFolder() },
                    modifier = Modifier.testTag("vesqen.now.previous-folder"),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.folder_next)) },
                    enabled = actions.canSkipNextFolder,
                    onClick = { expanded = false; actions.onNextFolder() },
                    modifier = Modifier.testTag("vesqen.now.next-folder"),
                )
            }

            // #209: the switch for accessibility services and keyboards, which cannot use the tap.
            DropdownMenuItem(
                text = { Text(stringResource(if (actions.lyricsShown) R.string.lyrics_show_cover else R.string.lyrics_show)) },
                leadingIcon = { Icon(Icons.Filled.Lyrics, null) },
                onClick = { expanded = false; actions.onToggleLyrics() },
                modifier = Modifier.testTag("vesqen.now.toggle-lyrics"),
            )
            actions.onImportLyrics?.let { importLyrics ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.lyrics_import)) },
                    leadingIcon = { Icon(Icons.Filled.FileOpen, null) },
                    onClick = { expanded = false; importLyrics() },
                    modifier = Modifier.testTag("vesqen.now.import-lyrics"),
                )
            }
            actions.onRemoveLyrics?.let { removeLyrics ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.lyrics_remove)) },
                    leadingIcon = { Icon(Icons.Filled.Delete, null) },
                    onClick = { expanded = false; removeLyrics() },
                    modifier = Modifier.testTag("vesqen.now.remove-lyrics"),
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.track_information)) },
                leadingIcon = { Icon(Icons.Filled.Info, null) },
                onClick = { expanded = false; actions.onOpenDetails() },
                enabled = actions.canOpenDetails,
                modifier = Modifier.testTag("vesqen.now.more.info"),
            )
            if (actions.showOrientationToggle) {
                DropdownMenuItem(
                    text = {
                        Text(stringResource(if (isLandscape) R.string.switch_to_portrait else R.string.switch_to_landscape))
                    },
                    leadingIcon = { Icon(Icons.Filled.ScreenRotation, null) },
                    onClick = { expanded = false; actions.onToggleOrientation() },
                    modifier = Modifier.testTag("vesqen.now.orientation-toggle"),
                )
            }
        }
    }
}

/** The empty stage around the cover or lyrics: a tap here counts as one on them, and it has nothing to read (#209). */
private fun Modifier.stageTap(onTap: () -> Unit): Modifier = pointerInput(onTap) { detectTapGestures(onTap = { onTap() }) }

@Composable
private fun NowCover(
    presentation: NowTrackPresentation,
    size: Dp,
    showsPauseAction: Boolean,
    motionPolicy: VesqenMotionPolicy,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(VesqenRadii.album)
    val shadowColor = LocalVesqenColors.current.shadow
    // The cover settles when playback pauses and returns to full presence on play: a one-shot
    // state change, not a decorative loop. It follows the play button, since the player also stops
    // playing for a moment after every seek, which is no pause.
    val playScale by animateFloatAsState(
        targetValue = if (motionPolicy.reduceMotion || showsPauseAction) 1f else .95f,
        animationSpec = tween(if (motionPolicy.reduceMotion) 0 else 220, easing = PaperEasing),
        label = "vesqen.now.artwork-play-state",
    )
    val latest = rememberUpdatedState(presentation)
    val showLyrics = stringResource(R.string.lyrics_show)
    // Tapping the cover shows the lyrics (#209). The handler and the stage tag sit
    // outside the cover change, which holds two covers while one track's gives way to the next;
    // the button merges what is inside it, so a tag there would not be found.
    Box(
        modifier = Modifier
            .size(size)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = showLyrics,
                onClick = onClick,
            )
            .semantics { contentDescription = showLyrics }
            .testTag("vesqen.now.artwork-stage"),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = presentation.animationIdentity,
            transitionSpec = {
                if (motionPolicy.reduceMotion) {
                    fadeIn(tween(motionPolicy.coverChangeMillis)) togetherWith fadeOut(tween(motionPolicy.coverChangeMillis))
                } else {
                    (fadeIn(tween(motionPolicy.coverChangeMillis, easing = PaperEasing)) +
                        slideInVertically(tween(motionPolicy.coverChangeMillis, easing = PaperEasing)) { it / 35 }) togetherWith
                        fadeOut(tween(motionPolicy.coverChangeMillis / 2))
                }
            },
            contentAlignment = Alignment.Center,
            label = "vesqen.now.artwork-transition",
        ) { key ->
            val cover = shownPresentation(key, latest)
            Box(
                modifier = Modifier
                    .size(size)
                    .graphicsLayer {
                        scaleX = playScale
                        scaleY = playScale
                    }
                    .shadow(24.dp, shape, ambientColor = shadowColor.copy(alpha = .24f), spotColor = shadowColor.copy(alpha = .24f)),
            ) {
                AlbumArtwork(
                    track = cover.artworkTrack,
                    targetSize = COVER_MAX_DP.dp,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("vesqen.now.artwork"),
                    emphasized = true,
                )
            }
        }
    }
}

@Composable
private fun NowTrackIdentity(
    presentation: NowTrackPresentation,
    isControllerReady: Boolean,
    compact: Boolean,
    motionPolicy: VesqenMotionPolicy,
    modifier: Modifier = Modifier,
    showArtist: Boolean = true,
) {
    val latest = rememberUpdatedState(presentation)
    AnimatedContent(
        targetState = presentation.animationIdentity,
        transitionSpec = {
            fadeIn(tween(motionPolicy.coverChangeMillis, easing = PaperEasing)) togetherWith
                fadeOut(tween(motionPolicy.coverChangeMillis / 2))
        },
        modifier = modifier.fillMaxWidth(),
        label = "vesqen.now.identity-transition",
    ) { key ->
        val identity = shownPresentation(key, latest)
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(VesqenSpacing.xxs),
        ) {
            Text(
                text = identity.title.ifBlank { stringResource(R.string.unknown_title) },
                style = if (compact) MaterialTheme.typography.headlineSmall.serif() else MaterialTheme.typography.displayLarge,
                maxLines = 1,
                softWrap = false,
                // Marquee ignores the system animation scale, so with animations off the title stays
                // still and ends in an ellipsis (#165).
                overflow = if (motionPolicy.reduceMotion) TextOverflow.Ellipsis else TextOverflow.Clip,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (motionPolicy.reduceMotion) Modifier else Modifier.basicMarquee())
                    .testTag("vesqen.now.title"),
            )
            val byline = listOf(identity.artist.ifBlank { stringResource(R.string.unknown_artist) }, identity.album)
                .filter(String::isNotBlank)
                .joinToString(" — ")
            if (showArtist && !(compact && LocalDensity.current.fontScale >= 2f)) {
                Text(
                    text = byline,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
            if (!isControllerReady) {
                Text(
                    text = stringResource(R.string.playback_controls_connecting),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun NowTransport(
    snapshot: PlaybackSnapshot,
    currentTrack: AudioTrack?,
    actions: NowActions,
    motionPolicy: VesqenMotionPolicy,
    modifier: Modifier = Modifier,
) {
    PlaybackControls(
        snapshot = snapshot,
        onPrevious = actions.onPrevious,
        onPlayPause = actions.onPlayPause,
        onNext = actions.onNext,
        modifier = modifier
            .fillMaxWidth()
            .testTag("vesqen.now.transport-dock"),
        leading = {
            NowPlaybackOrderButton(
                mode = snapshot.playbackOrderMode,
                enabled = snapshot.isControllerReady,
                onClick = actions.onCyclePlaybackOrder,
                motionPolicy = motionPolicy,
            )
        },
        trailing = { NowFavoriteButton(currentTrack, actions.onToggleFavorite) },
    )
}

/** Collapsed: one summary line. Open: three evidence rows, the claim and the output actions. */
@Composable
private fun NowLinerNotes(
    snapshot: PlaybackSnapshot,
    currentTrack: AudioTrack?,
    open: Boolean,
    telemetry: PlaybackTelemetry?,
    motionPolicy: VesqenMotionPolicy,
    actions: NowActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth().testTag("vesqen.now.notes")) {
        NowLinerNotesHeader(
            currentTrack = currentTrack,
            snapshot = snapshot,
            open = open,
            compact = false,
            motionPolicy = motionPolicy,
            onToggle = actions.onToggleNotes,
        )
        AnimatedVisibility(
            visible = open,
            enter = expandVertically(tween(motionPolicy.notesExpandMillis, easing = PaperEasing)) +
                fadeIn(tween(motionPolicy.notesContentMillis, easing = PaperEasing)) +
                slideInVertically(tween(motionPolicy.notesContentMillis, easing = PaperEasing)) { -it / 40 },
            exit = shrinkVertically(tween(motionPolicy.notesExpandMillis, easing = PaperEasing)) +
                fadeOut(tween(motionPolicy.notesContentMillis / 2)),
            label = "vesqen.now.notes-body",
        ) {
            // The body scrolls inside its own bounds so transport never leaves the screen.
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                NowLinerNotesBody(snapshot, currentTrack, telemetry, actions)
            }
        }
    }
}

@Composable
private fun NowLinerNotesHeader(
    currentTrack: AudioTrack?,
    snapshot: PlaybackSnapshot,
    open: Boolean,
    compact: Boolean,
    motionPolicy: VesqenMotionPolicy,
    onToggle: () -> Unit,
) {
    val hairline = LocalVesqenColors.current.hairline
    val outputLabel = snapshot.declaration?.let { outputDeclarationLabel(it) } ?: stringResource(R.string.settings_system_output)
    val summary = listOfNotNull(nowFormatSummary(currentTrack), outputLabel)
        .joinToString(" · ")
    val state = stringResource(if (open) R.string.now_notes_expanded else R.string.now_notes_collapsed)
    val chevron by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = tween(motionPolicy.notesExpandMillis, easing = PaperEasing),
        label = "vesqen.now.notes-chevron",
    )
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (compact) 48.dp else 56.dp)
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics(mergeDescendants = true) { stateDescription = state }
                .testTag("vesqen.now.notes-toggle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(VesqenSpacing.sm),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.now_liner_notes),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.rotate(chevron),
            )
        }
    }
}

@Composable
private fun NowLinerNotesBody(
    snapshot: PlaybackSnapshot,
    currentTrack: AudioTrack?,
    telemetry: PlaybackTelemetry?,
    actions: NowActions,
) {
    val context = LocalContext.current
    // Collected only while the notes are composed and the app is visible, so sampling follows this
    // observer. Open notes stay composed in the background, which kept the sampler running there.
    val observed by remember(telemetry) {
        // As on Chain, a failing observation stops updating the notes instead of reaching the
        // composition, where it would crash the app and stop playback.
        telemetry?.observe(
            TelemetryObservation(selection = TelemetryMetricSelection.Explicit(NotesMetricIds)),
        )?.catch { } ?: kotlinx.coroutines.flow.emptyFlow<io.github.sumirenokai.vesqen.telemetry.TelemetrySnapshot>()
    }.collectAsStateWithLifecycle(initialValue = null)
    val metrics = observed?.metrics.orEmpty().associateBy(TelemetryMetric::id)
    fun value(id: TelemetryMetricId) = metrics[id]?.evidence
    val collecting = stringResource(R.string.chain_sampling_starting_short)

    fun row(ids: List<TelemetryMetricId>): Pair<String, String> {
        val evidence = ids.mapNotNull { value(it) }
        if (evidence.isEmpty()) return collecting to ""
        val text = evidence.filterNot { it is TelemetryEvidence.Unavailable }
            .joinToString(" · ") { formatTelemetryReading(context, it.reading) }
            .ifBlank { formatTelemetryReading(context, null) }
        // The weakest shown piece of evidence decides the row's confidence label; a value the row
        // leaves out (an MP3 has no bit depth) does not make the whole row "unavailable".
        val weakest = evidence.filterNot { it is TelemetryEvidence.Unavailable }.maxByOrNull { it.confidence.ordinal }
            ?: evidence.maxBy { it.confidence.ordinal }
        return text to telemetryConfidenceLabel(context, weakest.confidence)
    }

    // A lossless file is described by its bit depth; a lossy one by its average bit rate.
    val lossy = value(TelemetryMetricCatalog.SOURCE_BIT_DEPTH).let { it == null || it is TelemetryEvidence.Unavailable }
    val source = row(
        listOfNotNull(
            TelemetryMetricCatalog.SOURCE_CODEC_LABEL,
            TelemetryMetricCatalog.SOURCE_BIT_DEPTH,
            TelemetryMetricCatalog.SOURCE_SAMPLE_RATE,
            TelemetryMetricCatalog.SOURCE_AVERAGE_BITRATE.takeIf { lossy },
        ),
    )
    // On Vesqen's own USB output nothing goes to Android: the rows say what goes to the DAC, name the
    // DAC and count the USB engine's underruns, as the Chain page's cards do.
    val ownOutput = value(TelemetryMetricCatalog.USB_DIRECT_WIRE_SAMPLE_RATE).let { it != null && it !is TelemetryEvidence.Unavailable }
    val audioTrack = row(
        if (ownOutput) {
            listOf(TelemetryMetricCatalog.USB_DIRECT_WIRE_BIT_DEPTH, TelemetryMetricCatalog.USB_DIRECT_WIRE_SAMPLE_RATE)
        } else {
            listOf(TelemetryMetricCatalog.PLAYBACK_AUDIO_TRACK_ENCODING, TelemetryMetricCatalog.PLAYBACK_AUDIO_TRACK_SAMPLE_RATE)
        },
    )
    val routeEvidence = value(TelemetryMetricCatalog.ROUTE_SELECTED_SYSTEM_NAME)
    val underruns = value(if (ownOutput) TelemetryMetricCatalog.USB_DIRECT_UNDERRUNS else TelemetryMetricCatalog.PLAYBACK_UNDERRUN_COUNT)
    val output = outputRoute(metrics)
    val routeKind = output?.kind
    // The output by kind, named as the Chain page's Output card names it; the system's own route
    // name ("Phone") only stands in for other kinds of route (#35).
    val outputName = when {
        ownOutput -> snapshot.usbOutputStatus.deviceName ?: stringResource(R.string.chain_pinned_output_wired)
        else -> when (routeKind) {
            OutputRouteKind.SPEAKER -> stringResource(R.string.chain_pinned_output_speaker)
            OutputRouteKind.WIRED -> stringResource(R.string.chain_pinned_output_wired)
            OutputRouteKind.BLUETOOTH -> stringResource(R.string.chain_pinned_output_bluetooth)
            OutputRouteKind.OTHER, null -> routeEvidence?.takeUnless { it is TelemetryEvidence.Unavailable }
                ?.let { formatTelemetryReading(context, it.reading) }
        }
    }
    val outputEvidence = if (ownOutput) value(TelemetryMetricCatalog.USB_DIRECT_WIRE_SAMPLE_RATE) else output?.evidence ?: routeEvidence
    val route = when {
        outputName == null -> row(listOf(TelemetryMetricCatalog.ROUTE_SELECTED_SYSTEM_NAME))
        underruns != null && underruns !is TelemetryEvidence.Unavailable -> pluralStringResource(
            R.plurals.now_notes_route_underruns,
            // The catalog makes the underrun count an integer reading; anything else takes the general form.
            (underruns.reading as? TelemetryReading.Integer)?.value?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt() ?: 0,
            outputName,
            formatTelemetryReading(context, underruns.reading),
        ) to telemetryConfidenceLabel(context, listOfNotNull(outputEvidence, underruns).maxBy { it.confidence.ordinal }.confidence)
        else -> outputName to (outputEvidence?.let { telemetryConfidenceLabel(context, it.confidence) } ?: "")
    }

    NotesRow(stringResource(R.string.chain_core_source), source, "source")
    NotesRow(stringResource(if (ownOutput) R.string.now_notes_handoff_direct else R.string.chain_core_output), audioTrack, "audio-track")
    NotesRow(stringResource(R.string.chain_core_route), route, "route")
    when {
        !ownOutput && routeKind == OutputRouteKind.BLUETOOTH -> {
            val codec = value(TelemetryMetricCatalog.ROUTE_BLUETOOTH_CODEC)
            val configuration = value(TelemetryMetricCatalog.ROUTE_BLUETOOTH_CONFIGURATION)
            val summary = bluetoothCodecSummary(context, codec, configuration)
            val text = summary ?: bluetoothCodecUnavailableText(context, codec) ?: formatTelemetryReading(context, null)
            val confidence = if (summary != null) {
                row(listOf(TelemetryMetricCatalog.ROUTE_BLUETOOTH_CODEC, TelemetryMetricCatalog.ROUTE_BLUETOOTH_CONFIGURATION, TelemetryMetricCatalog.ROUTE_BLUETOOTH_CONFIGURED_BITRATE)).second
            } else {
                ""
            }
            NotesRow(stringResource(R.string.now_notes_bluetooth_codec), text to confidence, "bluetooth-codec")
            if (bluetoothCodecNeedsPermission(codec)) BluetoothCodecPermissionButton()
        }
        // Android shares no post-mixer format; only strict USB knows what reaches the DAC.
        ownOutput || routeKind == OutputRouteKind.WIRED -> {
            val active = snapshot.usbOutputStatus.takeIf { it.phase == UsbOutputPhase.ACTIVE }
            val strictFormat = active?.let { if (it.usesDirectUsb) directUsbWireFormat(it) else it.sinkFormat?.displayName }
            val text = strictFormat?.let { stringResource(R.string.now_notes_output_format_bit_perfect, it) }
                ?: stringResource(R.string.now_notes_output_format_hidden)
            NotesRow(stringResource(R.string.now_notes_output_format), text to "", "output-format")
        }
    }
    HorizontalDivider(color = LocalVesqenColors.current.hairline)
    Column(
        modifier = Modifier.padding(vertical = VesqenSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(VesqenSpacing.xs),
    ) {
        val declaration = snapshot.declaration
        if (declaration != null) {
            OutputStatusChip(declaration, onClick = actions.onOpenChain, modifier = Modifier.testTag("vesqen.now.open-chain"))
        } else {
            TextButton(onClick = actions.onOpenChain, modifier = Modifier.testTag("vesqen.now.open-chain")) {
                Text(stringResource(R.string.destination_chain))
            }
        }
        Text(
            text = outputClaimBody(snapshot),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(VesqenSpacing.xs)) {
            val outputModeDescription = stringResource(
                if (snapshot.usbOutputStatus.mode == UsbOutputMode.STRICT_BIT_PERFECT) {
                    R.string.settings_strict_usb_output
                } else R.string.settings_system_output,
            )
            TextButton(
                onClick = actions.onOpenOutputMode,
                modifier = Modifier.heightIn(min = 48.dp)
                    .testTag("vesqen.now.output-mode")
                    .semantics { stateDescription = outputModeDescription },
            ) { Text(stringResource(R.string.player_output_mode)) }
            TextButton(
                onClick = actions.onOpenDetails,
                enabled = actions.canOpenDetails && currentTrack != null,
                modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.now.info"),
            ) { Text(stringResource(R.string.track_information)) }
        }
    }
}

// The confidence note sits at the end of the row while it fits; otherwise it moves under the value,
// so large text never squeezes the step label until a word breaks in the middle (#35).
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotesRow(step: String, valueAndConfidence: Pair<String, String>, tag: String) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = LocalVesqenColors.current.hairline.copy(alpha = .1f))
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 42.dp)
                .padding(vertical = VesqenSpacing.xxs)
                .semantics(mergeDescendants = true) {}
                .testTag("vesqen.now.notes.$tag"),
            itemVerticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(VesqenSpacing.sm),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = step,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, letterSpacing = .08.em),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(text = valueAndConfidence.first, style = VesqenDataStyle.copy(fontSize = 14.sp))
            }
            if (valueAndConfidence.second.isNotEmpty()) {
                Text(
                    text = valueAndConfidence.second,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaybackProgress(
    snapshot: PlaybackSnapshot,
    playbackPosition: State<Long>,
    onSeek: (positionMs: Long, queueEntryId: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (snapshot.durationMs <= 0) return

    // The queue entry a drag started on, null between drags. When playback moves to another entry
    // (the song ends, or a headphone Next) the drag stays with its own and seeks nothing (#216).
    var scrubEntry by remember { mutableStateOf<String?>(null) }
    fun scrubbing() = scrubEntry != null && scrubEntry == snapshot.queueEntryId
    var seekPosition by remember { mutableFloatStateOf(0f) }
    val interactionSource = remember { MutableInteractionSource() }
    LaunchedEffect(snapshot.queueEntryId, snapshot.durationMs, playbackPosition) {
        snapshotFlow { playbackPosition.value }.collect { position ->
            if (!scrubbing()) seekPosition = position.coerceIn(0, snapshot.durationMs).toFloat()
        }
    }
    val positionLabel = stringResource(
        R.string.playback_position,
        formatDuration(seekPosition.toLong()),
        formatDuration(snapshot.durationMs),
    )
    val progressContentDescription = stringResource(R.string.playback_progress)
    val enabled = snapshot.isControllerReady
    val played = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val rail = MaterialTheme.colorScheme.onSurface.copy(alpha = .16f)

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("vesqen.now.progress"),
        ) {
            Slider(
                // On the slider itself: as a wrapper, the label went to a separate node and TalkBack
                // read "progress" without the position (Honor, Android 9).
                modifier = Modifier
                    .fillMaxSize()
                    .semantics {
                        contentDescription = progressContentDescription
                        stateDescription = positionLabel
                    },
                value = seekPosition.coerceIn(0f, snapshot.durationMs.toFloat()),
                onValueChange = {
                    if (scrubEntry == null) scrubEntry = snapshot.queueEntryId
                    if (scrubEntry == snapshot.queueEntryId) seekPosition = it
                },
                onValueChangeFinished = {
                    if (scrubbing()) onSeek(seekPosition.toLong(), scrubEntry)
                    scrubEntry = null
                },
                valueRange = 0f..snapshot.durationMs.toFloat(),
                enabled = enabled,
                interactionSource = interactionSource,
                thumb = {
                    // Match the touch container so the 10 dp knob stays centred on the 2 dp line.
                    Box(Modifier.size(width = 10.dp, height = 48.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(10.dp).background(played, CircleShape))
                    }
                },
                track = { sliderState ->
                    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(2.dp)) {
                        val fraction = ((sliderState.value - sliderState.valueRange.start) /
                            (sliderState.valueRange.endInclusive - sliderState.valueRange.start)).coerceIn(0f, 1f)
                        val rtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
                        val start = androidx.compose.ui.geometry.Offset(if (rtl) size.width else 0f, size.height / 2f)
                        val end = androidx.compose.ui.geometry.Offset(if (rtl) 0f else size.width, size.height / 2f)
                        drawLine(rail, start, end, size.height)
                        if (fraction > 0f) drawLine(played, start, start + (end - start) * fraction, size.height)
                    }
                },
            )
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            val timeStyle = VesqenDataStyle.copy(fontSize = 12.sp)
            Text(formatDuration(seekPosition.toLong()), style = timeStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(formatDuration(snapshot.durationMs), style = timeStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun playbackOrderStateLabel(mode: PlaybackOrderMode): String = stringResource(
    when (mode) {
        PlaybackOrderMode.SEQUENTIAL -> R.string.playback_order_sequential
        PlaybackOrderMode.SHUFFLE -> R.string.playback_order_shuffle
        PlaybackOrderMode.REPEAT_ALL -> R.string.playback_order_repeat_all
        PlaybackOrderMode.REPEAT_ONE -> R.string.playback_order_repeat_one
        PlaybackOrderMode.SHUFFLE_REPEAT_ALL -> R.string.playback_order_shuffle_repeat_all
        PlaybackOrderMode.SHUFFLE_REPEAT_ONE -> R.string.playback_order_shuffle_repeat_one
    },
)

/** One playback-order control cycles every mode (PRD F3); its state is spoken, not only drawn. */
@Composable
private fun NowPlaybackOrderButton(
    mode: PlaybackOrderMode,
    enabled: Boolean,
    onClick: () -> Unit,
    motionPolicy: VesqenMotionPolicy,
) {
    val description = stringResource(R.string.playback_order)
    val state = playbackOrderStateLabel(mode)
    val idle = MaterialTheme.colorScheme.onSurfaceVariant
    val tint by animateColorAsState(
        targetValue = if (mode == PlaybackOrderMode.SEQUENTIAL) idle else MaterialTheme.colorScheme.primary,
        animationSpec = tween(motionPolicy.modeChangeMillis, easing = PaperEasing),
        label = "vesqen.playback-order.tint",
    )
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(48.dp)
            .testTag("vesqen.now.playback-order")
            .semantics {
                contentDescription = description
                stateDescription = state
            },
        colors = IconButtonDefaults.iconButtonColors(contentColor = tint, disabledContentColor = idle.copy(alpha = .38f)),
    ) {
        AnimatedContent(
            targetState = mode,
            transitionSpec = {
                if (motionPolicy.reduceMotion) {
                    fadeIn(tween(motionPolicy.modeChangeMillis)) togetherWith fadeOut(tween(motionPolicy.modeChangeMillis))
                } else {
                    (fadeIn(tween(motionPolicy.modeChangeMillis, easing = PaperEasing)) +
                        scaleIn(tween(motionPolicy.modeChangeMillis, easing = PaperEasing), initialScale = .76f)) togetherWith
                        (fadeOut(tween(motionPolicy.modeChangeMillis * 3 / 4, easing = PaperEasing)) +
                            scaleOut(tween(motionPolicy.modeChangeMillis, easing = PaperEasing), targetScale = .76f))
                }
            },
            label = "vesqen.playback-order.mode",
        ) { current -> NowPlaybackOrderIcon(current) }
    }
}

@Composable
private fun NowPlaybackOrderIcon(mode: PlaybackOrderMode) {
    when (mode) {
        PlaybackOrderMode.SHUFFLE_REPEAT_ALL,
        PlaybackOrderMode.SHUFFLE_REPEAT_ONE -> Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Shuffle, null, Modifier.fillMaxSize())
            Icon(
                if (mode == PlaybackOrderMode.SHUFFLE_REPEAT_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                null,
                Modifier.align(Alignment.BottomEnd).size(13.dp),
            )
        }
        PlaybackOrderMode.SEQUENTIAL -> Icon(Icons.Filled.FormatListNumbered, null)
        PlaybackOrderMode.SHUFFLE -> Icon(Icons.Filled.Shuffle, null)
        PlaybackOrderMode.REPEAT_ALL -> Icon(Icons.Filled.Repeat, null)
        PlaybackOrderMode.REPEAT_ONE -> Icon(Icons.Filled.RepeatOne, null)
    }
}

@Composable
private fun NowFavoriteButton(track: AudioTrack?, onToggleFavorite: (Long, Boolean) -> Unit) {
    val favorite = track?.isFavorite == true
    IconToggleButton(
        checked = favorite,
        onCheckedChange = { checked -> track?.let { onToggleFavorite(it.id, checked) } },
        enabled = track != null,
        modifier = Modifier.size(48.dp).testTag("vesqen.now.favorite"),
    ) {
        Icon(
            if (favorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
            stringResource(if (favorite) R.string.remove_favorite else R.string.favorite),
            tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PlaybackOrderFeedback(
    text: String?,
    motionPolicy: VesqenMotionPolicy,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = text != null,
        modifier = modifier,
        enter = if (motionPolicy.reduceMotion) {
            fadeIn(tween(motionPolicy.modeChangeMillis))
        } else {
            fadeIn(tween(motionPolicy.modeChangeMillis, easing = PaperEasing)) +
                scaleIn(tween(motionPolicy.modeChangeMillis, easing = PaperEasing), initialScale = .96f)
        },
        exit = if (motionPolicy.reduceMotion) {
            fadeOut(tween(motionPolicy.modeChangeMillis))
        } else {
            fadeOut(tween(motionPolicy.modeChangeMillis * 3 / 4, easing = PaperEasing)) +
                scaleOut(tween(motionPolicy.modeChangeMillis, easing = PaperEasing), targetScale = .96f)
        },
        label = "vesqen.playback-order.feedback",
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 280.dp)
                .testTag("vesqen.now.playback-order-feedback")
                .semantics { liveRegion = LiveRegionMode.Polite },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, LocalVesqenColors.current.hairline),
            shadowElevation = 4.dp,
        ) {
            Text(
                text = text.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = VesqenSpacing.md, vertical = VesqenSpacing.xs),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * #62: without the official mixer API strict output can never start, so the switch cannot turn it
 * on. A strict mode saved earlier (for example restored onto Android 13) must still turn off here.
 */
internal fun strictUsbSwitchEnabled(canSetMode: Boolean, platformUnavailable: Boolean, strictOn: Boolean): Boolean =
    canSetMode && (strictOn || !platformUnavailable)

@Composable
private fun OutputModeDialog(
    snapshot: PlaybackSnapshot,
    onSetUsbOutputMode: (UsbOutputMode) -> Unit,
    onExplainStrictUsbUnavailable: () -> Unit,
    onDismiss: () -> Unit,
    onOpenAudioOutput: () -> Unit,
) {
    val strictUsbPlatformUnavailable = snapshot.usbOutputStatus.strictUnavailablePlatform != null
    val strictOn = snapshot.usbOutputStatus.mode == UsbOutputMode.STRICT_BIT_PERFECT
    val switchEnabled = strictUsbSwitchEnabled(snapshot.canSetUsbOutputMode, strictUsbPlatformUnavailable, strictOn)
    val strictOutputLabel = stringResource(R.string.settings_strict_usb_output)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.player_output_mode)) },
        text = {
            ScrollableDialogBody(verticalArrangement = Arrangement.spacedBy(VesqenSpacing.md)) {
                Row(
                    modifier = Modifier
                        .testTag("vesqen.now.strict-usb-row")
                        .fillMaxWidth()
                        .then(
                            if (snapshot.canSetUsbOutputMode && strictUsbPlatformUnavailable && !strictOn) {
                                Modifier.clickable(onClick = onExplainStrictUsbUnavailable, role = Role.Button)
                            } else {
                                Modifier
                            },
                        )
                        .alpha(if (switchEnabled) 1f else .56f)
                        .padding(vertical = VesqenSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(strictOutputLabel, modifier = Modifier.weight(1f).padding(end = VesqenSpacing.sm))
                    Switch(
                        checked = strictOn,
                        onCheckedChange = { enabled ->
                            onSetUsbOutputMode(if (enabled) UsbOutputMode.STRICT_BIT_PERFECT else UsbOutputMode.SYSTEM)
                            onDismiss()
                        },
                        enabled = switchEnabled,
                        modifier = Modifier
                            .testTag("vesqen.now.strict-usb-switch")
                            .semantics { contentDescription = strictOutputLabel },
                    )
                }
                if (!snapshot.canSetUsbOutputMode) {
                    Text(
                        text = stringResource(R.string.playback_controls_connecting),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(stringResource(R.string.player_output_mode_body))
                Text(strictUsbOutputBody(snapshot.usbOutputStatus))
                if (snapshot.usbOutputStatus.systemOutputBlocked && snapshot.usbOutputStatus.phase == UsbOutputPhase.FAILED) {
                    TextButton(
                        onClick = { onSetUsbOutputMode(UsbOutputMode.SYSTEM) },
                        enabled = snapshot.canSetUsbOutputMode,
                    ) { Text(stringResource(R.string.retry)) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.player_output_done)) }
        },
        // #249: every output setting, the DSD ones included, is on Audio output; Back returns to Now.
        dismissButton = {
            TextButton(
                onClick = onOpenAudioOutput,
                modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.now.audio-output-settings"),
            ) { Text(stringResource(R.string.player_output_settings)) }
        },
    )
}

/**
 * Now follows the system theme (B spec §2.4), so its bar icons follow the background's
 * lightness. Landscape hides the bars for an immersive listening surface.
 */
@Composable
private fun NowSystemBars(immersive: Boolean, lightBars: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, immersive, lightBars) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val previousLightStatusBars = controller?.isAppearanceLightStatusBars
        val previousLightNavigationBars = controller?.isAppearanceLightNavigationBars
        val previousSystemBarsBehavior = controller?.systemBarsBehavior
        controller?.isAppearanceLightStatusBars = lightBars
        controller?.isAppearanceLightNavigationBars = lightBars
        if (immersive) {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            controller?.let { systemBars ->
                previousLightStatusBars?.let { systemBars.isAppearanceLightStatusBars = it }
                previousLightNavigationBars?.let { systemBars.isAppearanceLightNavigationBars = it }
                previousSystemBarsBehavior?.let { systemBars.systemBarsBehavior = it }
                // Library and secondary pages use visible system bars. Insets observed during
                // a rotation animation can still report the preceding immersive player's state.
                systemBars.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun NowEmbeddedEmptyState(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("vesqen.now.empty"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .padding(horizontal = VesqenSpacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(VesqenSpacing.xs),
        ) {
            Text(
                text = stringResource(R.string.now_empty_title),
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.now_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
