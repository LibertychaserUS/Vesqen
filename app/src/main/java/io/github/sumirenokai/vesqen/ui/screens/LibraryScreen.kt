package io.github.sumirenokai.vesqen.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sumirenokai.vesqen.library.LibraryScanProgress
import io.github.sumirenokai.vesqen.library.LibrarySourceId
import io.github.sumirenokai.vesqen.library.StorageScanAccess
import io.github.sumirenokai.vesqen.ui.LocalStorageScan
import io.github.sumirenokai.vesqen.ui.StorageScanDialogs
import io.github.sumirenokai.vesqen.ui.storageScanNeedsPermissionText
import io.github.sumirenokai.vesqen.ui.components.underSheetHandle
import io.github.sumirenokai.vesqen.ui.components.AlbumArtwork
import io.github.sumirenokai.vesqen.ui.components.folderStorageLabel
import io.github.sumirenokai.vesqen.ui.components.rememberAlbumBackground
import io.github.sumirenokai.vesqen.ui.formatDuration
import io.github.sumirenokai.vesqen.ui.rememberStorageScanFlow
import io.github.sumirenokai.vesqen.ui.theme.VesqenDataStyle
import java.util.Locale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import io.github.sumirenokai.vesqen.ui.theme.LocalVesqenColors
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.sumirenokai.vesqen.library.LibraryTitleIndex
import io.github.sumirenokai.vesqen.library.libraryTitleKeys
import io.github.sumirenokai.vesqen.ui.components.ConfirmDestructiveDialog
import io.github.sumirenokai.vesqen.ui.components.DialogBodyTextButton
import io.github.sumirenokai.vesqen.ui.components.ScrollableDialogBody
import io.github.sumirenokai.vesqen.ui.components.scrollEdgeFade
import io.github.sumirenokai.vesqen.ui.components.LibraryAlphabetIndex
import io.github.sumirenokai.vesqen.ui.components.LibraryTrackList
import io.github.sumirenokai.vesqen.ui.components.SheetWithoutNavigationBand
import io.github.sumirenokai.vesqen.ui.components.rememberTwinPathsPainter
import io.github.sumirenokai.vesqen.ui.components.hairlineBelow
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.sumirenokai.vesqen.R
import io.github.sumirenokai.vesqen.library.ArtistSplitSettings
import io.github.sumirenokai.vesqen.library.AudioTrack
import io.github.sumirenokai.vesqen.lyrics.TrackLyrics
import io.github.sumirenokai.vesqen.library.LibraryBrowseMode
import io.github.sumirenokai.vesqen.library.planFolderPlayback
import io.github.sumirenokai.vesqen.library.LibraryCollection
import io.github.sumirenokai.vesqen.library.LibraryPlaylist
import io.github.sumirenokai.vesqen.library.LibraryScanState
import io.github.sumirenokai.vesqen.library.LibrarySortOrder
import io.github.sumirenokai.vesqen.library.LibrarySource
import io.github.sumirenokai.vesqen.library.LibrarySourceKind
import io.github.sumirenokai.vesqen.library.UnmatchedLibraryRecord
import io.github.sumirenokai.vesqen.playback.PlaybackSnapshot
import io.github.sumirenokai.vesqen.ui.LibraryUiState
import io.github.sumirenokai.vesqen.ui.MusicAccess
import io.github.sumirenokai.vesqen.ui.components.TrackDetailsSheet
import io.github.sumirenokai.vesqen.ui.components.SearchPill
import io.github.sumirenokai.vesqen.ui.components.TextTab
import io.github.sumirenokai.vesqen.ui.components.TrackRow
import io.github.sumirenokai.vesqen.ui.components.VesqenEmptyState
import io.github.sumirenokai.vesqen.ui.theme.VesqenRadii
import io.github.sumirenokai.vesqen.ui.theme.VesqenMotion
import io.github.sumirenokai.vesqen.ui.theme.VesqenMotionPolicy
import io.github.sumirenokai.vesqen.ui.theme.VesqenSpacing
import io.github.sumirenokai.vesqen.ui.theme.TopLevelTitleAutoSize
import io.github.sumirenokai.vesqen.ui.theme.pageTitle
import io.github.sumirenokai.vesqen.ui.theme.rememberVesqenMotionPolicy
import io.github.sumirenokai.vesqen.ui.theme.serif

private val LibraryHierarchyEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

// B · Paper & Sound shelf: 124 dp covers; a dozen recent albums is enough to browse sideways.
private val AlbumShelfCover = 124.dp

private sealed interface LibraryContentView {
    val depth: Int

    data object Root : LibraryContentView {
        override val depth = 0
    }

    data object Favorites : LibraryContentView {
        override val depth = 1
    }

    data class Collection(val key: String) : LibraryContentView {
        override val depth = 1
    }
}

private fun libraryHierarchyTransition(
    forward: Boolean,
    motionPolicy: VesqenMotionPolicy,
): ContentTransform {
    val durationMillis = if (motionPolicy.reduceMotion) motionPolicy.stateChangeMillis else 180
    if (motionPolicy.reduceMotion) {
        return fadeIn(tween(durationMillis)) togetherWith fadeOut(tween(durationMillis))
    }
    val direction = if (forward) 1 else -1
    return (
        fadeIn(tween(durationMillis, easing = LibraryHierarchyEasing)) +
            slideInHorizontally(tween(durationMillis, easing = LibraryHierarchyEasing)) {
                it * direction / 8
            }
        ) togetherWith (
        fadeOut(tween(durationMillis, easing = LibraryHierarchyEasing)) +
            slideOutHorizontally(tween(durationMillis, easing = LibraryHierarchyEasing)) {
                -it * direction / 12
            }
        )
}

