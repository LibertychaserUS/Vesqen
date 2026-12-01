package io.github.sumirenokai.vesqen.ui.screens

import android.os.SystemClock
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.sumirenokai.vesqen.R
import io.github.sumirenokai.vesqen.library.AudioTrack
import io.github.sumirenokai.vesqen.lyrics.ImportedLyrics
import io.github.sumirenokai.vesqen.lyrics.LyricLine
import io.github.sumirenokai.vesqen.lyrics.Lyrics
import io.github.sumirenokai.vesqen.lyrics.LyricsTrackKey
import io.github.sumirenokai.vesqen.lyrics.TrackLyrics
import io.github.sumirenokai.vesqen.lyrics.UnreadableReason
import io.github.sumirenokai.vesqen.lyrics.lineIndexAt
import io.github.sumirenokai.vesqen.lyrics.lyricsKey
import io.github.sumirenokai.vesqen.ui.formatDuration
import io.github.sumirenokai.vesqen.ui.theme.LocalVesqenColors
import io.github.sumirenokai.vesqen.ui.theme.VesqenDataStyle
import io.github.sumirenokai.vesqen.ui.theme.VesqenMotionPolicy
import io.github.sumirenokai.vesqen.ui.theme.VesqenSpacing
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.flow.first

/** What Now and the track details need to show lyrics (#169). */
data class NowLyricsState(
    /** Lyrics instead of the cover; kept across tracks and restarts (owner decision 3). */
    val shown: Boolean = false,
    val imported: ImportedLyrics = ImportedLyrics(),
    /** Grows when same-name files may have changed: the shown lyrics are read again. */
    val sourcesRevision: Long = 0,
)

/**
 * A track's lyrics, read when first asked for (owner decision 12). Null while they load. The key
 * leaves out play counts and favorites, which rewrite the track on every play (#51); a new import
 * or removal changes the revision and reads them again.
 */
@Composable
internal fun rememberTrackLyrics(
    track: AudioTrack?,
    lyrics: NowLyricsState,
    loadLyrics: suspend (AudioTrack) -> TrackLyrics,
): TrackLyrics? {
    val imported = lyrics.imported
    val key = track?.lyricsKey(imported.revision)
    val latestTrack by rememberUpdatedState(track)
    val loaded by produceState<Pair<LyricsTrackKey, TrackLyrics>?>(initialValue = null, key, lyrics.sourcesRevision) {
        val target = latestTrack ?: return@produceState
        value = target.lyricsKey(imported.revision) to loadLyrics(target)
    }
    // While a new import loads, the same track keeps its previous lyrics instead of going blank.
    val (loadedKey, trackLyrics) = loaded ?: return null
    return trackLyrics.takeIf { key != null && loadedKey.trackId == key.trackId && loadedKey.contentUri == key.contentUri }
}

/**
 * Takes the cover's place on Now. Only this region scrolls; the page itself never does. Reads only
 * the lyrics and the playback position, so a track change elsewhere recomposes nothing here (#51).
 *
 * A tap anywhere brings the cover back, in every state (#209). The tap waits for what is inside:
 * a scroll or a button consumes the touch first, so neither switches the view. It has no semantics:
 * lines stay separate for TalkBack, and accessibility services switch through Now's More menu. A
 * node behind the lyrics would not do, because Android's tree leaves out a node covered by the list.
 */
@Composable
internal fun NowLyricsPane(
    lyrics: TrackLyrics?,
    playbackPosition: State<Long>,
    durationMs: Long,
    isPlaying: Boolean,
    canSeek: Boolean,
    motionPolicy: VesqenMotionPolicy,
    onSeek: (Long) -> Unit,
    onImportLyrics: (() -> Unit)?,
    onShowCover: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .pointerInput(onShowCover) { detectTapGestures(onTap = { onShowCover() }) }
            .testTag("vesqen.now.lyrics"),
    ) {
        when (lyrics) {
            // A quiet pane while the file is read; the track's own controls stay usable.
            null -> Unit
            is TrackLyrics.Found -> when (val content = lyrics.lyrics) {
                is Lyrics.Synced -> SyncedLyrics(
                    lyrics = content,
                    playbackPosition = playbackPosition,
                    durationMs = durationMs,
                    isPlaying = isPlaying,
                    canSeek = canSeek,
                    motionPolicy = motionPolicy,
                    onSeek = onSeek,
                    onShowCover = onShowCover,
                )
                is Lyrics.Plain -> PlainLyrics(content)
            }
            is TrackLyrics.None -> LyricsMessage(
                title = stringResource(R.string.lyrics_none),
                body = null,
                hint = if (lyrics.folderHint) stringResource(R.string.lyrics_folder_hint) else null,
                onImportLyrics = onImportLyrics,
            )
            is TrackLyrics.Unreadable -> LyricsMessage(
                title = stringResource(R.string.lyrics_unreadable),
                body = stringResource(
                    when (lyrics.reason) {
                        UnreadableReason.Encoding -> R.string.lyrics_unreadable_body
                        UnreadableReason.TooLarge -> R.string.lyrics_too_large_body
                        UnreadableReason.ReadFailed -> R.string.lyrics_read_failed_body
                    },
                ),
                hint = null,
                onImportLyrics = onImportLyrics,
            )
        }
    }
}

