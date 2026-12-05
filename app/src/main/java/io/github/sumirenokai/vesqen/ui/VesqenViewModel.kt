package io.github.sumirenokai.vesqen.ui

import android.app.Application
import android.database.sqlite.SQLiteException
import android.net.Uri
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.ListenableFuture
import io.github.sumirenokai.vesqen.VesqenApplication
import io.github.sumirenokai.vesqen.library.AudioTrack
import io.github.sumirenokai.vesqen.library.AlbumArtworkLoader
import io.github.sumirenokai.vesqen.library.AndroidLibraryCatalog
import io.github.sumirenokai.vesqen.library.FolderRemovalUnavailableException
import io.github.sumirenokai.vesqen.library.LibraryCatalog
import io.github.sumirenokai.vesqen.library.LibraryCatalogSnapshot
import io.github.sumirenokai.vesqen.library.LibraryScanProgress
import io.github.sumirenokai.vesqen.library.LibraryScanState
import io.github.sumirenokai.vesqen.library.LibrarySourceId
import io.github.sumirenokai.vesqen.library.LibrarySourceScanResult
import io.github.sumirenokai.vesqen.library.FolderGrantRenewalResult
import io.github.sumirenokai.vesqen.library.UnmatchedLibraryRecord
import io.github.sumirenokai.vesqen.library.LibrarySource
import io.github.sumirenokai.vesqen.library.LibrarySourceKind
import io.github.sumirenokai.vesqen.library.LibraryPlaylist
import io.github.sumirenokai.vesqen.lyrics.LyricsImportResult
import io.github.sumirenokai.vesqen.lyrics.LyricsAdjustmentAction
import io.github.sumirenokai.vesqen.lyrics.LyricsAdjustmentResult
import io.github.sumirenokai.vesqen.lyrics.LyricsStore
import io.github.sumirenokai.vesqen.lyrics.TrackLyrics
import io.github.sumirenokai.vesqen.lyrics.readProviderLyrics
import io.github.sumirenokai.vesqen.playback.PlaybackController
import io.github.sumirenokai.vesqen.playback.PlaybackHistoryUpdate
import io.github.sumirenokai.vesqen.playback.PlaybackSnapshot
import io.github.sumirenokai.vesqen.playback.UsbOutputStatus
import io.github.sumirenokai.vesqen.playback.UsbOutputMode
import io.github.sumirenokai.vesqen.ui.screens.LibraryProjections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class MusicAccess {
    NEEDS_PERMISSION,
    GRANTED,
    DENIED,
}

data class LibraryUiState(
    val musicAccess: MusicAccess = MusicAccess.NEEDS_PERMISSION,
    val notificationsAllowed: Boolean = true,
    val isLoading: Boolean = false,
    val tracks: List<AudioTrack> = emptyList(),
    val playlists: List<LibraryPlaylist> = emptyList(),
    val sources: List<LibrarySource> = emptyList(),
    val scanProgress: LibraryScanProgress? = null,
    val loadingFailed: Boolean = false,
    val catalogMutationFailed: Boolean = false,
    val unmatchedRecords: List<UnmatchedLibraryRecord> = emptyList(),
    /** Records the user put off with "Later"; see [UnmatchedRecordPrompt]. */
    val dismissedUnmatchedRecordIds: Set<Long> = emptySet(),
    /** Observations of the last refresh, scoped to its actual sources rather than the whole device. */
    val lastScanResults: List<LibrarySourceScanResult> = emptyList(),
) {
    val isScanPaused: Boolean
        get() = scanProgress?.isPaused ?: sources.any { it.scanState == LibraryScanState.PAUSED }

    /** The Library mentions unmatched records while one waits that "Later" was not pressed for. */
    val promptsUnmatchedRecords: Boolean
        get() = unmatchedRecords.any { it.record.id !in dismissedUnmatchedRecordIds }
}

data class VesqenUiState(
    val library: LibraryUiState = LibraryUiState(),
    val playback: PlaybackSnapshot = PlaybackSnapshot(),
    /** The result of the latest lyrics import, shown once (#169). */
    val lyricsImportNotice: LyricsImportNotice? = null,
    /**
     * The ID of the Undo offer after Clear queue (#165), kept here so an activity recreated meanwhile
     * offers it again (#191 D2). It ends with Undo, a queue that starts, a catalog rebuild or its time.
     */
    val queueClearedOffer: Long? = null,
)

/** A lyrics import to finish after the system picker returns (#169). */
internal data class LyricsImportTarget(
    val trackId: Long,
    /** The picker can outlive the process; the ID must still name this file when it returns. */
    val contentUri: String,
    /** [LyricsStore.generation] when the picker opened: a rebuild since then gives the ID to another song. */
    val generation: Long,
)