@Composable
fun LibraryScreen(
    state: LibraryUiState,
    playback: PlaybackSnapshot,
    onRequestMusicAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onRescan: () -> Unit,
    onTrackSelected: (AudioTrack) -> Unit,
    modifier: Modifier = Modifier,
    onPlayQueue: (List<AudioTrack>, Int) -> Unit = { tracks, index ->
        tracks.getOrNull(index)?.let(onTrackSelected)
    },
    onToggleFavorite: (Long, Boolean) -> Unit = { _, _ -> },
    onPlayNext: (AudioTrack) -> Unit = {},
    onAddToQueue: (AudioTrack) -> Unit = {},
    onCreatePlaylist: (String) -> Unit = {},
    onRenamePlaylist: (Long, String) -> Unit = { _, _ -> },
    onDeletePlaylist: (Long) -> Unit = {},
    onAddTrackToPlaylist: (Long, Long) -> Unit = { _, _ -> },
    onRemoveTrackFromPlaylist: (Long, Long) -> Unit = { _, _ -> },
    onMovePlaylistTrack: (Long, Int, Int) -> Unit = { _, _, _ -> },
    onSaveTrackOrder: suspend (Long?, List<Long>) -> Boolean = { _, _ -> false },
    onAddLibraryFolder: () -> Unit = {},
    onRemoveLibraryFolder: (String) -> Unit = {},
    onRemoveStorageSource: () -> Unit = {},
    onPauseLibraryScan: () -> Unit = {},
    onResumeLibraryScan: () -> Unit = {},
    onAssignUnmatchedRecord: (Long, Long) -> Unit = { _, _ -> },
    onDiscardUnmatchedRecord: (Long) -> Unit = {},
    onDismissUnmatchedRecords: () -> Unit = {},
    motionPolicy: VesqenMotionPolicy? = null,
    onPageBackgroundChange: (Color) -> Unit = {},
    artistSplit: ArtistSplitSettings = ArtistSplitSettings(),
    lyrics: NowLyricsState = NowLyricsState(),
    loadLyrics: suspend (AudioTrack) -> TrackLyrics = { TrackLyrics.None(folderHint = false) },
    onImportLyrics: (AudioTrack) -> Unit = {},
    onRemoveLyrics: (Long) -> Unit = {},
    projections: LibraryProjections = remember { LibraryProjections() },
) {
    val appliedMotionPolicy = motionPolicy ?: rememberVesqenMotionPolicy()
    val listStateHolder = rememberSaveableStateHolder()
    var query by rememberSaveable { mutableStateOf("") }
    var continueFolders by rememberSaveable { mutableStateOf(false) }
    // The search field opens from the title bar; a typed query keeps it open.
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    val showSearch = searchOpen || query.isNotEmpty()
    // The details sheet shows the Library's current copy of its track. A copy kept from when it
    // opened went stale once a play count or favorite changed, and Play then found no list entry
    // equal to it and did nothing (#136 R28).
    var detailsTrackId by remember { mutableStateOf<Long?>(null) }
    var removeLyricsTrackId by rememberSaveable { mutableStateOf<Long?>(null) }
    val detailsTrack = remember(state.tracks, detailsTrackId) {
        detailsTrackId?.let { id -> state.tracks.firstOrNull { it.id == id } }
    }
    // A track that left the Library closes its sheet, which must not open again if it comes back.
    if (detailsTrackId != null && detailsTrack == null) SideEffect { detailsTrackId = null }
    var browseModeName by rememberSaveable { mutableStateOf(LibraryBrowseMode.SONGS.name) }
    var sortOrderName by rememberSaveable { mutableStateOf(LibrarySortOrder.TITLE.name) }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var favoriteCustomOrder by rememberSaveable { mutableStateOf(true) }
    var favoriteSortName by rememberSaveable { mutableStateOf(LibrarySortOrder.TITLE.name) }
    var selectedCollectionKey by rememberSaveable { mutableStateOf<String?>(null) }
    var orderTarget by remember { mutableStateOf<Pair<Long?, List<AudioTrack>>?>(null) }
    var orderSaving by remember { mutableStateOf(false) }
    var orderSaveFailed by remember { mutableStateOf(false) }
    var orderSaved by remember { mutableStateOf(false) }
    val orderScope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) { context.getSharedPreferences("library-browse", 0) }
    var alphabetEnabled by remember { mutableStateOf(preferences.getBoolean("alphabet-index", true)) }
    val sourceTracks = state.tracks
    LaunchedEffect(projections, sourceTracks) {
        val held = projections.title
        projections.title = withContext(Dispatchers.Default) {
            val keys = libraryTitleKeys(sourceTracks)
            if (held?.keys == keys) held else LibraryTitleProjection(keys, LibraryTitleIndex.build(sourceTracks))
        }
    }
    var showCreatePlaylist by rememberSaveable { mutableStateOf(false) }
    var playlistToEdit by remember { mutableStateOf<LibraryPlaylist?>(null) }
    val browseMode = LibraryBrowseMode.valueOf(browseModeName)
    val rootSortOrder = LibrarySortOrder.valueOf(sortOrderName)
    val favoriteSortOrder = LibrarySortOrder.valueOf(favoriteSortName)
    val sortOrder = if (favoritesOnly) favoriteSortOrder else rootSortOrder
    val projectionInput = LibraryProjectionInput(
        tracks = state.tracks,
        playlists = state.playlists,
        query = query,
        browseMode = browseMode,
        rootSortOrder = rootSortOrder,
        favoriteSortOrder = favoriteSortOrder,
        favoriteCustomOrder = favoriteCustomOrder,
        title = projections.title,
        artistNames = projections.artistNames(artistSplit),
    )
    val projection = rememberLibraryProjection(projections, projectionInput)
    val projectionSettled = projection.input == projectionInput
    SideEffect { libraryProjectionSettled.set(projectionSettled) }
    DisposableEffect(Unit) { onDispose { libraryProjectionSettled.set(true) } }
    // The list on screen may still be the last mode's or the last query's until the new one is ready.
    val shownMode = projection.input.browseMode
    val shownQuery = projection.input.query
    val favoriteVisibleTracks = projection.favoriteVisibleTracks
    val rootVisibleTracks = projection.rootVisibleTracks
    val visibleTracks = if (favoritesOnly) favoriteVisibleTracks else rootVisibleTracks
    val filteredTracks = if (favoritesOnly) projection.favoriteTracks else projection.searchedTracks
    val collections = projection.collections
    // The saved order reaches the list with its next lists. Until then the edited order stays, so the
    // rows do not step back to the old order for a moment.
    if (orderSaved && projectionSettled) {
        SideEffect {
            orderSaved = false
            orderSaving = false
            orderTarget = null
        }
    }
    val selectedCollection = remember(projection, selectedCollectionKey) {
        collections.firstOrNull { it.key == selectedCollectionKey }
    }
    // A new split setting gives most artists a new key (#191 C3). An open artist page it removed
    // closes for good, so its old key neither takes the next Back nor reopens it with a later setting.
    // The setting changes in Settings while the Library is not composed, so the setting the key was
    // read under is saved with it (R3-C1). The hash of its Boolean and string lists is the same in
    // every process.
    val artistSplitHash = artistSplit.hashCode()
    var keyedArtistSplitHash by rememberSaveable { mutableIntStateOf(artistSplitHash) }
    if (keyedArtistSplitHash != artistSplitHash && projection.input.artistNames === projectionInput.artistNames) {
        SideEffect {
            if (selectedCollection == null) selectedCollectionKey = null
            keyedArtistSplitHash = artistSplitHash
        }
    }
    // Back closes what is shown: a key whose collection is gone shows nothing, so it must not take Back.
    BackHandler(enabled = orderTarget != null || selectedCollection != null || showSearch || favoritesOnly) {
        if (!orderSaving) {
            when {
                orderTarget != null -> orderTarget = null
                selectedCollection != null -> selectedCollectionKey = null
                showSearch -> {
                    query = ""
                    searchOpen = false
                }
                else -> {
                    favoritesOnly = false
                    query = ""
                }
            }
        }
    }
    // An open album tints the whole page from its cover, as Now does; every other view stays paper.
    val openAlbum = selectedCollection?.takeIf { browseMode == LibraryBrowseMode.ALBUMS && !favoritesOnly }
    val pageBackground = rememberAlbumBackground(
        track = openAlbum?.tracks?.firstOrNull(),
        dark = MaterialTheme.colorScheme.background.luminance() < .5f,
        motionPolicy = appliedMotionPolicy,
    )
    SideEffect { onPageBackgroundChange(pageBackground) }
    val isFavoriteList = favoritesOnly && browseMode == LibraryBrowseMode.SONGS && selectedCollection == null
    val isPlaylist = selectedCollection?.playlistId != null
    val contentView = selectedCollection?.let { LibraryContentView.Collection(it.key) }
        ?: if (isFavoriteList) LibraryContentView.Favorites else LibraryContentView.Root

    val folderSources = state.sources.filter { it.kind == LibrarySourceKind.FOLDER }
    var showSourceManager by rememberSaveable { mutableStateOf(false) }
    // #249: the GitHub build's whole-storage scan; in the Play build only rows an earlier GitHub install found.
    val storageScan = LocalStorageScan.current?.let { rememberStorageScanFlow(it, onRescan) }
    val storageEnabled = storageScan?.let { it.scan.enabled.collectAsStateWithLifecycle().value } == true
    val storageSource = state.sources.firstOrNull { it.kind == LibrarySourceKind.STORAGE }
    val storageRow = when {
        storageScan != null -> if (storageEnabled) {
            StorageSourceRow.Scan(storageSource, needsPermission = storageScan.access != StorageScanAccess.GRANTED)
        } else {
            null
        }
        storageSource != null && storageSource.trackCount > 0 -> StorageSourceRow.OtherBuild(storageSource.trackCount)
        else -> null
    }

    Column(modifier = modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = favoritesOnly,
            transitionSpec = { libraryHierarchyTransition(targetState, appliedMotionPolicy) },
            label = "vesqen.library-header-hierarchy",
        ) { showingFavorites ->
            val browsing = state.tracks.isNotEmpty() && orderTarget == null
            LibraryHeader(
                favoritesOnly = showingFavorites,
                navigationEnabled = !orderSaving,
                searchOpen = showSearch,
                onToggleSearch = if (browsing) {
                    {
                        if (showSearch) query = ""
                        searchOpen = !showSearch
                    }
                } else {
                    null
                },
                sortButton = if (browsing) {
                    {
                        LibrarySortButton(
                            sortOrder = sortOrder,
                            onSortOrderChanged = {
                                if (favoritesOnly) { favoriteSortName = it.name; favoriteCustomOrder = false }
                                else sortOrderName = it.name
                            },
                            customOrderAvailable = isFavoriteList || isPlaylist,
                            customOrderActive = (isFavoriteList && favoriteCustomOrder) || isPlaylist,
                            manualOnly = isPlaylist,
                            onCustomOrder = { favoriteCustomOrder = true },
                            showAlphabetOption = !favoritesOnly && browseMode == LibraryBrowseMode.SONGS && selectedCollection == null,
                            alphabetEnabled = alphabetEnabled,
                            onToggleAlphabet = {
                                alphabetEnabled = !alphabetEnabled
                                preferences.edit().putBoolean("alphabet-index", alphabetEnabled).apply()
                            },
                        )
                    }
                } else {
                    null
                },
                onOpenFavorites = {
                    favoritesOnly = true
                    browseModeName = LibraryBrowseMode.SONGS.name
                    selectedCollectionKey = null
                    query = ""
                    searchOpen = false
                },
                onBack = {
                    if (orderTarget != null) {
                        orderTarget = null
                    } else {
                        favoritesOnly = false
                        query = ""
                        searchOpen = false
                    }
                },
                onAddLibraryFolder = onAddLibraryFolder,
                onManageSources = if (folderSources.isEmpty() && storageRow == null) null else ({ showSourceManager = true }),
                onRescan = onRescan,
                sourceActionsEnabled = !state.isLoading && orderTarget == null,
            )
        }
        var showUnmatchedRecords by rememberSaveable { mutableStateOf(false) }
        // Once every record is handled the sheet goes; a later record waits for the line again (#191 D10).
        LaunchedEffect(state.unmatchedRecords.isEmpty()) {
            if (state.unmatchedRecords.isEmpty()) showUnmatchedRecords = false
        }
        // #191 C2: the access notice and, further down, the sources card take at most half the height
        // left and scroll inside it. At 320 x 533 dp and 2.0x text the card with the unmatched-records
        // line otherwise left the songs no height. A scanning card can reach the limit at normal text
        // on a small phone too, so the two short notices below stay outside, always in view (R3-C2).
        Column(
            modifier = Modifier
                .atMostShareOfRemainingHeight(HeaderNoticesShare)
                .verticalScroll(rememberScrollState())
                .testTag("vesqen.library.notices"),
        ) {
            // An empty library without device access makes the request its main button, so the
            // notice would only compete with it there.
            if (state.musicAccess != MusicAccess.GRANTED && !(state.tracks.isEmpty() && !state.isLoading && !state.loadingFailed)) {
                DeviceMusicAccessNotice(
                    denied = state.musicAccess == MusicAccess.DENIED,
                    onRequestMusicAccess = onRequestMusicAccess,
                    onOpenAppSettings = onOpenAppSettings,
                )
            }
        }
        if (!state.notificationsAllowed && playback.hasActiveTrack) {
            NotificationNotice(onOpenNotificationSettings = onOpenNotificationSettings)
        }
        if (state.catalogMutationFailed) {
            LibraryMutationFailureNotice()
        }
        if (showSourceManager) {
            LibrarySourcesSheet(
                folders = folderSources,
                storage = storageRow,
                onTurnOffStorage = { storageScan?.turnOff() },
                onRemoveStorage = {
                    onRemoveStorageSource()
                    if (folderSources.isEmpty()) showSourceManager = false
                },
                scanInProgress = state.isLoading,
                onDismiss = { showSourceManager = false },
                onAddLibraryFolder = {
                    showSourceManager = false
                    onAddLibraryFolder()
                },
                onRemove = { sourceId ->
                    onRemoveLibraryFolder(sourceId)
                    if (folderSources.size == 1) showSourceManager = false
                },
            )
        }
        storageScan?.let { StorageScanDialogs(it, onRemoveStorageSource) }
        // Kept outside the card: the sheet lists every record, and it stays open while the user works
        // through them, even once the card has nothing else to show.
        if (showUnmatchedRecords && state.unmatchedRecords.isNotEmpty()) {
            UnmatchedRecordsSheet(
                records = state.unmatchedRecords,
                playlists = state.playlists,
                onDismiss = { showUnmatchedRecords = false },
                onAssign = onAssignUnmatchedRecord,
                onDiscard = onDiscardUnmatchedRecord,
            )
        }
        if (state.tracks.isNotEmpty() && orderTarget == null) {
            if (showSearch) {
                LibrarySearchField(query = query, onQueryChange = { query = it }, requestFocus = query.isEmpty())
            }
            LibraryBrowseTabs(
                browseMode = browseMode,
                favoritesOnly = favoritesOnly,
                trackCount = filteredTracks.size,
                reduceMotion = appliedMotionPolicy.reduceMotion,
                onBrowseModeChanged = { mode ->
                    favoritesOnly = false
                    browseModeName = mode.name
                    selectedCollectionKey = null
                },
            )
        }
        // #35: an empty or one-song list has no order to edit, so it shows no dimmed button.
        val orderableCount = (selectedCollection?.tracks ?: visibleTracks).size
        if ((isFavoriteList || isPlaylist) && (orderTarget != null || orderableCount > 1)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (orderTarget == null) {
                    TextButton(
                        onClick = {
                            orderSaveFailed = false
                            orderTarget = selectedCollection?.let { it.playlistId to it.tracks } ?: (null to visibleTracks)
                        },
                        // The editor starts from the rows on screen, and saving it replaces the stored order, so
                        // those rows must already be the ones asked for.
                        enabled = projectionSettled && query.isBlank() && (!favoritesOnly || favoriteCustomOrder),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.library.edit-order"),
                    ) { Text(stringResource(R.string.edit_track_order)) }
                } else {
                    Text(stringResource(R.string.drag_track_order), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { orderTarget = null }, enabled = !orderSaving, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
                    TextButton(
                        onClick = {
                            val target = orderTarget ?: return@TextButton
                            orderSaving = true
                            orderSaveFailed = false
                            orderScope.launch {
                                var saved = false
                                try {
                                    saved = onSaveTrackOrder(target.first, target.second.map(AudioTrack::id))
                                    if (saved) orderSaved = true else orderSaveFailed = true
                                } finally { if (!saved) orderSaving = false }
                            }
                        },
                        enabled = !orderSaving,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.library.save-order"),
                    ) { Text(stringResource(R.string.save)) }
                }
            }
            if (orderTarget != null && orderSaveFailed) Text(
                stringResource(R.string.track_order_save_failed), Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
            )
        }
        // Only for something that needs the listener, and managing folders otherwise lives in the menu.
        // It is about the whole library, so it follows the tabs on the root lists: a folder, an album
        // or favorites starts with its own back row instead.
        val cardMillis = if (appliedMotionPolicy.reduceMotion) appliedMotionPolicy.stateChangeMillis else 180
        AnimatedVisibility(
            visible = contentView == LibraryContentView.Root && (
                state.scanProgress != null ||
                    state.sources.any { it.scanState == LibraryScanState.FAILED } ||
                    folderSources.any { !it.isAvailable } ||
                    state.promptsUnmatchedRecords
                ),
            modifier = Modifier.atMostShareOfRemainingHeight(HeaderNoticesShare),
            enter = if (appliedMotionPolicy.reduceMotion) {
                fadeIn(tween(cardMillis))
            } else {
                fadeIn(tween(cardMillis)) + expandVertically(tween(cardMillis, easing = LibraryHierarchyEasing))
            },
            exit = if (appliedMotionPolicy.reduceMotion) {
                fadeOut(tween(cardMillis))
            } else {
                fadeOut(tween(cardMillis)) + shrinkVertically(tween(cardMillis, easing = LibraryHierarchyEasing))
            },
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                LibrarySourcesCard(
                    state = state,
                    onManageSources = { showSourceManager = true },
                    onPauseLibraryScan = onPauseLibraryScan,
                    onResumeLibraryScan = onResumeLibraryScan,
                    onReviewUnmatchedRecords = { showUnmatchedRecords = true },
                    onDismissUnmatchedRecords = onDismissUnmatchedRecords,
                )
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            AnimatedContent(
                targetState = contentView,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    libraryHierarchyTransition(
                        forward = targetState.depth > initialState.depth,
                        motionPolicy = appliedMotionPolicy,
                    )
                },
                label = "vesqen.library-content-hierarchy",
            ) { activeView ->
                val activeFavorites = activeView == LibraryContentView.Favorites
                val activeVisibleTracks = if (activeFavorites) favoriteVisibleTracks else rootVisibleTracks
                val activeCollection = (activeView as? LibraryContentView.Collection)?.let { view ->
                    val current = collections.firstOrNull { it.key == view.key }
                    val transitionSnapshot = remember(view.key) { current }
                    // Keep the outgoing collection alive until AnimatedContent disposes its
                    // provider. Otherwise a disappearing collection can fall through to the
                    // incoming root list and use the same saveable-state key twice.
                    current ?: transitionSnapshot
                }
                when {
                    state.isLoading && state.tracks.isEmpty() -> LibraryLoading()
                    state.loadingFailed && state.tracks.isEmpty() -> VesqenEmptyState(
                        title = stringResource(R.string.library_load_failed),
                        body = stringResource(
                            if (playback.hasActiveTrack) {
                                R.string.library_load_failed_playback_continues
                            } else {
                                R.string.library_load_failed_body
                            },
                        ),
                        actionLabel = stringResource(R.string.try_again),
                        onAction = onRescan,
                        modifier = Modifier.padding(horizontal = VesqenSpacing.lg),
                    )

                    state.tracks.isEmpty() && state.musicAccess == MusicAccess.GRANTED -> VesqenEmptyState(
                        title = stringResource(R.string.no_local_music),
                        body = stringResource(R.string.no_local_music_body),
                        actionLabel = stringResource(R.string.add_music_folder),
                        onAction = onAddLibraryFolder,
                        // #249: the GitHub build's second way in, while the scan is off and can run here.
                        secondaryActionLabel = stringResource(R.string.settings_full_scan).takeIf {
                            storageScan != null && !storageEnabled && storageScan.access != StorageScanAccess.UNAVAILABLE
                        },
                        onSecondaryAction = { storageScan?.turnOn() },
                        secondaryActionTestTag = "vesqen.library.empty.storage-scan",
                        modifier = Modifier.padding(horizontal = VesqenSpacing.lg),
                    )

                    // #35: without device access nothing was searched yet, so it does not say "not found".
                    // Allowing access is what most people need first, so it is the main button; a
                    // folder stays the second way in (first-launch feedback, 2026-10-13).
                    state.tracks.isEmpty() -> VesqenEmptyState(
                        title = stringResource(R.string.library_no_access_title),
                        body = stringResource(R.string.library_no_access_body),
                        actionLabel = stringResource(
                            if (state.musicAccess == MusicAccess.DENIED) R.string.allow_music_access_in_settings
                            else R.string.device_music_access_compact,
                        ),
                        onAction = if (state.musicAccess == MusicAccess.DENIED) onOpenAppSettings else onRequestMusicAccess,
                        actionTestTag = "vesqen.permission.request",
                        secondaryActionLabel = stringResource(R.string.add_music_folder),
                        onSecondaryAction = onAddLibraryFolder,
                        secondaryActionTestTag = "vesqen.library.empty.add-folder",
                        modifier = Modifier.padding(horizontal = VesqenSpacing.lg),
                    )

                    // Tracks have arrived, and their first lists are still being worked out.
                    projection.input.tracks.isEmpty() -> LibraryLoading()

                    browseMode == LibraryBrowseMode.PLAYLISTS && state.playlists.isEmpty() -> VesqenEmptyState(
                        title = stringResource(R.string.no_playlists_title),
                        body = stringResource(R.string.no_playlists_body),
                        actionLabel = stringResource(R.string.create_playlist),
                        onAction = { showCreatePlaylist = true },
                        modifier = Modifier.padding(horizontal = VesqenSpacing.lg),
                    )

                    activeFavorites && shownQuery.isBlank() && activeVisibleTracks.isEmpty() -> VesqenEmptyState(
                        title = stringResource(R.string.library_favorites),
                        body = stringResource(R.string.library_favorites_empty),
                        actionLabel = stringResource(R.string.show_all_music),
                        onAction = { favoritesOnly = false },
                        primaryAction = false,
                        modifier = Modifier.padding(horizontal = VesqenSpacing.lg),
                    )

                    activeVisibleTracks.isEmpty() && shownMode != LibraryBrowseMode.PLAYLISTS -> VesqenEmptyState(
                        title = stringResource(R.string.no_search_results),
                        body = stringResource(R.string.no_search_results_body),
                        actionLabel = stringResource(R.string.clear_search),
                        onAction = { query = "" },
                        primaryAction = false,
                        modifier = Modifier.padding(horizontal = VesqenSpacing.lg),
                    )

                    activeCollection != null && shownMode == LibraryBrowseMode.ALBUMS -> {
                        listStateHolder.SaveableStateProvider(key = "collection:${activeCollection.key}") {
                            AlbumPage(
                                album = activeCollection,
                                playback = playback,
                                onBack = { selectedCollectionKey = null },
                                onPlayQueue = onPlayQueue,
                                onTrackMore = { detailsTrackId = it.id },
                            )
                        }
                    }

                    activeCollection != null -> listStateHolder.SaveableStateProvider(
                        key = "collection:${activeCollection.key}",
                    ) {
                        CollectionTrackList(
                            collection = activeCollection.copy(
                                tracks = orderTarget?.second ?: activeCollection.tracks,
                            ),
                            playback = playback,
                            onBack = {
                                if (orderTarget != null) {
                                    if (!orderSaving) orderTarget = null
                                } else {
                                    selectedCollectionKey = null
                                }
                            },
                            folderScope = if (shownMode == LibraryBrowseMode.FOLDERS) continueFolders else null,
                            onFolderScopeChanged = { continueFolders = it },
                            onPlayQueue = { tracks, index ->
                                val selected = tracks.getOrNull(index)
                                if (shownMode == LibraryBrowseMode.FOLDERS && continueFolders && selected != null) {
                                    planFolderPlayback(collections, activeCollection.key, selected.id)?.let { plan ->
                                        onPlayQueue(plan.tracks, plan.startIndex)
                                    }
                                } else {
                                    onPlayQueue(tracks, index)
                                }
                            },
                            onTrackSelected = { track ->
                                if (shownMode == LibraryBrowseMode.FOLDERS && continueFolders) {
                                    planFolderPlayback(collections, activeCollection.key, track.id)?.let { plan ->
                                        onPlayQueue(plan.tracks, plan.startIndex)
                                    }
                                } else {
                                    onPlayQueue(activeCollection.tracks, activeCollection.tracks.indexOf(track))
                                }
                            },
                            onTrackMore = { detailsTrackId = it.id },
                            editing = orderTarget != null,
                            saving = orderSaving,
                            onReorder = { tracks -> orderTarget = orderTarget?.copy(second = tracks) },
                            onEditPlaylist = activeCollection.playlistId
                                ?.takeIf { orderTarget == null }
                                ?.let { playlistId ->
                                    { playlistToEdit = state.playlists.firstOrNull { it.id == playlistId } }
                                },
                        )
                    }

                    activeFavorites || shownMode == LibraryBrowseMode.SONGS -> listStateHolder.SaveableStateProvider(
                        key = if (activeFavorites) "tracks:favorites" else "tracks:root",
                    ) {
                        LibraryTrackList(
                            tracks = orderTarget?.second ?: activeVisibleTracks,
                            editing = orderTarget != null,
                            saving = orderSaving,
                            onReorder = { tracks -> orderTarget = orderTarget?.copy(second = tracks) },
                            currentTrackId = playback.trackId,
                            isPlaying = playback.isPlaying,
                            alphabetSections = if (alphabetEnabled && !activeFavorites) {
                                projection.alphabetSections
                            } else {
                                emptyMap()
                            },
                            onTrackSelected = { track ->
                                onPlayQueue(activeVisibleTracks, activeVisibleTracks.indexOf(track))
                            },
                            onTrackMore = { detailsTrackId = it.id },
                        )
                    }

                    else -> listStateHolder.SaveableStateProvider(key = "collections:${shownMode.name}") {
                        CollectionList(
                            mode = shownMode,
                            collections = collections,
                            shelf = projection.albumShelf,
                            onCollectionSelected = { selectedCollectionKey = it.key },
                            onCreatePlaylist = if (shownMode == LibraryBrowseMode.PLAYLISTS) {
                                { showCreatePlaylist = true }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
    }

    // Read only while the details are open, which names the source (owner decisions 6 and 12).
    val detailsLyrics = rememberTrackLyrics(detailsTrack, lyrics, loadLyrics)
    detailsTrack?.let { track ->
        val playlistId = selectedCollection?.playlistId
        val playlistTrackIndex = selectedCollection?.tracks?.indexOfFirst { it.id == track.id } ?: -1
        val storedPlaylistOrder = state.playlists.firstOrNull { it.id == playlistId }?.trackIds.orEmpty()
        TrackDetailsSheet(
            track = track,
            playlists = state.playlists,
            onDismiss = { detailsTrackId = null },
            onPlay = {
                val queue = selectedCollection?.tracks ?: visibleTracks
                val index = queue.indexOfFirst { it.id == track.id }
                if (index >= 0) onPlayQueue(queue, index)
                detailsTrackId = null
            },
            onToggleFavorite = {
                onToggleFavorite(track.id, !track.isFavorite)
                detailsTrackId = null
            },
            onPlayNext = {
                onPlayNext(track)
                detailsTrackId = null
            },
            onAddToQueue = {
                onAddToQueue(track)
                detailsTrackId = null
            },
            queueActionsEnabled = playback.isControllerReady,
            onAddToPlaylist = { targetPlaylistId ->
                onAddTrackToPlaylist(targetPlaylistId, track.id)
                detailsTrackId = null
            },
            onRemoveFromPlaylist = playlistId?.let {
                {
                    onRemoveTrackFromPlaylist(it, track.id)
                    detailsTrackId = null
                }
            },
            onMoveUp = if (playlistId != null && query.isBlank() && !favoritesOnly && playlistTrackIndex > 0) {
                {
                    onMovePlaylistTrack(playlistId, storedPlaylistOrder.indexOf(track.id), storedPlaylistOrder.indexOf(selectedCollection.tracks[playlistTrackIndex - 1].id))
                    detailsTrackId = null
                }
            } else null,
            onMoveDown = if (
                playlistId != null && query.isBlank() && !favoritesOnly &&
                playlistTrackIndex >= 0 &&
                playlistTrackIndex < selectedCollection.tracks.lastIndex
            ) {
                {
                    onMovePlaylistTrack(playlistId, storedPlaylistOrder.indexOf(track.id), storedPlaylistOrder.indexOf(selectedCollection.tracks[playlistTrackIndex + 1].id))
                    detailsTrackId = null
                }
            } else null,
            lyrics = detailsLyrics,
            // Every Library action closes the sheet; the picker's result does not depend on it.
            onImportLyrics = {
                onImportLyrics(track)
                detailsTrackId = null
            },
            onRemoveLyrics = if (track.id in lyrics.imported.trackIds) {
                {
                    removeLyricsTrackId = track.id
                    detailsTrackId = null
                }
            } else null,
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
            tag = "vesqen.library.remove-lyrics-confirm",
        )
    }

    if (showCreatePlaylist) {
        PlaylistNameDialog(
            title = stringResource(R.string.create_playlist),
            initialName = "",
            confirmLabel = stringResource(R.string.create),
            playlists = state.playlists,
            onDismiss = { showCreatePlaylist = false },
            onConfirm = { name ->
                onCreatePlaylist(name)
                showCreatePlaylist = false
            },
        )
    }
    playlistToEdit?.let { playlist ->
        PlaylistEditDialog(
            playlist = playlist,
            playlists = state.playlists,
            onDismiss = { playlistToEdit = null },
            onRename = { name ->
                onRenamePlaylist(playlist.id, name)
                playlistToEdit = null
            },
            onDelete = {
                onDeletePlaylist(playlist.id)
                selectedCollectionKey = null
                playlistToEdit = null
            },
        )
    }
}

// B · Paper & Sound §5: text tabs 20 dp apart, the selected one in ink over a 2 dp ink rule, the
// rest muted; no pills or filled blocks. The row scrolls sideways and keeps the selection in view.
@Composable
private fun LibraryBrowseTabs(
    browseMode: LibraryBrowseMode,
    favoritesOnly: Boolean,
    trackCount: Int,
    reduceMotion: Boolean,
    onBrowseModeChanged: (LibraryBrowseMode) -> Unit,
) {
    if (favoritesOnly) {
        Text(
            pluralStringResource(R.plurals.library_song_total, trackCount, trackCount),
            modifier = Modifier.padding(horizontal = VesqenSpacing.lg, vertical = VesqenSpacing.xs),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val hairline = LocalVesqenColors.current.hairline
    // #416 L-7: the row's 24 dp margin lies inside the scroll, and bringing only the selected tab into
    // view cut "Songs" to "ongs" after Playlists and left it on the screen edge when chosen again. The
    // row now scrolls the tab and its margin into view itself, from where each tab was placed.
    val scroll = rememberScrollState()
    val margin = with(LocalDensity.current) { LibraryTabMargin.roundToPx() }
    val layoutDirection = LocalLayoutDirection.current
    val tabSpans = remember { mutableStateMapOf<LibraryBrowseMode, Pair<Int, Int>>() }
    LaunchedEffect(browseMode) {
        val (start, end) = snapshotFlow { tabSpans[browseMode]?.takeIf { scroll.viewportSize > 0 } }.filterNotNull().first()
        val target = libraryTabScrollTarget(start, end, margin, scroll.value, scroll.viewportSize, scroll.maxValue)
        if (reduceMotion) scroll.scrollTo(target) else scroll.animateScrollTo(target, tween(VesqenMotion.StateChangeMillis))
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val y = size.height - .5.dp.toPx()
                drawLine(hairline, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
            // Only the side with more tabs beyond it fades, so a cut label reads as more to scroll.
            .scrollEdgeFade(scroll, Orientation.Horizontal, length = LibraryTabMargin)
            .horizontalScroll(scroll)
            .padding(horizontal = LibraryTabMargin)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        LibraryBrowseMode.entries.forEach { mode ->
            TextTab(
                label = stringResource(mode.labelResource()),
                selected = mode == browseMode,
                onClick = { onBrowseModeChanged(mode) },
                modifier = Modifier
                    .onPlaced { placed ->
                        val row = placed.parentLayoutCoordinates ?: return@onPlaced
                        val start = libraryTabStart(
                            x = placed.positionInParent().x.roundToInt(),
                            width = placed.size.width,
                            rowWidth = row.size.width,
                            margin = margin,
                            layoutDirection = layoutDirection,
                        )
                        val span = start to start + placed.size.width
                        if (tabSpans[mode] != span) tabSpans[mode] = span
                    }
                    .testTag("vesqen.library.mode.${mode.name.lowercase()}"),
            )
        }
    }
}

private val LibraryTabMargin = VesqenSpacing.lg

/**
 * #416 L-7: how far a tab begins from the start of the scrolled content, its [margin] included.
 * [x] is the tab's left edge inside the row of [rowWidth], as placement reports it in either layout
 * direction. ScrollState counts from the start edge, which is the right one in a right-to-left
 * layout, so there the tab's start is its distance from the row's right edge.
 */
internal fun libraryTabStart(x: Int, width: Int, rowWidth: Int, margin: Int, layoutDirection: LayoutDirection): Int =
    margin + if (layoutDirection == LayoutDirection.Rtl) rowWidth - x - width else x

/**
 * #416 L-7: where the tab row scrolls so the tab from [start] to [end] (from the content's start
 * edge, see [libraryTabStart]) shows whole with [margin] on both sides. A tab already in view keeps
 * the row still. With the row's own margin equal to [margin], the first tab scrolls to 0 and the
 * last to [max]. A tab wider than the window shows its start.
 */
internal fun libraryTabScrollTarget(start: Int, end: Int, margin: Int, current: Int, viewport: Int, max: Int): Int {
    val wantedStart = start - margin
    val wantedEnd = end + margin
    val target = when {
        wantedStart < current -> wantedStart
        wantedEnd > current + viewport -> minOf(wantedEnd - viewport, wantedStart)
        else -> current
    }
    return target.coerceIn(0, max.coerceAtLeast(0))
}

@Composable
private fun LibrarySortButton(
    sortOrder: LibrarySortOrder,
    onSortOrderChanged: (LibrarySortOrder) -> Unit,
    customOrderAvailable: Boolean,
    customOrderActive: Boolean,
    manualOnly: Boolean,
    onCustomOrder: () -> Unit,
    showAlphabetOption: Boolean,
    alphabetEnabled: Boolean,
    onToggleAlphabet: () -> Unit,
) {
    var showSortMenu by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { showSortMenu = true },
            modifier = Modifier.size(48.dp).testTag("vesqen.library.sort"),
        ) {
            Icon(
                imageVector = Icons.Outlined.SwapVert,
                contentDescription = stringResource(R.string.sort_library),
            )
        }
        DropdownMenu(
            expanded = showSortMenu,
            onDismissRequest = { showSortMenu = false },
        ) {
            if (customOrderAvailable) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.custom_track_order)) },
                    onClick = { onCustomOrder(); showSortMenu = false },
                    trailingIcon = if (customOrderActive) { { Icon(Icons.Filled.Check, null) } } else null,
                    modifier = Modifier.semantics { selected = customOrderActive },
                )
            }
            // The index switch is a display option, so a line sets it apart from the orders. The
            // current order gets a trailing check, which leaves every label on the same edge (#35).
            if (showAlphabetOption) {
                DropdownMenuItem(
                    text = { Text(stringResource(if (alphabetEnabled) R.string.hide_alphabet_index else R.string.show_alphabet_index)) },
                    onClick = { onToggleAlphabet(); showSortMenu = false },
                )
                if (!manualOnly) HorizontalDivider()
            }
            LibrarySortOrder.entries.filter { !manualOnly }.forEach { order ->
                DropdownMenuItem(
                    text = { Text(stringResource(order.labelResource())) },
                    onClick = {
                        onSortOrderChanged(order)
                        showSortMenu = false
                    },
                    trailingIcon = if (order == sortOrder && !customOrderActive) {
                        { Icon(Icons.Filled.Check, contentDescription = null) }
                    } else null,
                    modifier = Modifier.semantics { selected = order == sortOrder && !customOrderActive },
                )
            }
        }
    }
}