@Composable
private fun SyncedLyrics(
    lyrics: Lyrics.Synced,
    playbackPosition: State<Long>,
    durationMs: Long,
    isPlaying: Boolean,
    canSeek: Boolean,
    motionPolicy: VesqenMotionPolicy,
    onSeek: (Long) -> Unit,
    onShowCover: () -> Unit,
) {
    val currentIndex = rememberCurrentLyricLine(lyrics, playbackPosition, isPlaying)
    val listState = rememberLazyListState()
    val touchExploration = rememberTouchExplorationEnabled()
    // Any move of the list that following did not make is the listener's: a drag, a fling, or a
    // scroll by Switch Access, Voice Access or another accessibility service. Each one restarts
    // the pause, so it runs from the end of the scrolling. Following keeps its own state in snapshot
    // state and the check reads it together with the list's position, so a position read while
    // following scrolled is never compared with where following ended.
    var following by remember { mutableStateOf(false) }
    var followedPosition by remember { mutableStateOf(0 to 0) }
    var listenerScrolls by remember { mutableIntStateOf(0) }
    LaunchedEffect(listState) {
        snapshotFlow {
            val position = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
            position.takeUnless { following || it == followedPosition }
        }.collect { moved -> if (moved != null) listenerScrolls++ }
    }
    // A drag held still moves nothing but keeps the scroll for itself; following waits for its end.
    val listenerScrolling by remember { derivedStateOf { listState.isScrollInProgress && !following } }
    var followPaused by remember { mutableStateOf(false) }
    LaunchedEffect(listenerScrolls, listenerScrolling) {
        if (listenerScrolls == 0 && !listenerScrolling) return@LaunchedEffect
        followPaused = true
        if (listenerScrolling) return@LaunchedEffect
        delay(FOLLOW_PAUSE_MILLIS)
        // Following resumes at the current line, not at the next line change.
        followPaused = false
    }
    val seekLineShown = followPaused && canSeek && !touchExploration
    val targetIndex by remember(lyrics, listState, seekLineShown) {
        derivedStateOf { if (seekLineShown) listState.centeredLineIndex(lyrics) else null }
    }
    fun seekTo(line: LyricLine) = onSeek(line.timeMs.coerceIn(0L, durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE))
    var positioned by remember(lyrics) { mutableStateOf(false) }
    // TalkBack users move through the lines themselves; following would pull the focus away.
    LaunchedEffect(lyrics, currentIndex, touchExploration, followPaused) {
        if (touchExploration || followPaused) return@LaunchedEffect
        following = true
        try {
            // Item 0 is the leading spacer that lets the first line reach the middle.
            listState.centerItem(currentIndex.coerceAtLeast(0) + 1, animate = positioned && !motionPolicy.reduceMotion)
        } finally {
            followedPosition = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
            following = false
        }
        positioned = true
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize().tapWhileFollowing({ following }, onShowCover)) {
        val edge = maxHeight / 2
        // Room for the seek line's time and button, so they do not cover a full line of text.
        val gutter = max(SEEK_LINE_GUTTER, with(LocalDensity.current) { SEEK_LINE_GUTTER.value.sp.toDp() })
        if (seekLineShown) {
            // Two short marks instead of one line across: a line through the text reads as struck out.
            val hairline = LocalVesqenColors.current.hairline
            Row(
                modifier = Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = gutter),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                repeat(2) { Box(Modifier.size(SEEK_LINE_MARK, 1.dp).background(hairline)) }
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("vesqen.now.lyrics.lines"),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item(key = "start") { Spacer(Modifier.height(edge)) }
            itemsIndexed(lyrics.lines) { index, line ->
                LyricLineRow(
                    line = line,
                    current = index == currentIndex,
                    targeted = index == targetIndex,
                    canSeek = canSeek,
                    gutter = gutter,
                    onSeek = { seekTo(line) },
                    modifier = Modifier.testTag("vesqen.now.lyrics.line.$index"),
                )
            }
            item(key = "end") { Spacer(Modifier.height(edge)) }
        }
        targetIndex?.let { index ->
            val line = lyrics.lines[index]
            Text(
                text = formatDuration(line.timeMs),
                style = VesqenDataStyle.copy(fontSize = 12.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.align(Alignment.CenterStart).testTag("vesqen.now.lyrics.seek-time"),
            )
            IconButton(
                onClick = {
                    seekTo(line)
                    // Following returns to the new position at once instead of after the pause.
                    followPaused = false
                },
                modifier = Modifier.align(Alignment.CenterEnd).size(48.dp).testTag("vesqen.now.lyrics.seek"),
            ) {
                Icon(Icons.Filled.PlayArrow, stringResource(R.string.lyrics_play_from_line))
            }
        }
    }
}

/**
 * The list takes a touch while it scrolls, so the pane's own tap never sees it. That suits a fling,
 * where the touch stops the listener's scroll. Following is not the listener's scroll, so a tap during
 * it still counts (#261 V2).
 */
private fun Modifier.tapWhileFollowing(isFollowing: () -> Boolean, onTap: () -> Unit): Modifier = pointerInput(onTap) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!isFollowing()) return@awaitEachGesture
        // The same event, after the list had its turn. If it left the touch alone, the pane's tap has it.
        val taken = awaitPointerEvent(PointerEventPass.Final).changes.any { it.id == down.id && it.isConsumed }
        if (!taken) return@awaitEachGesture
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Final).changes
                .firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
            if (!change.pressed) {
                onTap()
                return@awaitEachGesture
            }
        }
    }
}