/** [trackId]: the track the lyrics were imported for, which need not be the one playing by now (#191 D5). */
data class LyricsImportNotice(val id: Long, val trackId: Long, val result: LyricsImportResult)

class VesqenViewModel(application: Application) : AndroidViewModel(application) {
    internal val libraryProjections = LibraryProjections()
    private val catalog: LibraryCatalog =
        (application as VesqenApplication).let { app ->
            AndroidLibraryCatalog(app, app.libraryCatalogStore, storageScan = app.storageScan)
        }
    private val catalogRebuilds = (application as VesqenApplication).libraryCatalogStore.rebuilds
    private val cachedLibraryReader = LibrarySnapshotReader()
    private var libraryRefreshEpoch = 0L
    private var playbackController: PlaybackController? = null
    private var activeLibraryScan: Job? = null
    private var libraryRefreshQueued = false
    /** An edit committed while a scan ran, possibly after the scan read its final snapshot. */
    private var catalogEditedDuringScan = false
    private var lastMusicPermissionGranted: Boolean? = null
    private val latestPlaybackHistory = mutableMapOf<Long, PlaybackHistoryUpdate>()
    private val unmatchedRecordPrompt = UnmatchedRecordPrompt(application)
    private val lyricsStore = (application as VesqenApplication).lyricsStore
    private val lyricsResolver = (application as VesqenApplication).lyricsResolver
    private var lyricsImports = 0L
    private var queueClearedOffers = 0L

    // Until the private catalog has been read once, an empty list means "not read yet", not "no
    // music": the first frames show the loading rows instead of flashing the empty state.
    var uiState by mutableStateOf(
        VesqenUiState(
            library = LibraryUiState(
                isLoading = true,
                dismissedUnmatchedRecordIds = unmatchedRecordPrompt.dismissedRecordIds(),
            ),
        ),
    )
        private set

    // The shell reads stable playback facts. Now passes the periodic cursor to its position controls.
    internal val shellState = derivedStateOf(structuralEqualityPolicy()) {
        val state = uiState
        state.copy(playback = state.playback.copy(positionMs = 0L))
    }
    internal val focusedPlaybackPosition = derivedStateOf(structuralEqualityPolicy()) { uiState.playback.positionMs }

    init {
        (application as? VesqenApplication)?.let { vesqenApplication ->
            viewModelScope.launch {
                vesqenApplication.playbackHistoryRecorder.recordedUpdates.collect { update ->
                    latestPlaybackHistory[update.trackId] = update
                    updateLibrary { library ->
                        library.copy(
                            tracks = applyPlaybackHistoryUpdates(
                                tracks = library.tracks,
                                updates = listOf(update),
                            ),
                        )
                    }
                }
            }
            viewModelScope.launch {
                vesqenApplication.outputVerificationRepository.state.collect {
                    playbackController?.refreshOutputVerification()
                }
            }
            viewModelScope.launch {
                vesqenApplication.libraryCatalogStore.rebuilds.drop(1).collect { onCatalogRebuilt() }
            }
            viewModelScope.launch(Dispatchers.IO) { lyricsStore.load() }
        }
    }

    /**
     * SQLite found the catalog corrupt and an empty one replaced it (#165). The rows on screen came
     * from the old catalog, whose IDs name other songs, or none, in the new one: favoriting or playing
     * them would reach the wrong song. They go, and the Library is scanned again.
     */
    private fun onCatalogRebuilt() {
        // Reads and scans started before the rebuild publish nothing; a running scan ends into a new one.
        libraryRefreshEpoch++
        cachedLibraryReader.invalidate()
        latestPlaybackHistory.clear()
        discardClearedQueue()
        updateLibrary {
            it.copy(
                tracks = emptyList(),
                playlists = emptyList(),
                sources = emptyList(),
                scanProgress = null,
                unmatchedRecords = emptyList(),
                // The new catalog gives these record IDs out again (#191 D9).
                dismissedUnmatchedRecordIds = emptySet(),
                lastScanResults = emptyList(),
                isLoading = true,
            )
        }
        // A pause was for the old catalog's scan; the empty one must be scanned (#191 D18).
        catalog.resume()
        refreshLibrary()
    }

    fun initialisePermissions(musicGranted: Boolean, notificationsGranted: Boolean) {
        val previousMusicPermission = lastMusicPermissionGranted
        val firstPermissionSync = previousMusicPermission == null
        val musicPermissionChanged = previousMusicPermission != null && previousMusicPermission != musicGranted
        applyPermissions(musicGranted, notificationsGranted, markDeniedWhenMissing = false)
        lastMusicPermissionGranted = musicGranted
        if (firstPermissionSync) {
            restoreCatalogThenRefresh()
        } else if (musicPermissionChanged) {
            refreshLibrary()
        } else {
            // ON_RESUME is also used for ordinary navigation and system-dialog returns. Re-read
            // the private catalog so revoked SAF grants are reflected, but do not rescan the full
            // MediaStore/folder library on every resume when permissions are unchanged.
            refreshCachedLibrary()
        }
    }