// B · Paper & Sound: list views share one row, a serif title over a muted meta line with a hairline
// below and a chevron at the end, inside the 24 dp page margin. Albums add the recently-added shelf
// above the full list; the shelf scrolls sideways edge to edge, so rows carry the margin themselves.
@Composable
private fun CollectionList(
    mode: LibraryBrowseMode,
    collections: List<LibraryCollection>,
    shelf: List<LibraryCollection>,
    onCollectionSelected: (LibraryCollection) -> Unit,
    onCreatePlaylist: (() -> Unit)?,
) {
    // Shared by every row, as in LibraryTrackList: a painter per row drew its own icon bitmap, and
    // the fallback cover is one picture per size instead of strokes in every row.
    val chevron = rememberVectorPainter(Icons.AutoMirrored.Outlined.KeyboardArrowRight)
    val rowFallback = rememberTwinPathsPainter()
    val shelfFallback = rememberTwinPathsPainter()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = VesqenSpacing.xs, bottom = VesqenSpacing.md),
    ) {
        if (shelf.isNotEmpty()) {
            item(key = "shelf-label", contentType = "label") {
                LibrarySectionLabel(stringResource(R.string.library_recently_added))
            }
            item(key = "shelf", contentType = "shelf") {
                LazyRow(
                    modifier = Modifier.testTag("vesqen.library.shelf"),
                    contentPadding = PaddingValues(horizontal = VesqenSpacing.lg, vertical = VesqenSpacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(shelf, key = { "shelf:${it.key}" }) { album ->
                        AlbumShelfItem(album = album, onClick = { onCollectionSelected(album) }, fallback = shelfFallback)
                    }
                }
            }
            item(key = "all-label", contentType = "label") {
                LibrarySectionLabel(stringResource(R.string.library_all_albums))
            }
        }
        onCreatePlaylist?.let { create ->
            item(key = "create-playlist") {
                Row(
                    modifier = Modifier
                        .padding(horizontal = VesqenSpacing.lg)
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .hairlineBelow()
                        .clickable(onClick = create)
                        .testTag("vesqen.library.playlist.create"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(VesqenSpacing.sm))
                    Text(
                        stringResource(R.string.create_playlist),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        items(
            items = collections,
            key = LibraryCollection::key,
            contentType = { "collection" },
        ) { collection ->
            CollectionRow(
                mode = mode,
                collection = collection,
                onClick = { onCollectionSelected(collection) },
                chevron = chevron,
                fallback = rowFallback,
            )
        }
    }
}

@Composable
private fun LibrarySectionLabel(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = VesqenSpacing.lg, end = VesqenSpacing.lg, top = VesqenSpacing.md, bottom = VesqenSpacing.xxs),
        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun AlbumShelfItem(album: LibraryCollection, onClick: () -> Unit, fallback: Painter) {
    val shadow = LocalVesqenColors.current.shadow
    Column(
        modifier = Modifier
            .width(AlbumShelfCover)
            .clickable(onClick = onClick)
            .testTag("vesqen.library.shelf.${album.key}"),
        verticalArrangement = Arrangement.spacedBy(VesqenSpacing.xs),
    ) {
        AlbumArtwork(
            track = album.tracks.first(),
            targetSize = AlbumShelfCover,
            modifier = Modifier
                .size(AlbumShelfCover)
                .shadow(2.dp, RoundedCornerShape(VesqenRadii.album), ambientColor = shadow, spotColor = shadow),
            fallbackPainter = fallback,
        )
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = album.title.ifBlank { stringResource(R.string.unknown_album) },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = album.subtitle.ifBlank { stringResource(R.string.unknown_artist) },
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CollectionRow(
    mode: LibraryBrowseMode,
    collection: LibraryCollection,
    onClick: () -> Unit,
    chevron: Painter,
    fallback: Painter,
) {
    val title = collection.title.ifBlank {
        stringResource(
            when (mode) {
                LibraryBrowseMode.ALBUMS -> R.string.unknown_album
                LibraryBrowseMode.ARTISTS -> R.string.unknown_artist
                LibraryBrowseMode.FOLDERS -> R.string.unknown_folder
                LibraryBrowseMode.GENRES -> R.string.unknown_genre
                LibraryBrowseMode.PLAYLISTS -> R.string.unknown_playlist
                LibraryBrowseMode.SONGS -> R.string.unknown_title
            },
        )
    }
    val context = LocalContext.current
    val storage = remember(collection.storageKey) { collection.storageKey?.let { folderStorageLabel(context, it) } }
    val subtitle = when (mode) {
        LibraryBrowseMode.ALBUMS -> collection.subtitle.ifBlank {
            pluralStringResource(R.plurals.collection_track_count, collection.tracks.size, collection.tracks.size)
        }
        LibraryBrowseMode.ARTISTS -> pluralStringResource(
            R.plurals.collection_album_count,
            collection.subtitle.toIntOrNull() ?: 0,
            collection.subtitle.toIntOrNull() ?: 0,
        )
        // The title is the folder's own name; its path follows the track count. When another folder has
        // the same name and path, its storage comes before the path, which a narrow row cuts off (#218).
        LibraryBrowseMode.FOLDERS -> listOf(
            pluralStringResource(R.plurals.collection_track_count, collection.tracks.size, collection.tracks.size),
            storage.orEmpty(),
            collection.subtitle,
        ).filter(String::isNotBlank).joinToString(" · ")
        else -> pluralStringResource(
            R.plurals.collection_track_count,
            collection.tracks.size,
            collection.tracks.size,
        )
    }
    Row(
        modifier = Modifier
            .padding(horizontal = VesqenSpacing.lg)
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .hairlineBelow()
            .clickable(onClick = onClick)
            .padding(vertical = VesqenSpacing.xs)
            .testTag("vesqen.library.collection.${collection.key}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mode == LibraryBrowseMode.ALBUMS) {
            collection.tracks.firstOrNull()?.let { track ->
                AlbumArtwork(track = track, targetSize = 48.dp, modifier = Modifier.size(48.dp), fallbackPainter = fallback)
                Spacer(Modifier.width(VesqenSpacing.sm))
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            painter = chevron,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// B · Paper & Sound album page: the cover above a paper-raised card (18 dp corners) with the serif
// title, "artist · format" and the Moss play button, then numbered 48 dp rows with tabular numbers.
// The page itself takes the cover tint (see onPageBackgroundChange).
@Composable
private fun AlbumPage(
    album: LibraryCollection,
    playback: PlaybackSnapshot,
    onBack: () -> Unit,
    onPlayQueue: (List<AudioTrack>, Int) -> Unit,
    onTrackMore: (AudioTrack) -> Unit,
) {
    val card = MaterialTheme.colorScheme.surface
    val shadow = LocalVesqenColors.current.shadow
    val title = album.title.ifBlank { stringResource(R.string.unknown_album) }
    val artist = album.subtitle.ifBlank { stringResource(R.string.unknown_artist) }
    val meta = remember(artist, album.tracks) {
        listOfNotNull(artist, nowFormatSummary(album.tracks.firstOrNull())).joinToString(" · ")
    }
    // Shared by every row, as in LibraryTrackList: a painter per row drew its own icon bitmap.
    val moreIcon = rememberVectorPainter(Icons.Filled.MoreVert)
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("vesqen.library.album"),
        contentPadding = PaddingValues(bottom = VesqenSpacing.md),
    ) {
        item(key = "back") {
            Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = VesqenSpacing.xxs)) {
                IconButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart).size(48.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                }
            }
        }
        album.tracks.firstOrNull()?.let { cover ->
            item(key = "cover") {
                AlbumArtwork(
                    track = cover,
                    targetSize = AlbumShelfCover,
                    modifier = Modifier
                        .padding(start = VesqenSpacing.lg, top = VesqenSpacing.xxs, bottom = VesqenSpacing.md)
                        .size(AlbumShelfCover)
                        .shadow(12.dp, RoundedCornerShape(VesqenRadii.album), ambientColor = shadow, spotColor = shadow),
                )
            }
        }
        item(key = "card-head") {
            Row(
                modifier = Modifier
                    .padding(horizontal = 14.dp)
                    .fillMaxWidth()
                    .background(card, RoundedCornerShape(topStart = VesqenRadii.surface, topEnd = VesqenRadii.surface))
                    .padding(start = VesqenSpacing.md, end = VesqenSpacing.md, top = 18.dp, bottom = VesqenSpacing.sm),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(VesqenSpacing.sm),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(VesqenSpacing.xxs)) {
                    Text(title, style = MaterialTheme.typography.displaySmall, modifier = Modifier.testTag("vesqen.library.album.title").semantics { heading() })
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FilledIconButton(
                    onClick = { onPlayQueue(album.tracks, 0) },
                    enabled = album.tracks.isNotEmpty(),
                    modifier = Modifier.size(48.dp).testTag("vesqen.library.album.play"),
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.play_album, title))
                }
            }
        }
        itemsIndexed(album.tracks, key = { _, track -> track.id }, contentType = { _, _ -> "album-track" }) { index, track ->
            AlbumTrackRow(
                number = track.trackNumber ?: (index + 1),
                track = track,
                isCurrent = track.id == playback.trackId,
                isPlaying = track.id == playback.trackId && playback.isPlaying,
                onPlay = { onPlayQueue(album.tracks, index) },
                onMore = { onTrackMore(track) },
                moreIcon = moreIcon,
                modifier = Modifier
                    .padding(horizontal = 14.dp)
                    .background(card)
                    .padding(horizontal = VesqenSpacing.md),
            )
        }
        item(key = "card-foot") {
            Spacer(
                Modifier
                    .padding(horizontal = 14.dp)
                    .fillMaxWidth()
                    // At least as tall as the corner radius, or the shape shrinks the corners to fit.
                    .height(VesqenRadii.surface)
                    .background(card, RoundedCornerShape(bottomStart = VesqenRadii.surface, bottomEnd = VesqenRadii.surface)),
            )
        }
    }
}

private val AlbumTrackTextPadding = 6.dp

@Composable
private fun AlbumTrackRow(
    number: Int,
    track: AudioTrack,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onMore: () -> Unit,
    moreIcon: Painter,
    modifier: Modifier = Modifier,
) {
    val title = track.title.ifBlank { stringResource(R.string.unknown_title) }
    val subtitle = remember(track.artist, track.album) { track.displaySubtitle() }
        .ifBlank { stringResource(R.string.unknown_artist) }
    val hairline = LocalVesqenColors.current.hairline
    // Only the title's color marks the current track, so say it for TalkBack too (#35).
    val playbackState = if (!isCurrent) null else stringResource(if (isPlaying) R.string.playing else R.string.paused)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .drawBehind { drawLine(hairline, Offset(0f, .5.dp.toPx()), Offset(size.width, .5.dp.toPx()), 1.dp.toPx()) }
            .testTag("vesqen.library.track.${track.id}")
            .clickable(onClick = onPlay)
            .semantics { playbackState?.let { stateDescription = it } }
            .padding(start = VesqenSpacing.xxs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // At least the 20 dp column of the design; larger text widens it instead of wrapping "01" (#35).
        Text(
            text = String.format(Locale.ROOT, "%02d", number),
            modifier = Modifier.widthIn(min = 20.dp),
            style = VesqenDataStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = title,
            // #416 L-9: the space above and below the title keeps large text off the hairlines. It
            // sits on the title, not the row, so the 48 dp button keeps the row at 48 dp at default text.
            modifier = Modifier.weight(1f).padding(vertical = AlbumTrackTextPadding),
            style = MaterialTheme.typography.bodyMedium,
            color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = formatDuration(track.durationMs),
            style = VesqenDataStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        IconButton(
            onClick = onMore,
            // #35: 48 dp like every other touch target; the 48 dp album row already fits it.
            modifier = Modifier.size(48.dp).testTag("vesqen.library.track.${track.id}.more"),
        ) {
            Icon(moreIcon, contentDescription = stringResource(R.string.more_track_actions, title))
        }
    }
}

@Composable
private fun CollectionTrackList(
    collection: LibraryCollection,
    folderScope: Boolean? = null,
    onFolderScopeChanged: (Boolean) -> Unit = {},
    playback: PlaybackSnapshot,
    onBack: () -> Unit,
    onPlayQueue: (List<AudioTrack>, Int) -> Unit,
    onTrackSelected: (AudioTrack) -> Unit,
    onTrackMore: (AudioTrack) -> Unit,
    onEditPlaylist: (() -> Unit)?,
    editing: Boolean = false,
    saving: Boolean = false,
    onReorder: (List<AudioTrack>) -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = VesqenSpacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
            }
            Text(
                text = collection.title.ifBlank { stringResource(R.string.unknown_title) },
                style = MaterialTheme.typography.headlineMedium.serif(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            onEditPlaylist?.let { edit ->
                IconButton(onClick = edit, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.edit_playlist))
                }
            }
            IconButton(
                onClick = { onPlayQueue(collection.tracks, 0) },
                enabled = collection.tracks.isNotEmpty() && !editing,
                modifier = Modifier.size(48.dp).testTag("vesqen.library.collection.play"),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.play_all))
            }
        }
        folderScope?.let { continuous ->
            var expanded by remember { mutableStateOf(false) }
            val scope = stringResource(if (continuous) R.string.folder_scope_continuous else R.string.folder_scope_single)
            val scopeLabel = stringResource(R.string.folder_scope_label, scope)
            Box(modifier = Modifier.padding(horizontal = VesqenSpacing.md)) {
                TextButton(
                    onClick = { expanded = true },
                    enabled = !editing,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.folder.scope")
                        .semantics { contentDescription = scopeLabel },
                ) {
                    Text(scope)
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    listOf(false, true).forEach { choice ->
                        DropdownMenuItem(
                            text = { Text(stringResource(if (choice) R.string.folder_scope_continuous else R.string.folder_scope_single)) },
                            onClick = { expanded = false; onFolderScopeChanged(choice) },
                            trailingIcon = if (choice == continuous) { { Icon(Icons.Filled.Check, null) } } else null,
                            modifier = Modifier.semantics { selected = choice == continuous },
                        )
                    }
                }
            }
        }
        if (collection.tracks.isEmpty()) {
            VesqenEmptyState(
                title = collection.title,
                body = stringResource(
                    if (collection.playlistId != null) {
                        R.string.empty_playlist_body
                    } else {
                        R.string.no_local_music_body
                    },
                ),
                actionLabel = stringResource(R.string.back),
                onAction = onBack,
                modifier = Modifier.padding(horizontal = VesqenSpacing.lg),
                primaryAction = false,
            )
        } else {
            Box(modifier = Modifier.weight(1f)) {
                LibraryTrackList(collection.tracks, playback.trackId, playback.isPlaying, onTrackSelected, onTrackMore,
                    editing = editing, saving = saving, onReorder = onReorder)
            }
        }
    }
}