/** The line under the middle of the list, skipping the pauses between lines, which show nothing. */
private fun LazyListState.centeredLineIndex(lyrics: Lyrics.Synced): Int? {
    val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
    // Item 0 is the leading spacer.
    val rows = layoutInfo.visibleItemsInfo
        .filter { lyrics.lines.getOrNull(it.index - 1)?.text?.isNotEmpty() == true }
        .map { LyricRowBounds(it.index - 1, it.offset, it.size) }
    return lineIndexAtMarker(viewportCenter, rows)
}

internal class LyricRowBounds(val lineIndex: Int, val offset: Int, val size: Int)

/**
 * The row the marker is on, however tall, or else the nearest one. Comparing row midpoints would
 * pick a short row beside a tall row that the marker is still on.
 */
internal fun lineIndexAtMarker(marker: Int, rows: List<LyricRowBounds>): Int? = rows.minByOrNull { row ->
    when {
        marker < row.offset -> row.offset - marker
        marker >= row.offset + row.size -> marker - (row.offset + row.size) + 1
        else -> 0
    }
}?.lineIndex

/**
 * While started, the lyric clock waits for either a new player position or the next line boundary.
 * After returning from the background it waits for a new position before extrapolating again.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@Composable
private fun rememberCurrentLyricLine(lyrics: Lyrics.Synced, playbackPosition: State<Long>, isPlaying: Boolean): Int {
    var index by remember(lyrics, isPlaying) { mutableIntStateOf(lyrics.lineIndexAt(playbackPosition.value)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lyrics, isPlaying, lifecycle, playbackPosition) {
        if (!isPlaying) return@LaunchedEffect
        var lastReportedPosition: Long? = null
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val positions = Channel<Long>(Channel.CONFLATED)
            launch {
                snapshotFlow { playbackPosition.value }.collect { position ->
                    if (position != lastReportedPosition) positions.send(position)
                }
            }
            var anchorPosition = positions.receive()
            var anchorTime = SystemClock.elapsedRealtime()
            lastReportedPosition = anchorPosition
            while (true) {
                val position = anchorPosition + (SystemClock.elapsedRealtime() - anchorTime)
                index = lyrics.lineIndexAt(position)
                val next = lyrics.lines.getOrNull(index + 1)?.timeMs
                val report = if (next == null) {
                    positions.receive()
                } else {
                    select<Long?> {
                        positions.onReceive { it }
                        onTimeout((next - position).coerceAtLeast(1L)) { null }
                    }
                }
                if (report != null) {
                    anchorPosition = report
                    anchorTime = SystemClock.elapsedRealtime()
                    lastReportedPosition = report
                }
            }
        }
    }
    return if (isPlaying) index else lyrics.lineIndexAt(playbackPosition.value)
}

/**
 * Body sans, centred like the title. The current line is set in the body colour and bold, the others
 * in the secondary colour at the same size, so the highlight never relies on colour alone (owner
 * decision 2). The line under the seek line takes the body colour too, at its usual weight. Each
 * line with its translations is one TalkBack stop, read in order; nothing is announced when the
 * line changes. A touch does not seek (#209), but accessibility services can still click a line.
 */