    fun onMusicPermissionRequestResult(musicGranted: Boolean, notificationsGranted: Boolean) {
        val musicPermissionChanged = lastMusicPermissionGranted != musicGranted
        applyPermissions(musicGranted, notificationsGranted, markDeniedWhenMissing = true)
        lastMusicPermissionGranted = musicGranted
        if (musicGranted || musicPermissionChanged) {
            refreshLibrary()
        } else {
            refreshCachedLibrary()
        }
    }

    fun updateNotificationPermission(notificationsGranted: Boolean) {
        updateLibrary { it.copy(notificationsAllowed = notificationsGranted) }
    }

    private fun applyPermissions(
        musicGranted: Boolean,
        notificationsGranted: Boolean,
        markDeniedWhenMissing: Boolean,
    ) {
        // IO started under an earlier permission snapshot must not restore its rows afterward.
        cachedLibraryReader.invalidate()
        val scopeChanged = musicGranted != (uiState.library.musicAccess == MusicAccess.GRANTED)
        if (scopeChanged) {
            libraryRefreshEpoch++
            AlbumArtworkLoader.clearMemoryCache()
        }
        updateLibrary {
            val updatedMusicAccess = when {
                musicGranted -> MusicAccess.GRANTED
                // A permission can be revoked while the process is alive. Do not retain a stale
                // GRANTED state (or its cached artwork) when the lifecycle refresh observes it.
                markDeniedWhenMissing || it.musicAccess == MusicAccess.GRANTED -> MusicAccess.DENIED
                else -> it.musicAccess
            }
            it.copy(
                musicAccess = updatedMusicAccess,
                notificationsAllowed = notificationsGranted,
                // Cached SAF rows remain usable without broad MediaStore permission. A filtered
                // catalog snapshot replaces device rows on the following IO turn.
                isLoading = if (updatedMusicAccess == MusicAccess.GRANTED) it.isLoading else false,
                loadingFailed = if (updatedMusicAccess == MusicAccess.GRANTED) it.loadingFailed else false,
                lastScanResults = if (updatedMusicAccess == it.musicAccess) it.lastScanResults else emptyList(),
                scanProgress = if (scopeChanged) null else it.scanProgress,
            )
        }
    }