@Composable
private fun PlaylistNameDialog(
    title: String,
    initialName: String,
    confirmLabel: String,
    playlists: List<LibraryPlaylist>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    val taken = playlistNameTaken(name, playlists, except = null)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { PlaylistNameField(name, taken) { name = it } },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank() && !taken, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/**
 * Playlist names are unique regardless of case in the catalog, which ignores a clash without saying
 * so: the dialog closed and nothing happened. The clash is now shown before saving.
 */
internal fun playlistNameTaken(name: String, playlists: List<LibraryPlaylist>, except: Long?): Boolean =
    playlists.any { it.id != except && it.name.trim().equals(name.trim(), ignoreCase = true) }

@Composable
private fun PlaylistNameField(name: String, taken: Boolean, onNameChange: (String) -> Unit) {
    OutlinedTextField(
        value = name,
        onValueChange = onNameChange,
        singleLine = true,
        label = { Text(stringResource(R.string.playlist_name)) },
        isError = taken,
        supportingText = if (taken) {
            { Text(stringResource(R.string.playlist_name_taken)) }
        } else null,
    )
}

@Composable
private fun PlaylistEditDialog(
    playlist: LibraryPlaylist,
    playlists: List<LibraryPlaylist>,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
) {
    var name by remember(playlist.id) { mutableStateOf(playlist.name) }
    var confirmingDelete by remember(playlist.id) { mutableStateOf(false) }
    if (confirmingDelete) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.delete_playlist_confirm_title, playlist.name),
            body = stringResource(R.string.delete_playlist_confirm_body),
            confirmLabel = stringResource(R.string.delete_playlist),
            onConfirm = onDelete,
            onDismiss = { confirmingDelete = false },
            tag = "vesqen.library.playlist.delete-confirm",
        )
        return
    }
    val taken = playlistNameTaken(name, playlists, except = playlist.id)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.edit_playlist)) },
        text = {
            ScrollableDialogBody(verticalArrangement = Arrangement.spacedBy(VesqenSpacing.xs)) {
                PlaylistNameField(name, taken) { name = it }
                // #416 L-6: Delete playlist sits under the name, so the button row keeps Cancel and
                // Save on one line; with three buttons it wrapped at 1.0 text and left Save alone.
                DialogBodyTextButton(
                    onClick = { confirmingDelete = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("vesqen.library.playlist.delete"),
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                    Spacer(Modifier.width(VesqenSpacing.xxs))
                    Text(stringResource(R.string.delete_playlist))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onRename(name) },
                enabled = name.isNotBlank() && !taken,
                modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.library.playlist.save"),
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.library.playlist.cancel")) {
                Text(stringResource(R.string.cancel))
            }
        },
        modifier = Modifier.testTag("vesqen.library.playlist.edit-dialog"),
    )
}