@Composable
private fun LyricLineRow(
    line: LyricLine,
    current: Boolean,
    targeted: Boolean,
    canSeek: Boolean,
    gutter: Dp,
    onSeek: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (line.text.isEmpty()) {
        // A pause between lines: room for the highlight to leave the last line, nothing to read.
        Spacer(modifier.height(VesqenSpacing.lg))
        return
    }
    val color = if (current || targeted) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    val goToLine = stringResource(R.string.lyrics_play_from_line)
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                if (canSeek) onClick(label = goToLine) { onSeek(); true }
            }
            // A keyboard still goes to the line. Neither of these takes a touch, which switches the view.
            .onKeyEvent { event ->
                if (canSeek && event.type == KeyEventType.KeyUp && event.key in LineKeys) {
                    onSeek()
                    true
                } else {
                    false
                }
            }
            .indication(interactionSource, ripple())
            .focusable(enabled = canSeek, interactionSource = interactionSource)
            .heightIn(min = 48.dp)
            .padding(horizontal = gutter, vertical = VesqenSpacing.xs),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = line.text,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
            color = color,
            textAlign = TextAlign.Center,
        )
        line.translations.forEach { translation ->
            Text(
                text = translation,
                style = MaterialTheme.typography.bodyMedium,
                color = color,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Text without times: no highlight, no following (PRD). */
@Composable
private fun PlainLyrics(lyrics: Lyrics.Plain) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("vesqen.now.lyrics.lines"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        itemsIndexed(lyrics.lines) { index, line ->
            if (line.isEmpty()) {
                Spacer(Modifier.height(VesqenSpacing.md))
            } else {
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = VesqenSpacing.md, vertical = VesqenSpacing.xxs)
                        .testTag("vesqen.now.lyrics.line.$index"),
                )
            }
        }
    }
}

/**
 * A message in place of lyrics: a title, the reason ([body]), an optional [hint] and Import lyrics.
 * On a short stage the message gives way in steps so the 48 dp button stays whole (#416 L-5); see
 * [lyricsMessageForm]. Whatever still does not fit scrolls.
 */