    fun refreshLibrary() {
        if (activeLibraryScan?.isActive == true) {
            // A picker result can arrive while the lifecycle-triggered scan is still running.
            // Let the current cursor close normally, then reconcile the just-mutated source set.
            libraryRefreshQueued = true
            catalog.resume()
            updateLibrary {
                it.copy(scanProgress = it.scanProgress?.copy(isPaused = false, pauseRequested = false))
            }
            return
        }
        val requestEpoch = ++libraryRefreshEpoch
        cachedLibraryReader.invalidate()
        catalogEditedDuringScan = false
        AlbumArtworkLoader.clearForLibraryRefresh()
        updateLibrary {
            it.copy(
                isLoading = true,
                loadingFailed = false,
                catalogMutationFailed = false,
                scanProgress = null,
                lastScanResults = emptyList(),
            )
        }
        activeLibraryScan = viewModelScope.launch {
            val includeDeviceLibrary = uiState.library.musicAccess == MusicAccess.GRANTED
            val result = try {
                Result.success(
                    withContext(Dispatchers.IO) {
                        catalog.refresh(includeDeviceLibrary) { progress ->
                            withContext(Dispatchers.Main.immediate) {
                                if (libraryRefreshEpoch == requestEpoch) {
                                    updateLibrary { it.copy(scanProgress = scanProgressAfterReport(it.scanProgress, progress)) }
                                }
                            }
                        }
                    },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            // A scan that stopped at its next row for a folder removal or a record choice runs again once
            // that edit has the catalog (#191 D17).
            if (result.getOrNull()?.yieldedToEdit == true) libraryRefreshQueued = true
            if (
                libraryRefreshEpoch != requestEpoch
            ) {
                activeLibraryScan = null
                refreshQueuedLibrary()
                return@launch
            }
            val refreshedTracks = result.getOrNull()?.snapshot?.let { snapshot ->
                mergeLatestPlaybackHistory(snapshot.tracks)
            }
            // Edits no longer wait for a scan (#136 R12), so a read started during it shows the scan
            // half done. The scan's own snapshot replaces it, and an edit that may have committed
            // after that snapshot was read is read once more below.
            cachedLibraryReader.invalidate()
            updateLibrary {
                val snapshot = result.getOrNull()?.snapshot
                it.copy(
                    isLoading = false,
                    tracks = refreshedTracks ?: it.tracks,
                    playlists = snapshot?.playlists ?: it.playlists,
                    sources = snapshot?.sources ?: it.sources,
                    unmatchedRecords = snapshot?.unmatchedRecords ?: it.unmatchedRecords,
                    scanProgress = it.scanProgress?.takeIf(LibraryScanProgress::isPaused)
                        ?: snapshot?.pausedProgress(),
                    loadingFailed = result.getOrNull()?.hadFailure ?: result.isFailure,
                    lastScanResults = result.getOrNull()?.sourceResults.orEmpty(),
                )
            }
            // Connect to playback even when the library could not be read: music that is already
            // playing still needs its mini player, Now and controls.
            val controller = playbackController()
            result.getOrNull()?.snapshot?.let { snapshot ->
                controller.syncLibrary(refreshedTracks ?: snapshot.tracks)
            }
            activeLibraryScan = null
            if (result.isSuccess) cleanUpLyrics()
            if (catalogEditedDuringScan) {
                catalogEditedDuringScan = false
                refreshCachedLibrary()
            }
            refreshQueuedLibrary()
        }
    }

    /**
     * After a completed scan: same-name `.lrc` files may have changed without any signal, and
     * imports whose rows the scan, a removed folder or a discarded record deleted go (#169). Only a
     * full refresh does this, not the cached read on every resume.
     */
    private fun cleanUpLyrics() {
        lyricsResolver.clearCache()
        viewModelScope.launch(Dispatchers.IO) {
            val generation = lyricsStore.generation()
            val rebuildsBefore = catalogRebuilds.value
            val trackIds = try {
                catalog.readTrackIdsForSweep()
            } catch (_: SQLiteException) {
                // Nothing is deleted; the next completed refresh tries again.
                return@launch
            } catch (failure: IllegalStateException) {
                // A rebuild that closed the catalog under the read has removed every import already.
                failure.rethrowUnlessCatalogRebuiltSince(rebuildsBefore)
                return@launch
            }
            lyricsStore.sweep(trackIds, generation)
        }
    }

    /** Lyrics imports and removals run here, so they finish when the activity is recreated. */
    internal fun importLyrics(target: LyricsImportTarget, source: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { importLyricsFile(target, source) }
            uiState = uiState.copy(lyricsImportNotice = LyricsImportNotice(++lyricsImports, target.trackId, result))
        }
    }

    /**
     * The picker can return after process death, before the Library is read again, so the catalog
     * row itself says whether the ID still names the same file. Check and save together after the
     * provider read: a scan or another activity may merge the row while that read waits (#205).
     */
    private suspend fun importLyricsFile(target: LyricsImportTarget, source: Uri): LyricsImportResult {
        val contentResolver = getApplication<Application>().contentResolver
        val bytes = readProviderLyrics { contentResolver.openInputStream(source) } ?: return LyricsImportResult.FAILED
        val rebuildsBefore = catalogRebuilds.value
        return try {
            catalog.withTrackContentUri(target.trackId) { contentUri ->
                if (contentUri != target.contentUri) LyricsImportResult.TRACK_CHANGED
                else lyricsStore.import(target.trackId, bytes, target.generation)
            }
        } catch (_: SQLiteException) {
            LyricsImportResult.FAILED
        } catch (failure: IllegalStateException) {
            failure.rethrowUnlessCatalogRebuiltSince(rebuildsBefore)
            LyricsImportResult.TRACK_CHANGED
        }
    }

    internal fun lyricsImportGeneration(): Long = lyricsStore.generation()

    internal fun lyricsImportNoticeShown(id: Long) {
        if (uiState.lyricsImportNotice?.id == id) uiState = uiState.copy(lyricsImportNotice = null)
    }

    internal fun removeLyrics(trackId: Long) {
        val generation = lyricsStore.generation()
        val rebuildsBefore = catalogRebuilds.value
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    // A pending track merge may still need the imported lyrics' adjustment.
                    catalog.withTrackContentUri(trackId) { contentUri ->
                        if (contentUri != null) lyricsStore.remove(trackId, generation)
                    }
                }
            } catch (_: java.io.IOException) {
                updateLibrary { it.copy(catalogMutationFailed = true) }
            } catch (_: SQLiteException) {
                if (!catalogRebuiltSince(rebuildsBefore)) updateLibrary { it.copy(catalogMutationFailed = true) }
            } catch (failure: IllegalStateException) {
                failure.rethrowUnlessCatalogRebuiltSince(rebuildsBefore)
            }
        }
    }

    /** Provider reads precede the catalog gate; only the guarded local write holds track identity. */
    internal suspend fun adjustLyricsTime(
        track: AudioTrack,
        expected: TrackLyrics.Found,
        action: LyricsAdjustmentAction,
    ): LyricsAdjustmentResult {
        val rebuildsBefore = catalogRebuilds.value
        return try {
            lyricsResolver.adjust(track, expected, action) { save ->
                catalog.withTrackContentUri(track.id) { contentUri ->
                    if (contentUri != track.contentUri) LyricsAdjustmentResult.TRACK_CHANGED else save()
                }
            }
        } catch (_: SQLiteException) {
            if (catalogRebuiltSince(rebuildsBefore)) LyricsAdjustmentResult.TRACK_CHANGED else LyricsAdjustmentResult.FAILED
        } catch (failure: IllegalStateException) {
            failure.rethrowUnlessCatalogRebuiltSince(rebuildsBefore)
            LyricsAdjustmentResult.TRACK_CHANGED
        }
    }

    /**
     * Grows each time a music folder is added. The app shell asks for the notification permission
     * after one (#416 P-4); a count survives an activity recreated while the folder was being added.
     */
    var libraryFoldersAdded by mutableIntStateOf(0)
        private set

    fun addLibraryFolder(treeUri: Uri) {
        viewModelScope.launch {
            val result = try {
                Result.success(withContext(Dispatchers.IO) { catalog.addFolder(treeUri) })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            if (result.isSuccess) {
                libraryFoldersAdded++
                refreshLibrary()
            } else {
                updateLibrary { it.copy(loadingFailed = true) }
            }
        }
    }

    fun removeLibraryFolder(sourceId: String) {
        mutateCatalog { catalog.removeFolder(sourceId) }
    }

    /** #249: drops the songs an earlier GitHub install's whole-storage scan found, where it cannot run. */
    fun removeStorageSource() {
        mutateCatalog { catalog.removeStorageSource() }
    }

    /** Renews the selected source in place; successful authorization starts an ordinary refresh. */
    suspend fun renewLibraryFolder(sourceId: String, selectedTreeUri: Uri): FolderGrantRenewalResult {
        val result = withContext(Dispatchers.IO) { catalog.renewFolder(sourceId, selectedTreeUri) }
        if (result == FolderGrantRenewalResult.RENEWED) refreshLibrary()
        return result
    }

    fun pauseLibraryScan() {
        catalog.pause()
        updateLibrary {
            it.copy(
                scanProgress = (it.scanProgress ?: pausedProgressFrom(it.sources))?.copy(pauseRequested = true),
            )
        }
    }

    fun resumeLibraryScan() {
        val pauseWasRequested = uiState.library.isScanPaused || uiState.library.scanProgress?.pauseRequested == true
        catalog.resume()
        if (activeLibraryScan?.isActive == true) {
            // The cursor may already have stopped while its confirmation still waits for Main.
            if (pauseWasRequested) libraryRefreshQueued = true
            updateLibrary { it.copy(scanProgress = it.scanProgress?.copy(isPaused = false, pauseRequested = false)) }
        } else {
            refreshLibrary()
        }
    }

    fun play(track: AudioTrack) {
        playbackController().playQueue(uiState.library.tracks, uiState.library.tracks.indexOf(track))
    }

    fun playQueue(tracks: List<AudioTrack>, startIndex: Int = 0) {
        playbackController().playQueue(tracks, startIndex)
    }

    fun playNext(track: AudioTrack) = playbackController().playNext(track)

    fun addToQueue(track: AudioTrack) = playbackController().addToQueue(track)

    fun playQueueIndex(index: Int) = playbackController?.playQueueIndex(index)

    fun removeQueueItem(index: Int) = playbackController?.removeQueueItem(index)

    fun moveQueueItem(fromIndex: Int, toIndex: Int) = playbackController?.moveQueueItem(fromIndex, toIndex)

    fun clearQueue() {
        if (playbackController?.clearQueue() == true) uiState = uiState.copy(queueClearedOffer = ++queueClearedOffers)
    }

    fun undoClearQueue() {
        uiState = uiState.copy(queueClearedOffer = null)
        playbackController?.undoClearQueue()
    }

    /** The Undo notice of [offer] timed out or was dismissed. */
    fun queueClearedOfferEnded(offer: Long) {
        if (uiState.queueClearedOffer == offer) uiState = uiState.copy(queueClearedOffer = null)
    }

    /** The catalog's IDs changed (#165): the cleared queue names other songs now, so Undo goes with it. */
    private fun discardClearedQueue() {
        playbackController?.discardClearedQueue()
        uiState = uiState.copy(queueClearedOffer = null)
    }

    fun retryPlayback() = playbackController?.retryPlayback()

    fun playNextAfterProblem() = playbackController?.playNextAfterProblem()

    fun setFavorite(trackId: Long, favorite: Boolean) {
        mutateCatalog { catalog.setFavorite(trackId, favorite) }
    }

    /** False when the order could not be saved; a rebuild is not that, and its notice says what went. */
    suspend fun saveTrackOrder(playlistId: Long?, trackIds: List<Long>): Boolean {
        val rebuildsBefore = catalogRebuilds.value
        try {
            withContext(Dispatchers.IO) { catalog.saveTrackOrder(playlistId, trackIds) }
        } catch (failure: SQLiteException) {
            return catalogRebuiltSince(rebuildsBefore)
        } catch (failure: IllegalStateException) {
            failure.rethrowUnlessCatalogRebuiltSince(rebuildsBefore)
            return true
        }
        noteEditDuringScan()
        loadCachedLibraryAfterEdit()
        return true
    }

    fun createPlaylist(name: String) {
        mutateCatalog { catalog.createPlaylist(name) }
    }

    fun renamePlaylist(playlistId: Long, name: String) {
        mutateCatalog { catalog.renamePlaylist(playlistId, name) }
    }

    fun deletePlaylist(playlistId: Long) {
        mutateCatalog { catalog.deletePlaylist(playlistId) }
    }

    fun addTrackToPlaylist(playlistId: Long, trackId: Long) {
        mutateCatalog { catalog.addTrackToPlaylist(playlistId, trackId) }
    }

    fun removeTrackFromPlaylist(playlistId: Long, trackId: Long) {
        mutateCatalog { catalog.removeTrackFromPlaylist(playlistId, trackId) }
    }

    fun movePlaylistTrack(playlistId: Long, fromIndex: Int, toIndex: Int) {
        mutateCatalog { catalog.movePlaylistTrack(playlistId, fromIndex, toIndex) }
    }

    /**
     * The record keeps its ID and takes over the chosen song's row (#139). Queue entries of that song
     * move to the record as the choice commits, through the playback service (PlaybackTrackMerges).
     */
    fun assignUnmatchedRecord(recordId: Long, trackId: Long) {
        mutateCatalog { catalog.assignUnmatchedRecord(recordId, trackId) }
    }

    fun discardUnmatchedRecord(recordId: Long) {
        mutateCatalog { catalog.discardUnmatchedRecord(recordId) }
    }

    fun dismissUnmatchedRecords() {
        val recordIds = uiState.library.unmatchedRecords.mapTo(HashSet()) { it.record.id }
        unmatchedRecordPrompt.dismiss(recordIds)
        updateLibrary { it.copy(dismissedUnmatchedRecordIds = recordIds) }
    }

    fun togglePlayback() = playbackController?.togglePlayback()

    fun skipToPrevious() = playbackController?.skipToPrevious()

    fun skipToNext() = playbackController?.skipToNext()

    fun skipToPreviousFolder() = playbackController?.skipToPreviousFolder()

    fun skipToNextFolder() = playbackController?.skipToNextFolder()

    fun seekTo(positionMs: Long, queueEntryId: String? = null) = playbackController?.seekTo(positionMs, queueEntryId)

    fun cyclePlaybackOrderMode() = playbackController?.cyclePlaybackOrderMode()

    fun answerUsbOutputConsent(status: UsbOutputStatus, accept: Boolean) = playbackController().answerUsbOutputConsent(status, accept)

    fun setUsbOutputMode(mode: UsbOutputMode) = playbackController().setUsbOutputMode(mode)

    fun setSleepTimer(durationMs: Long, finishCurrentTrack: Boolean = false): ListenableFuture<SessionResult> =
        playbackController().setSleepTimer(durationMs, finishCurrentTrack)

    fun pauseAfterCurrentTrack(queueEntryId: String? = uiState.playback.queueEntryId): ListenableFuture<SessionResult> =
        playbackController().pauseAfterCurrentTrack(queueEntryId)

    fun cancelSleepTimer(): ListenableFuture<SessionResult> = playbackController().cancelSleepTimer()

    fun refreshPlaybackPosition() = playbackController?.refreshPosition()

    override fun onCleared() {
        activeLibraryScan?.cancel()
        playbackController?.release()
        catalog.close()
        super.onCleared()
    }

    private fun playbackController(): PlaybackController = playbackController ?: PlaybackController(
        context = getApplication(),
        onSnapshotChanged = { snapshot ->
            uiState = uiState.copy(
                playback = snapshot,
                // A queue started meanwhile, here or from a media button, takes the cleared one's place.
                queueClearedOffer = uiState.queueClearedOffer.takeUnless { snapshot.hasActiveTrack },
            )
        },
        outputVerificationLookup = (getApplication() as VesqenApplication)
            .outputVerificationRepository::match,
    ).also { controller ->
        playbackController = controller
    }

    private inline fun updateLibrary(transform: (LibraryUiState) -> LibraryUiState) {
        val current = uiState.library
        uiState = uiState.copy(library = transform(current).keepingEqualTracks(current))
    }

    private fun restoreCatalogThenRefresh() {
        // The permission sync above may have cleared loading for a library without device access;
        // its cached folder rows are still being read.
        updateLibrary { it.copy(isLoading = true) }
        viewModelScope.launch {
            try {
                loadCachedLibrary()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A corrupt or temporarily unavailable cache must not prevent a provider rescan.
                updateLibrary { it.copy(loadingFailed = true) }
            }
            refreshLibrary()
        }
    }

    private fun refreshCachedLibrary() {
        viewModelScope.launch { loadCachedLibraryAfterEdit() }
    }

    /** A read whose failure is a failed read, also after an edit that committed (#191 D1). */
    private suspend fun loadCachedLibraryAfterEdit() {
        try {
            loadCachedLibrary()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep the last good projection; the user can still request a full refresh.
            updateLibrary { it.copy(loadingFailed = true) }
        }
    }

    private fun refreshQueuedLibrary() {
        if (libraryRefreshQueued) {
            libraryRefreshQueued = false
            refreshLibrary()
        }
    }

    private suspend fun loadCachedLibrary() {
        val includeDeviceLibrary = uiState.library.musicAccess == MusicAccess.GRANTED
        cachedLibraryReader.read(
            load = { withContext(Dispatchers.IO) { catalog.snapshot(includeDeviceLibrary) } },
            publish = { snapshot ->
                val refreshedTracks = mergeLatestPlaybackHistory(snapshot.tracks)
                updateLibrary { current ->
                    current.copy(
                        tracks = refreshedTracks,
                        playlists = snapshot.playlists,
                        sources = snapshot.sources,
                        lastScanResults = scanResultsAfterSourcesRead(current.lastScanResults, current.sources, snapshot.sources),
                        unmatchedRecords = snapshot.unmatchedRecords,
                        scanProgress = scanProgressAfterRead(
                            current = current.scanProgress,
                            snapshot = snapshot,
                            scanRunning = activeLibraryScan?.isActive == true,
                        ),
                    )
                }
                playbackController().syncLibrary(refreshedTracks)
            },
        )
    }

    /**
     * A catalog read can begin before a history write and publish afterward. Overlay post-write
     * values until a later snapshot proves it contains the same or newer database state.
     */
    private fun mergeLatestPlaybackHistory(tracks: List<AudioTrack>): List<AudioTrack> {
        val merged = applyPlaybackHistoryUpdates(tracks, latestPlaybackHistory.values)
        tracks.forEach { track ->
            val update = latestPlaybackHistory[track.id] ?: return@forEach
            if (
                track.playCount > update.playCount ||
                (track.playCount == update.playCount && track.lastPlayedAtMs >= update.lastPlayedAtMs)
            ) {
                latestPlaybackHistory.remove(track.id)
            }
        }
        return merged
    }

    private fun noteEditDuringScan() {
        if (activeLibraryScan?.isActive == true) catalogEditedDuringScan = true
    }

    /** Only the edit's own failure is a failed edit; the read after it is reported as a read (#191 D1). */
    private fun mutateCatalog(action: suspend () -> Unit) {
        viewModelScope.launch {
            updateLibrary { it.copy(catalogMutationFailed = false) }
            val rebuildsBefore = catalogRebuilds.value
            try {
                withContext(Dispatchers.IO) { action() }
            } catch (failure: SQLiteException) {
                if (!catalogRebuiltSince(rebuildsBefore)) updateLibrary { it.copy(catalogMutationFailed = true) }
                return@launch
            } catch (_: FolderRemovalUnavailableException) {
                // Nothing changed; the folder stays until MediaStore can be read again.
                updateLibrary { it.copy(catalogMutationFailed = true) }
                return@launch
            } catch (failure: IllegalStateException) {
                failure.rethrowUnlessCatalogRebuiltSince(rebuildsBefore)
                return@launch
            }
            noteEditDuringScan()
            loadCachedLibraryAfterEdit()
        }
    }

    /**
     * #165 U4, #191 D6: when SQLite finds the catalog corrupt, the handler closes the shared database
     * under every caller. A write then fails with IllegalStateException, or, when another caller holds
     * it, with an SQLiteException that reports the corruption. A failure while the catalog was rebuilt
     * is that rebuild, whatever its type, and [onCatalogRebuilt] handles it.
     */
    private fun catalogRebuiltSince(rebuildsBefore: Int): Boolean = catalogRebuilds.value != rebuildsBefore

    /** Any other IllegalStateException is thrown as before. */
    private fun IllegalStateException.rethrowUnlessCatalogRebuiltSince(rebuildsBefore: Int) {
        // Coroutine cancellation is an IllegalStateException too.
        if (this is CancellationException || !catalogRebuiltSince(rebuildsBefore)) throw this
    }
}