private fun LibraryBrowseMode.labelResource(): Int = when (this) {
    LibraryBrowseMode.SONGS -> R.string.library_songs
    LibraryBrowseMode.ALBUMS -> R.string.library_albums
    LibraryBrowseMode.ARTISTS -> R.string.library_artists
    LibraryBrowseMode.FOLDERS -> R.string.library_folders
    LibraryBrowseMode.GENRES -> R.string.library_genres
    LibraryBrowseMode.PLAYLISTS -> R.string.library_playlists
}

private fun LibrarySortOrder.labelResource(): Int = when (this) {
    LibrarySortOrder.TITLE -> R.string.sort_title
    LibrarySortOrder.ARTIST -> R.string.sort_artist
    LibrarySortOrder.ALBUM -> R.string.sort_album
    LibrarySortOrder.RECENTLY_ADDED -> R.string.sort_recently_added
    LibrarySortOrder.RECENTLY_PLAYED -> R.string.sort_recently_played
    LibrarySortOrder.MOST_PLAYED -> R.string.sort_most_played
}

// B · Paper & Sound §5: a serif page title with line icons for search, sort, favorites and the
// source menu. Narrow windows and large text step the title down so every action keeps its 48 dp
// target beside it.
@Composable
private fun LibraryHeader(
    favoritesOnly: Boolean,
    navigationEnabled: Boolean,
    searchOpen: Boolean,
    onToggleSearch: (() -> Unit)?,
    sortButton: (@Composable () -> Unit)?,
    onOpenFavorites: () -> Unit,
    onBack: () -> Unit,
    onAddLibraryFolder: () -> Unit,
    onManageSources: (() -> Unit)?,
    onRescan: () -> Unit,
    sourceActionsEnabled: Boolean,
) {
    var showLibraryMenu by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compactTitle = maxWidth < 360.dp || LocalDensity.current.fontScale > 1.3f
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(
                    start = if (favoritesOnly) VesqenSpacing.xxs else VesqenSpacing.lg,
                    end = VesqenSpacing.xxs,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (favoritesOnly) IconButton(
                onClick = onBack,
                enabled = navigationEnabled,
                modifier = Modifier.size(48.dp).testTag("vesqen.library.back"),
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.show_all_music)) }
            Text(
                stringResource(if (favoritesOnly) R.string.library_favorites else R.string.destination_library),
                modifier = Modifier
                    .weight(1f)
                    .testTag(if (favoritesOnly) "vesqen.library.title.favorites" else "vesqen.library.title.root")
                    .semantics { heading() },
                style = (if (compactTitle) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.displayMedium).pageTitle(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = TopLevelTitleAutoSize.takeUnless { compactTitle },
            )
            onToggleSearch?.let { toggle ->
                IconButton(
                    onClick = toggle,
                    enabled = navigationEnabled,
                    modifier = Modifier.size(48.dp).testTag("vesqen.library.search-toggle"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = stringResource(if (searchOpen) R.string.clear_search else R.string.search_local_music),
                    )
                }
            }
            sortButton?.invoke()
            if (!favoritesOnly) {
                IconButton(
                    onClick = onOpenFavorites,
                    enabled = navigationEnabled,
                    modifier = Modifier.size(48.dp).testTag("vesqen.library.favorites"),
                ) { Icon(Icons.Outlined.FavoriteBorder, stringResource(R.string.library_favorites)) }
                Box {
                    IconButton(
                        onClick = { showLibraryMenu = true },
                        enabled = sourceActionsEnabled,
                        modifier = Modifier.size(48.dp).testTag("vesqen.library.menu"),
                    ) { Icon(Icons.Filled.MoreVert, stringResource(R.string.library_actions)) }
                    DropdownMenu(expanded = showLibraryMenu, onDismissRequest = { showLibraryMenu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.add_music_folder)) },
                            leadingIcon = { Icon(Icons.Filled.CreateNewFolder, null) },
                            onClick = { showLibraryMenu = false; onAddLibraryFolder() },
                            modifier = Modifier.testTag("vesqen.library.add-folder"),
                        )
                        onManageSources?.let { manage ->
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.manage_music_sources)) },
                                leadingIcon = { Icon(Icons.Filled.FolderOpen, null) },
                                onClick = { showLibraryMenu = false; manage() },
                                modifier = Modifier.testTag("vesqen.library.manage-sources"),
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.rescan_library)) },
                            leadingIcon = { Icon(Icons.Filled.Refresh, null) },
                            onClick = { showLibraryMenu = false; onRescan() },
                            modifier = Modifier.testTag("vesqen.library.rescan"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceMusicAccessNotice(
    denied: Boolean,
    onRequestMusicAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    val title = stringResource(R.string.device_music_access_compact)
    val detail = stringResource(R.string.device_music_access_body)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = VesqenSpacing.md, vertical = VesqenSpacing.xxs),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("vesqen.library.music-access-notice")
                .semantics { contentDescription = "$title. $detail" },
            shape = androidx.compose.foundation.shape.RoundedCornerShape(VesqenRadii.control),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(start = VesqenSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(VesqenSpacing.xs))
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = if (denied) onOpenAppSettings else onRequestMusicAccess,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("vesqen.permission.request"),
                    // Flush with the notice's right edge, so the press state takes its corners.
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(VesqenRadii.control),
                    contentPadding = PaddingValues(horizontal = VesqenSpacing.sm),
                ) {
                    Text(
                        text = stringResource(
                            if (denied) R.string.destination_settings else R.string.allow_music_access_short,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryMutationFailureNotice() {
    val message = stringResource(R.string.library_change_save_failed)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = VesqenSpacing.md, vertical = VesqenSpacing.xxs)
            .heightIn(min = 48.dp)
            .testTag("vesqen.library.mutation-failed")
            .semantics { contentDescription = message },
        shape = androidx.compose.foundation.shape.RoundedCornerShape(VesqenRadii.control),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = VesqenSpacing.sm, vertical = VesqenSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.WarningAmber,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(VesqenSpacing.xs))
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * Caps a Column child at [share] of the height the Column offers it. A Column offers each unweighted
 * child what the unweighted children measured before it left, and measures weighted children last,
 * so a child under a weighted list is offered nearly the whole height (the device report's actions).
 */
internal fun Modifier.atMostShareOfRemainingHeight(share: Float): Modifier = layout { measurable, constraints ->
    val maxHeight = if (constraints.hasBoundedHeight) {
        (constraints.maxHeight * share).toInt().coerceAtLeast(constraints.minHeight)
    } else {
        constraints.maxHeight
    }
    val placeable = measurable.measure(constraints.copy(maxHeight = maxHeight))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

private const val HeaderNoticesShare = 0.5f

@Composable
private fun LibrarySourcesCard(
    state: LibraryUiState,
    onManageSources: () -> Unit,
    onPauseLibraryScan: () -> Unit,
    onResumeLibraryScan: () -> Unit,
    onReviewUnmatchedRecords: () -> Unit,
    onDismissUnmatchedRecords: () -> Unit,
) {
    val folders = state.sources.filter { it.kind == LibrarySourceKind.FOLDER }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = VesqenSpacing.md, vertical = VesqenSpacing.xs)
            .testTag("vesqen.library.sources"),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(VesqenRadii.control),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(modifier = Modifier.padding(start = VesqenSpacing.sm, end = VesqenSpacing.xxs)) {
            val progress = state.scanProgress
            if (progress != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (state.isScanPaused) {
                            pluralStringResource(
                                R.plurals.library_scan_paused,
                                progress.scannedTrackCount,
                                scanSourceName(progress),
                                progress.scannedTrackCount,
                            )
                        } else {
                            stringResource(
                                R.string.library_scanning_source,
                                scanSourceName(progress),
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = if (state.isScanPaused) onResumeLibraryScan else onPauseLibraryScan,
                        modifier = Modifier.heightIn(min = 48.dp).testTag(
                            if (state.isScanPaused) {
                                "vesqen.library.resume-scan"
                            } else {
                                "vesqen.library.pause-scan"
                            },
                        ),
                    ) {
                        Text(
                            stringResource(
                                if (state.isScanPaused) R.string.resume_scan else R.string.pause_scan,
                            ),
                        )
                    }
                }
            }
            val scanFailed = state.sources.any { it.scanState == LibraryScanState.FAILED }
            val accessLost = folders.any { !it.isAvailable }
            if (scanFailed) {
                Text(
                    text = stringResource(R.string.library_source_scan_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = VesqenSpacing.xs),
                )
            }
            if (accessLost) {
                Text(
                    text = stringResource(R.string.library_folder_access_needs_renewal),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = VesqenSpacing.xs),
                )
            }
            if ((scanFailed || accessLost) && folders.isNotEmpty()) {
                TextButton(
                    onClick = onManageSources,
                    enabled = !state.isLoading,
                    modifier = Modifier
                        .align(Alignment.End)
                        .heightIn(min = 48.dp)
                        .testTag("vesqen.library.sources.manage"),
                ) {
                    Text(stringResource(R.string.manage_music_sources))
                }
            }
            if (state.promptsUnmatchedRecords) {
                Spacer(Modifier.height(VesqenSpacing.xs))
                Text(
                    text = pluralStringResource(
                        R.plurals.unmatched_records_prompt,
                        state.unmatchedRecords.size,
                        state.unmatchedRecords.size,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(modifier = Modifier.align(Alignment.End)) {
                    TextButton(
                        onClick = onDismissUnmatchedRecords,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.library.unmatched.later"),
                    ) {
                        Text(stringResource(R.string.unmatched_records_later))
                    }
                    TextButton(
                        onClick = onReviewUnmatchedRecords,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.library.unmatched.review"),
                    ) {
                        Text(stringResource(R.string.unmatched_records_review))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibrarySourcesSheet(
    folders: List<LibrarySource>,
    storage: StorageSourceRow?,
    onTurnOffStorage: () -> Unit,
    onRemoveStorage: () -> Unit,
    scanInProgress: Boolean,
    onDismiss: () -> Unit,
    onAddLibraryFolder: () -> Unit,
    onRemove: (String) -> Unit,
) {
    var pendingRemoval by remember { mutableStateOf<LibrarySource?>(null) }
    var pendingStorageRemoval by remember { mutableStateOf(false) }
    if (pendingStorageRemoval) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.library_full_scan_remove_title),
            body = stringResource(R.string.library_full_scan_remove_body),
            confirmLabel = stringResource(R.string.remove_music_folder),
            onConfirm = {
                pendingStorageRemoval = false
                onRemoveStorage()
            },
            onDismiss = { pendingStorageRemoval = false },
            tag = "vesqen.library.source.storage.remove-confirm",
        )
    }
    pendingRemoval?.let { source ->
        ConfirmDestructiveDialog(
            title = stringResource(R.string.remove_folder_confirm_title),
            body = stringResource(R.string.remove_folder_confirm_body, source.displayName),
            confirmLabel = stringResource(R.string.remove_music_folder),
            onConfirm = {
                pendingRemoval = null
                onRemove(source.id)
            },
            onDismiss = { pendingRemoval = null },
            tag = "vesqen.library.source.remove-confirm",
        )
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("vesqen.library.source-manager"),
    ) {
        SheetWithoutNavigationBand()
        Column(
            modifier = Modifier
                .underSheetHandle()
                .fillMaxWidth()
                .padding(start = VesqenSpacing.lg, end = VesqenSpacing.lg, bottom = VesqenSpacing.sm),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.manage_music_sources),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onAddLibraryFolder,
                    enabled = !scanInProgress,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.add_music_folder))
                }
            }
            Spacer(Modifier.height(VesqenSpacing.sm))
            LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                if (storage != null) item(key = LibrarySourceId.STORAGE) {
                    StorageSourceSheetRow(
                        row = storage,
                        enabled = !scanInProgress,
                        onTurnOff = onTurnOffStorage,
                        onRemove = { pendingStorageRemoval = true },
                    )
                }
                items(items = folders, key = LibrarySource::id) { source ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = VesqenSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(source.displayName, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = sourceStatusText(source),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            enabled = !scanInProgress,
                            onClick = { pendingRemoval = source },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.library.source.${source.id}.remove"),
                        ) {
                            Text(stringResource(R.string.remove_music_folder))
                        }
                    }
                }
            }
            Spacer(Modifier.height(VesqenSpacing.sm))
        }
    }
}