@Composable
private fun LyricsMessage(title: String, body: String?, hint: String?, onImportLyrics: (() -> Unit)?) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val titleStyle = MaterialTheme.typography.titleMedium
        val bodyStyle = MaterialTheme.typography.bodyMedium
        val buttonLabel = stringResource(R.string.lyrics_import)
        val buttonStyle = MaterialTheme.typography.labelLarge
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val layoutDirection = LocalLayoutDirection.current
        val form = with(density) {
            // Measured at the roomy width, the narrower one, so a tighter form never gains a line.
            val width = (maxWidth - LyricsMessageRoomy.padding * 2).roundToPx().coerceAtLeast(0)
            fun height(text: String?, style: TextStyle, maxWidth: Int = width): Int =
                text?.let { measurer.measure(it, style, constraints = Constraints(maxWidth = maxWidth)).size.height } ?: 0
            val buttonPadding = ButtonDefaults.ContentPadding
            val buttonLabelWidth = (width - (buttonPadding.calculateStartPadding(layoutDirection) +
                buttonPadding.calculateEndPadding(layoutDirection)).roundToPx()).coerceAtLeast(0)
            val buttonHeight = if (onImportLyrics == null) 0 else maxOf(
                48.dp.roundToPx(),
                height(buttonLabel, buttonStyle, buttonLabelWidth) +
                    (buttonPadding.calculateTopPadding() + buttonPadding.calculateBottomPadding()).roundToPx(),
            )
            lyricsMessageForm(
                availablePx = maxHeight.roundToPx(),
                titlePx = height(title, titleStyle),
                bodyPx = height(body, bodyStyle),
                hintPx = height(hint, bodyStyle),
                buttonPx = buttonHeight,
                density = this,
            )
        }
        val spacing = if (form.tight) LyricsMessageTight else LyricsMessageRoomy
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(spacing.padding)
                .testTag("vesqen.now.lyrics.message"),
            verticalArrangement = Arrangement.spacedBy(spacing.gap, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = titleStyle,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            listOfNotNull(body?.takeIf { form.body }, hint?.takeIf { form.hint }).forEach { text ->
                Text(
                    text = text,
                    style = bodyStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            onImportLyrics?.let { importLyrics ->
                OutlinedButton(
                    onClick = importLyrics,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.now.lyrics.import"),
                ) { Text(buttonLabel) }
            }
        }
    }
}

private class LyricsMessageSpacing(val padding: Dp, val gap: Dp)

private val LyricsMessageRoomy = LyricsMessageSpacing(padding = VesqenSpacing.md, gap = VesqenSpacing.sm)
private val LyricsMessageTight = LyricsMessageSpacing(padding = VesqenSpacing.xs, gap = VesqenSpacing.xs)

/** The lyrics message's forms, from the whole message to the least that keeps Import lyrics whole. */
internal enum class LyricsMessageForm(val hint: Boolean, val body: Boolean, val tight: Boolean) {
    FULL(hint = true, body = true, tight = false),
    WITHOUT_HINT(hint = false, body = true, tight = false),
    TIGHT(hint = false, body = true, tight = true),
    TITLE_AND_BUTTON(hint = false, body = false, tight = true),
}

/**
 * #416 L-5: the first form that fits [availablePx]. The folder hint goes first, as it only explains
 * where lyrics are looked for; then the spacing tightens from 16/12 dp to 8/8 dp; last the reason
 * goes, so the title and the 48 dp button stay whole. Heights are in pixels, 0 for an absent part.
 * Without a button there is nothing to keep whole, so the message stays complete and scrolls.
 */
internal fun lyricsMessageForm(
    availablePx: Int,
    titlePx: Int,
    bodyPx: Int,
    hintPx: Int,
    buttonPx: Int,
    density: Density,
): LyricsMessageForm {
    if (buttonPx == 0) return LyricsMessageForm.FULL
    return LyricsMessageForm.entries.firstOrNull { form ->
        val spacing = if (form.tight) LyricsMessageTight else LyricsMessageRoomy
        val parts = listOf(titlePx, if (form.body) bodyPx else 0, if (form.hint) hintPx else 0, buttonPx).filter { it > 0 }
        val needed = with(density) { spacing.padding.roundToPx() * 2 + spacing.gap.roundToPx() * (parts.size - 1) } + parts.sum()
        needed <= availablePx
    } ?: LyricsMessageForm.TITLE_AND_BUTTON
}

private suspend fun LazyListState.centerItem(index: Int, animate: Boolean) {
    // The first line change can come before the list has been measured.
    snapshotFlow { layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
    if (layoutInfo.visibleItemsInfo.none { it.index == index }) scrollToItem(index)
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
    val distance = (item.offset + item.size / 2 - viewportCenter).toFloat()
    if (animate) animateScrollBy(distance) else scrollBy(distance)
}

@Composable
private fun rememberTouchExplorationEnabled(): Boolean {
    val accessibility = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    var enabled by remember(accessibility) { mutableStateOf(accessibility?.isTouchExplorationEnabled == true) }
    DisposableEffect(accessibility) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { enabled = it }
        accessibility?.addTouchExplorationStateChangeListener(listener)
        onDispose { accessibility?.removeTouchExplorationStateChangeListener(listener) }
    }
    return enabled
}

private const val FOLLOW_PAUSE_MILLIS = 4_000L
private val LineKeys = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)
private val SEEK_LINE_GUTTER = 40.dp
private val SEEK_LINE_MARK = 20.dp