/**
 * Cached catalog reads do not supply live scan progress. While a scan runs they retain its last
 * report, including its count and stage, until the scan publishes a newer one (#136 U1).
 * Otherwise only a paused scan keeps its row.
 */
internal fun scanProgressAfterRead(
    current: LibraryScanProgress?,
    snapshot: LibraryCatalogSnapshot,
    scanRunning: Boolean,
): LibraryScanProgress? = if (scanRunning) {
    current
} else {
    snapshot.pausedProgress() ?: current?.takeIf(LibraryScanProgress::isPaused)
}

/** A row reported before the cursor observes Pause cannot withdraw the user's pending request. */
internal fun scanProgressAfterReport(
    current: LibraryScanProgress?,
    reported: LibraryScanProgress,
): LibraryScanProgress = reported.copy(
    pauseRequested = !reported.isPaused && current?.pauseRequested == true,
)

/** A cached read can discover a removed/replaced source or a revoked grant without doing a scan. */
internal fun scanResultsAfterSourcesRead(
    results: List<LibrarySourceScanResult>,
    previousSources: List<LibrarySource>,
    sources: List<LibrarySource>,
): List<LibrarySourceScanResult> {
    if (results.isEmpty()) return results
    val previous = previousSources.associateBy { LibrarySourceId.forScan(it.id) }
    val current = sources.associateBy { LibrarySourceId.forScan(it.id) }
    return results.filter { result ->
        val before = previous[result.sourceId]
        val after = current[result.sourceId]
        before != null && after != null && before.kind == after.kind && before.treeUri == after.treeUri &&
            before.isAvailable == after.isAvailable
    }
}