/** #139: each record with the songs it could belong to; the user picks one or discards the record. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UnmatchedRecordsSheet(
    records: List<UnmatchedLibraryRecord>,
    playlists: List<LibraryPlaylist>,
    onDismiss: () -> Unit,
    onAssign: (Long, Long) -> Unit,
    onDiscard: (Long) -> Unit,
) {
    var pendingDiscard by remember { mutableStateOf<AudioTrack?>(null) }
    pendingDiscard?.let { record ->
        ConfirmDestructiveDialog(
            title = stringResource(
                R.string.unmatched_record_discard_confirm_title,
                record.title.ifBlank { stringResource(R.string.unknown_title) },
            ),
            body = stringResource(R.string.unmatched_record_discard_confirm_body),
            confirmLabel = stringResource(R.string.unmatched_record_discard),
            onConfirm = {
                pendingDiscard = null
                onDiscard(record.id)
            },
            onDismiss = { pendingDiscard = null },
            tag = "vesqen.library.unmatched.discard-confirm",
        )
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("vesqen.library.unmatched-records"),
    ) {
        SheetWithoutNavigationBand()
        Box(Modifier.underSheetHandle()) {
            UnmatchedRecordsList(records, playlists, onAssign, onDiscard = { pendingDiscard = it })
        }
    }
}

/**
 * The sheet's title, explanation and records in one list: on a small screen with large text the
 * title and explanation fill the sheet, and the records follow them as the user scrolls (#191 D4).
 */
@Composable
internal fun UnmatchedRecordsList(
    records: List<UnmatchedLibraryRecord>,
    playlists: List<LibraryPlaylist>,
    onAssign: (Long, Long) -> Unit,
    onDiscard: (AudioTrack) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxWidth().testTag("vesqen.library.unmatched-records.list"),
        contentPadding = PaddingValues(horizontal = VesqenSpacing.lg, vertical = VesqenSpacing.sm),
    ) {
        item(key = "title") {
            Text(
                text = stringResource(R.string.unmatched_records_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = VesqenSpacing.xs),
            )
        }
        item(key = "body") {
            Text(
                text = stringResource(R.string.unmatched_records_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = VesqenSpacing.sm),
            )
        }
        items(items = records, key = { it.record.id }) { item ->
            UnmatchedRecordItem(
                item = item,
                playlistCount = playlists.count { item.record.id in it.trackIds },
                onAssign = { trackId -> onAssign(item.record.id, trackId) },
                onDiscard = { onDiscard(item.record) },
            )
            HorizontalDivider()
        }
    }
}

@Composable
private fun UnmatchedRecordItem(
    item: UnmatchedLibraryRecord,
    playlistCount: Int,
    onAssign: (Long) -> Unit,
    onDiscard: () -> Unit,
) {
    val record = item.record
    val userData = buildList {
        if (record.isFavorite) add(stringResource(R.string.unmatched_record_favorite))
        if (record.playCount > 0) {
            add(pluralStringResource(R.plurals.unmatched_record_play_count, record.playCount, record.playCount))
        }
        if (playlistCount > 0) {
            add(pluralStringResource(R.plurals.unmatched_record_playlist_count, playlistCount, playlistCount))
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = VesqenSpacing.sm)
            .testTag("vesqen.library.unmatched.${record.id}"),
    ) {
        Text(record.title.ifBlank { stringResource(R.string.unknown_title) }, style = MaterialTheme.typography.titleSmall)
        Text(
            text = unmatchedTrackDetails(record),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (userData.isNotEmpty()) {
            Text(userData.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(VesqenSpacing.xs))
        Text(
            text = stringResource(R.string.unmatched_record_choose),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val assignLabel = stringResource(R.string.unmatched_record_assign)
        item.candidates.forEach { candidate ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(onClickLabel = assignLabel) { onAssign(candidate.id) }
                    .padding(vertical = VesqenSpacing.xs)
                    .testTag("vesqen.library.unmatched.${record.id}.${candidate.id}"),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(candidate.title.ifBlank { stringResource(R.string.unknown_title) }, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = unmatchedTrackDetails(candidate),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        TextButton(
            onClick = onDiscard,
            modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.library.unmatched.${record.id}.discard"),
        ) {
            Text(stringResource(R.string.unmatched_record_discard))
        }
    }
}

/** Artist, album and duration: the files share a name and size, so these tell the songs apart. */
private fun unmatchedTrackDetails(track: AudioTrack): String =
    listOf(track.displaySubtitle(), formatDuration(track.durationMs)).filter(String::isNotBlank).joinToString(" · ")

/** #249: the whole-storage scan's row in the music sources sheet. */
internal sealed interface StorageSourceRow {
    /** The GitHub build, with the scan on; [source] exists once it first ran. */
    data class Scan(val source: LibrarySource?, val needsPermission: Boolean) : StorageSourceRow

    /** Rows an earlier GitHub install's scan found, which this build cannot open. */
    data class OtherBuild(val trackCount: Int) : StorageSourceRow
}

@Composable
private fun StorageSourceSheetRow(row: StorageSourceRow, enabled: Boolean, onTurnOff: () -> Unit, onRemove: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = VesqenSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.library_full_scan_source), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = when (row) {
                    is StorageSourceRow.Scan -> when {
                        row.needsPermission -> stringResource(storageScanNeedsPermissionText())
                        row.source == null -> pluralStringResource(R.plurals.library_source_track_count, 0, 0)
                        else -> sourceStatusText(row.source)
                    }
                    is StorageSourceRow.OtherBuild ->
                        pluralStringResource(R.plurals.library_full_scan_play_unavailable, row.trackCount, row.trackCount)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Both build variants confirm removal before handing it to the catalog.
        val turnsOff = row is StorageSourceRow.Scan
        TextButton(
            enabled = enabled,
            onClick = if (turnsOff) onTurnOff else onRemove,
            modifier = Modifier.heightIn(min = 48.dp).testTag("vesqen.library.source.storage.${if (turnsOff) "turn-off" else "remove"}"),
        ) {
            Text(stringResource(if (turnsOff) R.string.full_scan_turn_off else R.string.remove_music_folder))
        }
    }
}

/** The whole-storage scan's name in the scan progress, in the user's language (#249). */
@Composable
private fun scanSourceName(progress: LibraryScanProgress): String =
    if (progress.sourceId == LibrarySourceId.forScan(LibrarySourceId.STORAGE)) {
        stringResource(R.string.library_full_scan_source)
    } else {
        progress.sourceName
    }

@Composable
private fun sourceStatusText(source: LibrarySource): String = when {
    !source.isAvailable -> stringResource(R.string.library_folder_access_needs_renewal)
    source.volumeUnavailable -> stringResource(R.string.unavailable)
    source.scanState == LibraryScanState.PAUSED -> stringResource(R.string.library_source_paused)
    source.scanState == LibraryScanState.INTERRUPTED -> stringResource(R.string.library_source_interrupted)
    source.scanState == LibraryScanState.FAILED -> stringResource(R.string.library_source_scan_failed)
    else -> pluralStringResource(
        R.plurals.library_source_track_count,
        source.trackCount,
        source.trackCount,
    )
}

@Composable
private fun LibrarySearchField(query: String, onQueryChange: (String) -> Unit, requestFocus: Boolean) {
    val searchLabel = stringResource(R.string.search_local_music)
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (requestFocus) focusRequester.requestFocus()
    }
    SearchPill(
        query = query,
        onQueryChange = onQueryChange,
        label = searchLabel,
        modifier = Modifier
            .padding(horizontal = VesqenSpacing.md)
            .testTag("vesqen.library.search"),
        fieldModifier = Modifier.focusRequester(focusRequester),
    )
}

@Composable
private fun NotificationNotice(onOpenNotificationSettings: () -> Unit) {
    val warning = io.github.sumirenokai.vesqen.ui.theme.LocalVesqenColors.current.warning
    val title = stringResource(R.string.notifications_disabled_compact)
    val detail = stringResource(R.string.notifications_disabled)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = VesqenSpacing.md, vertical = VesqenSpacing.xxs),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("vesqen.library.notifications-notice")
                .semantics { contentDescription = "$title. $detail" },
            shape = androidx.compose.foundation.shape.RoundedCornerShape(VesqenRadii.control),
            color = warning.copy(alpha = .12f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(start = VesqenSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.WarningAmber,
                    contentDescription = null,
                    tint = warning,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(VesqenSpacing.xs))
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onOpenNotificationSettings,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("vesqen.library.notifications.settings"),
                    // Flush with the notice's right edge, so the press state takes its corners.
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(VesqenRadii.control),
                    contentPadding = PaddingValues(horizontal = VesqenSpacing.sm),
                ) {
                    Text(
                        text = stringResource(R.string.destination_settings),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryLoading() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = VesqenSpacing.md, vertical = VesqenSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(VesqenSpacing.xs),
    ) {
        repeat(6) {
            Row(
                modifier = Modifier.height(72.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    modifier = Modifier.size(48.dp),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(VesqenRadii.album),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {}
                Spacer(Modifier.width(VesqenSpacing.sm))
                Column(verticalArrangement = Arrangement.spacedBy(VesqenSpacing.xs)) {
                    Surface(
                        modifier = Modifier.width(176.dp).height(14.dp),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {}
                    Surface(
                        modifier = Modifier.width(112.dp).height(12.dp),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {}
                }
            }
        }
    }
}

internal fun filterTracks(tracks: List<AudioTrack>, query: String): List<AudioTrack> {
    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return tracks
    return tracks.filter { track ->
        track.title.contains(normalizedQuery, ignoreCase = true) ||
            track.artist.contains(normalizedQuery, ignoreCase = true) ||
            track.album.contains(normalizedQuery, ignoreCase = true) ||
            track.albumArtist.contains(normalizedQuery, ignoreCase = true) ||
            track.genre.contains(normalizedQuery, ignoreCase = true) ||
            track.folderName.contains(normalizedQuery, ignoreCase = true) ||
            track.fileName.contains(normalizedQuery, ignoreCase = true) ||
            track.codec.contains(normalizedQuery, ignoreCase = true)
    }
}