private fun LibraryCatalogSnapshot.pausedProgress(): LibraryScanProgress? = sources.firstOrNull {
    it.scanState == LibraryScanState.PAUSED
}?.let { source ->
    LibraryScanProgress(
        sourceId = LibrarySourceId.forScan(source.id),
        sourceName = source.displayName,
        scannedTrackCount = 0,
        isPaused = true,
    )
}

/**
 * Keeps the previous track list when a reload finds the same tracks, as every start does when the
 * refresh follows the cached catalog. Compose compares the list with equals where it is a remember
 * key or a parameter, and keeps the old list when they are equal, so an equal new list makes every
 * later check compare the whole library track by track (#50).
 */
internal fun LibraryUiState.keepingEqualTracks(previous: LibraryUiState): LibraryUiState =
    if (tracks !== previous.tracks && tracks == previous.tracks) copy(tracks = previous.tracks) else this

/** Applies authoritative history fields while preserving every playback/catalog identity field. */
internal fun applyPlaybackHistoryUpdates(
    tracks: List<AudioTrack>,
    updates: Collection<PlaybackHistoryUpdate>,
): List<AudioTrack> {
    if (tracks.isEmpty() || updates.isEmpty()) return tracks
    val updatesByTrackId = updates.associateBy(PlaybackHistoryUpdate::trackId)
    var result: MutableList<AudioTrack>? = null
    tracks.forEachIndexed { index, track ->
        val update = updatesByTrackId[track.id] ?: return@forEachIndexed
        val updatedTrack = when {
            update.playCount > track.playCount -> track.copy(
                playCount = update.playCount,
                lastPlayedAtMs = update.lastPlayedAtMs,
            )
            update.playCount == track.playCount && update.lastPlayedAtMs > track.lastPlayedAtMs ->
                track.copy(lastPlayedAtMs = update.lastPlayedAtMs)
            else -> track
        }
        if (updatedTrack !== track) {
            val mutable = result ?: tracks.toMutableList().also { result = it }
            mutable[index] = updatedTrack
        }
    }
    return result ?: tracks
}

private fun pausedProgressFrom(sources: List<LibrarySource>): LibraryScanProgress? = sources.firstOrNull {
    it.scanState == LibraryScanState.SCANNING || it.scanState == LibraryScanState.PAUSED
}?.let { source ->
    LibraryScanProgress(
        sourceId = LibrarySourceId.forScan(source.id),
        sourceName = source.displayName,
        scannedTrackCount = 0,
        isPaused = source.scanState == LibraryScanState.PAUSED,
    )
}
