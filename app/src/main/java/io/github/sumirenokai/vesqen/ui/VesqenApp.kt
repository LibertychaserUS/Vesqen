package io.github.sumirenokai.vesqen.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.sumirenokai.vesqen.BuildConfig
import io.github.sumirenokai.vesqen.R
import io.github.sumirenokai.vesqen.VesqenApplication
import io.github.sumirenokai.vesqen.diagnostics.DiagnosticExportFailure
import io.github.sumirenokai.vesqen.diagnostics.DiagnosticExportResult
import io.github.sumirenokai.vesqen.diagnostics.DiagnosticRecorder
import io.github.sumirenokai.vesqen.diagnostics.exportTo
import io.github.sumirenokai.vesqen.library.ArtistSplitSettings
import io.github.sumirenokai.vesqen.library.AudioTrack
import io.github.sumirenokai.vesqen.library.LibrarySourceId
import io.github.sumirenokai.vesqen.library.LibrarySourceKind
import io.github.sumirenokai.vesqen.lyrics.LyricsImportResult
import io.github.sumirenokai.vesqen.lyrics.TrackLyrics
import io.github.sumirenokai.vesqen.library.LibraryRebuildNotice
import io.github.sumirenokai.vesqen.library.musicLibraryPermission
import io.github.sumirenokai.vesqen.playback.PlaybackSnapshot
import io.github.sumirenokai.vesqen.playback.UsbOutputStatus
import io.github.sumirenokai.vesqen.playback.UsbOutputMode
import io.github.sumirenokai.vesqen.playback.UsbOutputPhase
import io.github.sumirenokai.vesqen.premium.ActivationCodes
import io.github.sumirenokai.vesqen.premium.PremiumAccess
import io.github.sumirenokai.vesqen.premium.PremiumState
import io.github.sumirenokai.vesqen.reports.CrashPrompt
import io.github.sumirenokai.vesqen.reports.DeviceReportOptions
import io.github.sumirenokai.vesqen.reports.DeviceReporter
import io.github.sumirenokai.vesqen.service.ServiceState
import io.github.sumirenokai.vesqen.support.SupportPrompt
import io.github.sumirenokai.vesqen.support.supportDevelopmentUrl
import io.github.sumirenokai.vesqen.telemetry.PlaybackTelemetry
import io.github.sumirenokai.vesqen.ui.chain.ChainDashboardPreferencesRepository
import io.github.sumirenokai.vesqen.ui.chain.ChainDashboardPreferencesStore
import io.github.sumirenokai.vesqen.ui.chain.InMemoryChainDashboardPreferencesRepository
import io.github.sumirenokai.vesqen.ui.chain.DiagnosticExportFeedback
import io.github.sumirenokai.vesqen.ui.components.MiniPlayer
import io.github.sumirenokai.vesqen.ui.components.MiniPlayerHeight
import io.github.sumirenokai.vesqen.ui.components.QueueClearedSnackbar
import io.github.sumirenokai.vesqen.ui.navigation.CompactNavigationBarContentHeight
import io.github.sumirenokai.vesqen.ui.navigation.NavigationRailWidth
import io.github.sumirenokai.vesqen.ui.navigation.VesqenDestination
import io.github.sumirenokai.vesqen.ui.navigation.VesqenNavigation
import io.github.sumirenokai.vesqen.ui.navigation.VesqenNavigationState
import io.github.sumirenokai.vesqen.ui.navigation.detailDepth
import io.github.sumirenokai.vesqen.ui.navigation.isSecondaryDetail
import io.github.sumirenokai.vesqen.ui.navigation.navigationOrder
import io.github.sumirenokai.vesqen.ui.screens.AboutScreen
import io.github.sumirenokai.vesqen.ui.screens.AudioOutputScreen
import io.github.sumirenokai.vesqen.ui.screens.ChainScreen
import io.github.sumirenokai.vesqen.ui.screens.CrashPromptDialog
import io.github.sumirenokai.vesqen.ui.screens.DeviceReportScreen
import io.github.sumirenokai.vesqen.ui.screens.LibraryProjections
import io.github.sumirenokai.vesqen.ui.screens.LibraryScreen
import io.github.sumirenokai.vesqen.ui.screens.LicensesScreen
import io.github.sumirenokai.vesqen.ui.screens.NowLyricsState
import io.github.sumirenokai.vesqen.ui.screens.NowScreen
import io.github.sumirenokai.vesqen.ui.screens.usesDirectUsb
import io.github.sumirenokai.vesqen.ui.screens.PremiumScreen
import io.github.sumirenokai.vesqen.ui.screens.PrivacyPolicyScreen
import io.github.sumirenokai.vesqen.ui.screens.SettingsScreen
import io.github.sumirenokai.vesqen.ui.screens.StrictOutputIntroductionDialog
import io.github.sumirenokai.vesqen.ui.screens.UsageIntroductionScreen
import io.github.sumirenokai.vesqen.ui.screens.UsageStatisticsScreen
import io.github.sumirenokai.vesqen.ui.screens.openInBrowser
import io.github.sumirenokai.vesqen.ui.screens.usageIntroductionDue
import io.github.sumirenokai.vesqen.ui.theme.VesqenMotionPolicy
import io.github.sumirenokai.vesqen.ui.theme.VesqenSpacing
import io.github.sumirenokai.vesqen.ui.theme.rememberVesqenMotionPolicy
import io.github.sumirenokai.vesqen.updates.AppUpdater
import io.github.sumirenokai.vesqen.usage.UsageSettingsStatus
import io.github.sumirenokai.vesqen.usage.UsageStatistics
import io.github.sumirenokai.vesqen.verification.OutputVerificationImportFailure
import io.github.sumirenokai.vesqen.verification.OutputVerificationImportResult
import io.github.sumirenokai.vesqen.verification.OutputVerificationRegistryState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val FocusedPlayerEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

internal enum class PlayerOrientationOverride {
    FOLLOW_SYSTEM,
    FORCE_PORTRAIT,
    FORCE_LANDSCAPE,
}

internal fun requestedPhoneOrientation(
    hasFocusedPlayer: Boolean,
    playerOverride: PlayerOrientationOverride,
): Int = if (!hasFocusedPlayer) {
    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
} else {
    when (playerOverride) {
        PlayerOrientationOverride.FOLLOW_SYSTEM -> ActivityInfo.SCREEN_ORIENTATION_USER
        PlayerOrientationOverride.FORCE_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        PlayerOrientationOverride.FORCE_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    }
}

/** The high-frequency progress cursor is useful only on the focused player surface. */
internal fun shouldRefreshPlaybackPosition(
    destination: VesqenDestination,
    playback: PlaybackSnapshot,
): Boolean = destination == VesqenDestination.NOW && playback.hasActiveTrack && playback.isPlaying

/** Android boundary for real permissions, MediaStore, and Media3. */
@Composable
fun VesqenApp(viewModel: VesqenViewModel = viewModel(), openPremiumRequest: Int = 0) {
    val context = LocalContext.current
    val application = context.applicationContext as VesqenApplication
    val chainPreferencesRepository = remember(application) {
        ChainDashboardPreferencesStore(application)
    }
    val artistSplitPreferences = remember(application) { ArtistSplitPreferences(application) }
    val artistSplit by artistSplitPreferences.settings.collectAsStateWithLifecycle()
    val nowLyricsPreferences = remember(application) { NowLyricsPreferences(application) }
    val lyricsShown by nowLyricsPreferences.shown.collectAsStateWithLifecycle()
    val importedLyrics by application.lyricsStore.importedLyrics.collectAsStateWithLifecycle()
    // Saved with the picker open: the result can arrive in a new process (#169).
    var lyricsImportTarget by rememberSaveable(stateSaver = LyricsImportTargetSaver) {
        mutableStateOf<LyricsImportTarget?>(null)
    }
    val lyricsImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { source ->
        val target = lyricsImportTarget
        lyricsImportTarget = null
        if (source != null && target != null) viewModel.importLyrics(target, source)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val musicPermission = musicLibraryPermission
    val notificationPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.POST_NOTIFICATIONS
    } else {
        null
    }
    val notificationRequests = remember(application) { NotificationPermissionRequests(application) }
    fun notificationRationale(): Boolean = notificationPermission != null &&
        context.findActivity()?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, notificationPermission) } == true
    fun notificationsGranted(): Boolean = notificationPermission == null ||
        ContextCompat.checkSelfPermission(context, notificationPermission) == PackageManager.PERMISSION_GRANTED
    // #416 P-4: set while a request from the notification banner is open, to whether Android gave a
    // reason before it; saved, as the answer can arrive in a recreated activity.
    var bannerRequestRationale by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.updateNotificationPermission(granted)
        val rationaleBefore = bannerRequestRationale
        bannerRequestRationale = null
        if (rationaleBefore != null && notificationRequestWasNotShown(granted, rationaleBefore, notificationRationale())) {
            openNotificationSettings(context)
        }
    }
    fun requestNotifications(fromBanner: Boolean) {
        val permission = notificationPermission ?: return
        bannerRequestRationale = if (fromBanner) notificationRationale() else null
        notificationRequests.markAsked()
        notificationLauncher.launch(permission)
    }
    val musicLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val notificationsGranted = notificationsGranted()
        viewModel.onMusicPermissionRequestResult(granted, notificationsGranted)
        if (granted && !notificationsGranted) requestNotifications(fromBanner = false)
    }
    val musicFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        treeUri?.let(viewModel::addLibraryFolder)
    }
    // #416 P-4: adding a folder skips the music permission and the notification request after it.
    val libraryFoldersAdded = viewModel.libraryFoldersAdded
    LaunchedEffect(libraryFoldersAdded) {
        if (libraryFoldersAdded > 0 &&
            askForNotificationsAfterFolder(Build.VERSION.SDK_INT, notificationsGranted(), notificationRequests.asked)
        ) {
            requestNotifications(fromBanner = false)
        }
    }
    val diagnosticRecorder = application.diagnosticRecorderOrNull
    val diagnosticExportScope = rememberCoroutineScope()
    val verificationRegistryState by application.outputVerificationRepository.state
        .collectAsStateWithLifecycle()
    val verificationImportScope = rememberCoroutineScope()
    var verificationImportResult by remember {
        mutableStateOf<OutputVerificationImportResult?>(null)
    }
    val verificationImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { source ->
        if (source != null) {
            verificationImportScope.launch {
                verificationImportResult = withContext(Dispatchers.IO) {
                    val input = runCatching { context.contentResolver.openInputStream(source) }.getOrNull()
                    if (input == null) {
                        OutputVerificationImportResult.Failure(OutputVerificationImportFailure.IO_ERROR)
                    } else {
                        application.outputVerificationRepository.import(input)
                    }
                }
            }
        }
    }
    var diagnosticExportFeedback by remember {
        mutableStateOf(DiagnosticExportFeedback.NONE)
    }
    val diagnosticExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { destination ->
        if (destination == null) {
            diagnosticExportFeedback = DiagnosticExportFeedback.CANCELLED
        } else {
            diagnosticExportScope.launch {
                diagnosticExportFeedback = DiagnosticExportFeedback.EXPORTING
                diagnosticExportFeedback = when (
                    val result = diagnosticRecorder?.exportTo(context.contentResolver, destination)
                        ?: DiagnosticExportResult.Failure(
                            DiagnosticExportFailure.NO_STOPPED_RECORDING,
                        )
                ) {
                    is DiagnosticExportResult.Success -> DiagnosticExportFeedback.SUCCESS
                    is DiagnosticExportResult.Failure -> when (result.reason) {
                        DiagnosticExportFailure.NO_STOPPED_RECORDING ->
                            DiagnosticExportFeedback.NO_STOPPED_RECORDING
                        DiagnosticExportFailure.DESTINATION_UNAVAILABLE ->
                            DiagnosticExportFeedback.DESTINATION_UNAVAILABLE
                        DiagnosticExportFailure.WRITE_FAILED -> DiagnosticExportFeedback.WRITE_FAILED
                    }
                }
            }
        }
    }

    val syncPermissions = {
        viewModel.initialisePermissions(
            musicGranted = ContextCompat.checkSelfPermission(context, musicPermission) == PackageManager.PERMISSION_GRANTED,
            notificationsGranted = notificationPermission == null ||
                ContextCompat.checkSelfPermission(context, notificationPermission) == PackageManager.PERMISSION_GRANTED,
        )
    }
    DisposableEffect(lifecycleOwner, musicPermission, notificationPermission, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) syncPermissions()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // #169: a .lrc put beside the music while Vesqen was in the background is found on return.
    DisposableEffect(lifecycleOwner, application) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) application.lyricsResolver.forgetFolderListings()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val lyricsSourcesRevision by application.lyricsResolver.sourcesRevision.collectAsStateWithLifecycle()

    val state = viewModel.uiState

    // #70: the statistics explanation comes first whenever the runtime requires it.
    val usageSnapshot by application.usageStatistics.snapshot.collectAsStateWithLifecycle()
    val serviceStatus by application.serviceStatus.collectAsStateWithLifecycle()
    // #151: an open that began with the statistics introduction asks nothing more, and the support
    // question waits until the statistics settings are read, so it cannot come just before the introduction.
    var usageIntroductionShown by rememberSaveable { mutableStateOf(false) }
    if (usageIntroductionDue(usageSnapshot)) {
        SideEffect { usageIntroductionShown = true }
        UsageIntroductionScreen(application.usageStatistics)
        return
    }
    VesqenAppContent(
        state = state,
        playbackTelemetry = application.playbackTelemetry,
        chainPreferencesRepository = chainPreferencesRepository,
        diagnosticRecorder = diagnosticRecorder,
        diagnosticExportFeedback = diagnosticExportFeedback,
        onRequestDiagnosticExport = {
            diagnosticExportFeedback = DiagnosticExportFeedback.NONE
            diagnosticExportLauncher.launch("vesqen-diagnostic-${System.currentTimeMillis()}.json")
        },
        onClearDiagnosticExportFeedback = {
            diagnosticExportFeedback = DiagnosticExportFeedback.NONE
        },
        onRequestMusicAccess = { musicLauncher.launch(musicPermission) },
        onOpenAppSettings = {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                ),
            )
        },
        onOpenNotificationSettings = {
            when (notificationAccessRoute(Build.VERSION.SDK_INT, notificationRequests.asked, notificationRationale())) {
                NotificationAccessRoute.REQUEST_PERMISSION -> requestNotifications(fromBanner = true)
                NotificationAccessRoute.OPEN_NOTIFICATION_SETTINGS -> openNotificationSettings(context)
            }
        },
        onRescan = viewModel::refreshLibrary,
        onAddLibraryFolder = { musicFolderLauncher.launch(null) },
        onRemoveLibraryFolder = viewModel::removeLibraryFolder,
        onRemoveStorageSource = viewModel::removeStorageSource,
        onPauseLibraryScan = viewModel::pauseLibraryScan,
        onResumeLibraryScan = viewModel::resumeLibraryScan,
        onAssignUnmatchedRecord = viewModel::assignUnmatchedRecord,
        onDiscardUnmatchedRecord = viewModel::discardUnmatchedRecord,
        onDismissUnmatchedRecords = viewModel::dismissUnmatchedRecords,
        onTrackSelected = viewModel::play,
        onPlayQueue = viewModel::playQueue,
        onToggleFavorite = viewModel::setFavorite,
        onPlayNext = viewModel::playNext,
        onAddToQueue = viewModel::addToQueue,
        onCreatePlaylist = viewModel::createPlaylist,
        onRenamePlaylist = viewModel::renamePlaylist,
        onDeletePlaylist = viewModel::deletePlaylist,
        onAddTrackToPlaylist = viewModel::addTrackToPlaylist,
        onRemoveTrackFromPlaylist = viewModel::removeTrackFromPlaylist,
        onMovePlaylistTrack = viewModel::movePlaylistTrack,
        onSaveTrackOrder = viewModel::saveTrackOrder,
        onPlayQueueIndex = viewModel::playQueueIndex,
        onRemoveQueueItem = viewModel::removeQueueItem,
        onMoveQueueItem = viewModel::moveQueueItem,
        onClearQueue = viewModel::clearQueue,
        onUndoClearQueue = viewModel::undoClearQueue,
        onQueueClearedOfferEnded = viewModel::queueClearedOfferEnded,
        onRetryPlayback = viewModel::retryPlayback,
        onPlayNextAfterProblem = viewModel::playNextAfterProblem,
        onPrevious = viewModel::skipToPrevious,
        onPlayPause = viewModel::togglePlayback,
        onNext = viewModel::skipToNext,
        onPreviousFolder = viewModel::skipToPreviousFolder,
        onNextFolder = viewModel::skipToNextFolder,
        onSeek = viewModel::seekTo,
        onRefreshPlaybackPosition = viewModel::refreshPlaybackPosition,
        onCyclePlaybackOrder = viewModel::cyclePlaybackOrderMode,
        onSetUsbOutputMode = viewModel::setUsbOutputMode,
        onAnswerUsbOutputConsent = viewModel::answerUsbOutputConsent,
        verificationRegistryState = verificationRegistryState,
        verificationImportResult = verificationImportResult,
        onImportVerificationRegistry = {
            verificationImportResult = null
            verificationImportLauncher.launch(arrayOf("application/json", "text/json", "text/plain"))
        },
        managePhoneOrientation = true,
        appUpdater = application.appUpdater,
        usageStatistics = application.usageStatistics,
        deviceReporter = application.deviceReporter,
        // Reports upload to the same server as statistics; builds without one share and email only,
        // as does every build once the owner retired uploads (#96).
        reportUploadAvailable = BuildConfig.USAGE_ENDPOINT.isNotEmpty() && serviceStatus.reportUploads != ServiceState.RETIRED,
        premiumAccess = application.premiumAccess,
        activationCodes = application.activationCodes,
        openPremiumRequest = openPremiumRequest,
        // Neither question may be shown, and counted, in the frames before the statistics settings are
        // read: the introduction can still take over the open then.
        crashPrompt = application.crashPrompt.takeUnless { usageSnapshot.status == UsageSettingsStatus.LOADING },
        supportPrompt = application.supportPrompt.takeUnless {
            usageIntroductionShown || usageSnapshot.status == UsageSettingsStatus.LOADING
        },
        rebuildNotice = application.libraryRebuildNotice,
        artistSplit = artistSplit,
        onArtistSplitChange = artistSplitPreferences::save,
        lyrics = NowLyricsState(shown = lyricsShown, imported = importedLyrics, sourcesRevision = lyricsSourcesRevision),
        loadLyrics = application.lyricsResolver::load,
        onToggleLyrics = { nowLyricsPreferences.setShown(!lyricsShown) },
        onImportLyrics = { track ->
            lyricsImportTarget = LyricsImportTarget(track.id, track.contentUri, viewModel.lyricsImportGeneration())
            // `.lrc` has no registered MIME type, so the file's content decides (PRD).
            lyricsImportLauncher.launch(arrayOf("*/*"))
        },
        onRemoveLyrics = viewModel::removeLyrics,
        onLyricsImportNoticeShown = viewModel::lyricsImportNoticeShown,
    )
}

private val LyricsImportTargetSaver = Saver<LyricsImportTarget?, ArrayList<Any>>(
    save = { target -> target?.let { arrayListOf(it.trackId, it.contentUri, it.generation) } },
    restore = { saved -> LyricsImportTarget(saved[0] as Long, saved[1] as String, saved[2] as Long) },
)

/**
 * Pure, state-driven app surface. Tests can exercise all primary states without real permissions,
 * MediaStore data, or a foreground Media3 session.
 */
@Composable
fun VesqenAppContent(
    state: VesqenUiState,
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
    onPlayQueueIndex: (Int) -> Unit = {},
    onRemoveQueueItem: (Int) -> Unit = {},
    onMoveQueueItem: (Int, Int) -> Unit = { _, _ -> },
    onClearQueue: () -> Unit = {},
    onUndoClearQueue: () -> Unit = {},
    onQueueClearedOfferEnded: (Long) -> Unit = {},
    onRetryPlayback: () -> Unit = {},
    onPlayNextAfterProblem: () -> Unit = {},
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPreviousFolder: () -> Unit = {},
    onNextFolder: () -> Unit = {},
    onSeek: (positionMs: Long, queueEntryId: String?) -> Unit,
    onRefreshPlaybackPosition: () -> Unit = {},
    onCyclePlaybackOrder: () -> Unit,
    onSetUsbOutputMode: (UsbOutputMode) -> Unit = {},
    onAnswerUsbOutputConsent: (UsbOutputStatus, Boolean) -> Unit = { _, _ -> },
    onAddLibraryFolder: () -> Unit = {},
    onRemoveLibraryFolder: (String) -> Unit = {},
    onRemoveStorageSource: () -> Unit = {},
    onPauseLibraryScan: () -> Unit = {},
    onResumeLibraryScan: () -> Unit = {},
    onAssignUnmatchedRecord: (Long, Long) -> Unit = { _, _ -> },
    onDiscardUnmatchedRecord: (Long) -> Unit = {},
    onDismissUnmatchedRecords: () -> Unit = {},
    motionPolicy: VesqenMotionPolicy? = null,
    managePhoneOrientation: Boolean = false,
    versionName: String = BuildConfig.VERSION_NAME,
    versionCode: Int = BuildConfig.VERSION_CODE,
    playbackTelemetry: PlaybackTelemetry? = null,
    chainPreferencesRepository: ChainDashboardPreferencesRepository? = null,
    diagnosticRecorder: DiagnosticRecorder? = null,
    diagnosticExportFeedback: DiagnosticExportFeedback = DiagnosticExportFeedback.NONE,
    onRequestDiagnosticExport: () -> Unit = {},
    onClearDiagnosticExportFeedback: () -> Unit = {},
    verificationRegistryState: OutputVerificationRegistryState = OutputVerificationRegistryState.Empty,
    verificationImportResult: OutputVerificationImportResult? = null,
    onImportVerificationRegistry: () -> Unit = {},
    appUpdater: AppUpdater? = null,
    usageStatistics: UsageStatistics? = null,
    deviceReporter: DeviceReporter? = null,
    reportUploadAvailable: Boolean = false,
    premiumAccess: PremiumAccess? = null,
    activationCodes: ActivationCodes? = null,
    /** Each increase opens the Pro features page, as after an activation link (#120). */
    openPremiumRequest: Int = 0,
    crashPrompt: CrashPrompt? = null,
    supportPrompt: SupportPrompt? = null,
    supportUrl: String? = supportDevelopmentUrl,
    rebuildNotice: LibraryRebuildNotice? = null,
    artistSplit: ArtistSplitSettings = ArtistSplitSettings(),
    onArtistSplitChange: (ArtistSplitSettings) -> Unit = {},
    lyrics: NowLyricsState = NowLyricsState(),
    loadLyrics: suspend (AudioTrack) -> TrackLyrics = { TrackLyrics.None(folderHint = false) },
    onToggleLyrics: () -> Unit = {},
    onImportLyrics: (AudioTrack) -> Unit = {},
    onRemoveLyrics: (Long) -> Unit = {},
    onLyricsImportNoticeShown: (Long) -> Unit = {},
) {
    val appliedMotionPolicy = motionPolicy ?: rememberVesqenMotionPolicy()
    // One host for the cleared-queue and lyrics notices, which sit at the same place: a notice waits
    // for the one on screen, so a lyrics notice never covers Undo (#191 D11).
    val noticeHostState = remember { SnackbarHostState() }
    // #165: after Clear queue, a notice offers Undo for a while. The offer is the view model's, so an
    // activity recreated meanwhile, such as a landscape Now that turns portrait once the queue is
    // empty, offers it again for the full time (#191 D2). Leaving the composition is not its end.
    val queueClearedMessage = stringResource(R.string.queue_cleared)
    val queueClearedUndo = stringResource(R.string.queue_cleared_undo)
    val queueClearedOffer = state.queueClearedOffer
    LaunchedEffect(queueClearedOffer) {
        if (queueClearedOffer == null) return@LaunchedEffect
        val result = noticeHostState.showSnackbar(queueClearedMessage, queueClearedUndo, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) onUndoClearQueue() else onQueueClearedOfferEnded(queueClearedOffer)
    }
    var showStrictUsbUnavailable by rememberSaveable { mutableStateOf(false) }
    val strictUnavailablePlatform = state.playback.usbOutputStatus.strictUnavailablePlatform
    LaunchedEffect(strictUnavailablePlatform) {
        if (strictUnavailablePlatform == null) showStrictUsbUnavailable = false
    }
    // #119: the first time strict output is turned on, explain once that it is a Pro feature.
    var showStrictIntroduction by rememberSaveable { mutableStateOf(false) }
    val strictIntroductionShown = premiumAccess?.strictIntroductionShown?.collectAsStateWithLifecycle()?.value ?: true
    // The explanation comes before the change itself: on Vesqen's own USB output the change asks for
    // USB permission, and Android's dialog would otherwise open on top of it (4d).
    val setUsbOutputMode: (UsbOutputMode) -> Unit = { mode ->
        if (mode == UsbOutputMode.STRICT_BIT_PERFECT && !strictIntroductionShown) {
            showStrictIntroduction = true
        } else {
            onSetUsbOutputMode(mode)
        }
    }
    StrictUsbUnavailableDialog(
        support = strictUnavailablePlatform.takeIf { showStrictUsbUnavailable },
        onDismiss = { showStrictUsbUnavailable = false },
    )
    val appliedChainPreferencesRepository = chainPreferencesRepository ?: remember {
        InMemoryChainDashboardPreferencesRepository()
    }
    val destinationStateHolder = rememberSaveableStateHolder()
    val libraryProjections = remember { LibraryProjections() }
    var destinationName by rememberSaveable { mutableStateOf(VesqenDestination.LIBRARY.name) }
    var returnDestinationName by rememberSaveable { mutableStateOf(VesqenDestination.LIBRARY.name) }
    var playerReturnDestinationName by rememberSaveable { mutableStateOf(VesqenDestination.LIBRARY.name) }
    var parentReturnDestinationName by rememberSaveable { mutableStateOf(VesqenDestination.LIBRARY.name) }
    var chainReturnDestinationName by rememberSaveable { mutableStateOf(VesqenDestination.LIBRARY.name) }
    // Actions read the saved state when they run. The bar and the mini player get them as function
    // references, which compare equal, so Compose keeps the first one; a copy of the state taken in
    // that composition would make Now return to Library from every tab (#136 R8).
    fun currentNavigation() = VesqenNavigationState(
        destination = VesqenDestination.valueOf(destinationName),
        returnDestination = VesqenDestination.valueOf(returnDestinationName),
        playerReturnDestination = VesqenDestination.valueOf(playerReturnDestinationName),
        parentReturnDestination = VesqenDestination.valueOf(parentReturnDestinationName),
        chainReturnDestination = VesqenDestination.valueOf(chainReturnDestinationName),
    )
    val navigationState = currentNavigation()
    val destination = navigationState.destination
    val onNow = destination == VesqenDestination.NOW
    val hasFocusedPlayer = onNow && state.playback.hasActiveTrack
    // #169: on Now the transport, the liner notes and, at large text, the top bar fill the edges, so
    // a notice there would cover a control. A successful import for the song on Now switches it to
    // the lyrics and is announced once to screen readers; any other result there, or a success for
    // another song, is a dialog (#191 D5). Elsewhere it is a snackbar.
    val lyricsNoticeScope = rememberCoroutineScope()
    var lyricsNoticeSnackbar by remember { mutableStateOf<Job?>(null) }
    val lyricsNotice = state.lyricsImportNotice
    val lyricsNoticeMessage = lyricsNotice?.let { stringResource(lyricsImportMessage(it.result)) }
    var lyricsImportResult by rememberSaveable { mutableStateOf<LyricsImportResult?>(null) }
    var lyricsImportedAnnouncement by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(lyricsNotice?.id, onNow, state.playback.isControllerReady) {
        if (lyricsNotice == null || lyricsNoticeMessage == null) return@LaunchedEffect
        // After process death Now comes back before the player does, so its song is not known yet.
        if (onNow && !state.playback.isControllerReady) return@LaunchedEffect
        when {
            !hasFocusedPlayer -> {
                lyricsNoticeSnackbar?.cancel()
                lyricsNoticeSnackbar = lyricsNoticeScope.launch { noticeHostState.showSnackbar(lyricsNoticeMessage) }
            }
            lyricsNotice.trackId == state.playback.trackId && lyricsNotice.result == LyricsImportResult.IMPORTED -> {
                if (!lyrics.shown) onToggleLyrics()
                lyricsImportedAnnouncement = lyricsNotice.id
            }
            else -> lyricsImportResult = lyricsNotice.result
        }
        onLyricsImportNoticeShown(lyricsNotice.id)
    }
    LaunchedEffect(lyricsImportedAnnouncement) {
        if (lyricsImportedAnnouncement == null) return@LaunchedEffect
        delay(LYRICS_IMPORTED_ANNOUNCEMENT_MILLIS)
        lyricsImportedAnnouncement = null
    }
    // A notice from the Library, shown or waiting, would cover Now's transport or liner notes.
    LaunchedEffect(hasFocusedPlayer) {
        if (hasFocusedPlayer) lyricsNoticeSnackbar?.cancel()
    }
    val lyricsHooks = LyricsHooks(
        lyrics,
        loadLyrics,
        onToggleLyrics,
        onImportLyrics,
        onRemoveLyrics,
        lyricsImportedAnnouncement,
    )
    lyricsImportResult?.let { result ->
        AlertDialog(
            onDismissRequest = { lyricsImportResult = null },
            text = { Text(stringResource(lyricsImportMessage(result))) },
            confirmButton = {
                TextButton(onClick = { lyricsImportResult = null }) {
                    Text(stringResource(R.string.lyrics_import_result_ok))
                }
            },
            modifier = Modifier.testTag("vesqen.lyrics-import-result"),
        )
    }
    val refreshFocusedPlayerPosition = shouldRefreshPlaybackPosition(destination, state.playback)
    val currentRefreshPlaybackPosition by rememberUpdatedState(onRefreshPlaybackPosition)
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, refreshFocusedPlayerPosition, state.playback.trackId) {
        if (!refreshFocusedPlayerPosition) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                currentRefreshPlaybackPosition()
                delay(500)
            }
        }
    }
    val configuration = LocalConfiguration.current
    val isPhone = configuration.smallestScreenWidthDp < 600
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    var playerOrientationOverrideName by rememberSaveable {
        mutableStateOf(PlayerOrientationOverride.FOLLOW_SYSTEM.name)
    }
    val playerOrientationOverride = PlayerOrientationOverride.valueOf(playerOrientationOverrideName)
    LaunchedEffect(hasFocusedPlayer) {
        if (!hasFocusedPlayer) {
            playerOrientationOverrideName = PlayerOrientationOverride.FOLLOW_SYSTEM.name
        }
    }
    PhoneOrientationPolicy(
        hasFocusedPlayer = hasFocusedPlayer,
        playerOverride = playerOrientationOverride,
        enabled = managePhoneOrientation,
    )
    // The focused player owns the window. In landscape the shell drops the rail altogether; in
    // portrait the rail stays in the layout and yields its width while Now is open.
    val isSecondaryDetail = destination.isSecondaryDetail
    val windowWidth = with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.width.toDp()
    }
    val useNavigationRail = windowWidth >= 600.dp &&
        !(hasFocusedPlayer && isLandscape) && !isSecondaryDetail

    fun applyNavigation(updated: VesqenNavigationState) {
        destinationName = updated.destination.name
        returnDestinationName = updated.returnDestination.name
        playerReturnDestinationName = updated.playerReturnDestination.name
        parentReturnDestinationName = updated.parentReturnDestination.name
        chainReturnDestinationName = updated.chainReturnDestination.name
    }

    fun selectTopLevel(destination: VesqenDestination) {
        applyNavigation(currentNavigation().selectTopLevel(destination))
    }

    fun openChain() {
        applyNavigation(currentNavigation().openChain())
    }

    val chainOpenedInContext = navigationState.chainOpenedInContext
    val settingsUnderneath = navigationState.settingsUnderneath

    fun openAbout() {
        applyNavigation(currentNavigation().openAbout())
    }

    fun openPrivacyPolicy() {
        applyNavigation(currentNavigation().openPrivacyPolicy())
    }

    fun openLicenses() {
        applyNavigation(currentNavigation().openLicenses())
    }

    fun openUsageStatistics() {
        applyNavigation(currentNavigation().openUsageStatistics())
    }

    fun openDeviceReport() {
        applyNavigation(currentNavigation().openDeviceReport())
    }

    fun openPremium() {
        applyNavigation(currentNavigation().openPremium())
    }

    fun openAudioOutput() {
        applyNavigation(currentNavigation().openAudioOutput())
    }

    LaunchedEffect(openPremiumRequest) {
        if (openPremiumRequest > 0 && premiumAccess != null) openPremium()
    }

    fun closeStrictIntroduction() {
        showStrictIntroduction = false
        premiumAccess?.markStrictIntroductionShown()
        onSetUsbOutputMode(UsbOutputMode.STRICT_BIT_PERFECT)
    }

    // #113: after a crash or ANR, ask once. The statistics introduction, when due, comes first.
    val crashPromptDue = crashPrompt?.due?.collectAsStateWithLifecycle()?.value == true
    var showCrashPrompt by rememberSaveable { mutableStateOf(false) }
    var askedThisOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(crashPromptDue, deviceReporter) {
        if (crashPromptDue && deviceReporter != null) {
            showCrashPrompt = true
            askedThisOpen = true
            // Marked once it is on screen, so the same crash is never asked about again.
            crashPrompt?.markShown()
        }
    }

    // #165: after a corrupt catalog was rebuilt, say once what was lost, before any other question.
    val rebuildNoticeDue = rebuildNotice?.due?.collectAsStateWithLifecycle()?.value == true
    var showRebuildNotice by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(rebuildNoticeDue) {
        if (rebuildNoticeDue) {
            showRebuildNotice = true
            askedThisOpen = true
            rebuildNotice?.markShown()
        }
    }

    // #151: now and then the GitHub build asks for support, only in an open that asks nothing else:
    // it waits until the crash records are read, and an open with the crash question is left alone.
    val crashPromptChecked = crashPrompt?.checked?.collectAsStateWithLifecycle()?.value ?: true
    val supportPromptDue = supportPrompt?.due?.collectAsStateWithLifecycle()?.value == true
    var showSupportPrompt by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(supportPrompt) { supportPrompt?.check() }
    LaunchedEffect(supportPromptDue, crashPromptChecked, crashPromptDue) {
        val crashQuestionComing = crashPromptDue && deviceReporter != null
        if (supportPromptDue && supportUrl != null && crashPromptChecked && !crashQuestionComing && !askedThisOpen) {
            showSupportPrompt = true
            askedThisOpen = true
            supportPrompt?.markShown()
        }
    }

    val screenOffKeepAlive = LocalScreenOffKeepAlive.current
    val screenOffGuidanceDue = screenOffKeepAlive?.guidanceDue?.collectAsStateWithLifecycle()?.value == true
    val ownOutputPlaying = state.playback.usbOutputStatus.let { it.phase == UsbOutputPhase.ACTIVE && it.usesDirectUsb }
    val playbackInterruptions = LocalPlaybackInterruptions.current
    val playbackInterruption = playbackInterruptions?.current?.collectAsStateWithLifecycle()?.value
    val skipUnplayable = LocalUnplayableTrackSettings.current?.skip?.collectAsStateWithLifecycle()?.value
    if (showRebuildNotice) {
        LibraryRebuiltDialog(onDismiss = { showRebuildNotice = false })
    } else if (showCrashPrompt && deviceReporter != null) {
        CrashPromptDialog(
            onReview = {
                showCrashPrompt = false
                // Recent errors hold Android's records of ANRs and native crashes (type and time).
                deviceReporter.setOptions(DeviceReportOptions(recentErrors = true, crashes = true))
                openDeviceReport()
            },
            onDecline = {
                showCrashPrompt = false
                crashPrompt?.decline()
            },
            // Closed without an answer: not asked again, and the records stay until they expire.
            onDismiss = { showCrashPrompt = false },
        )
    } else if (showSupportPrompt && supportUrl != null) {
        val context = LocalContext.current
        SupportPromptDialog(
            onSupport = {
                openInBrowser(context, supportUrl).also { opened ->
                    if (opened) {
                        showSupportPrompt = false
                        supportPrompt?.finish()
                    }
                }
            },
            onLater = { showSupportPrompt = false },
            onNever = {
                showSupportPrompt = false
                supportPrompt?.finish()
            },
        )
    } else if (showStrictIntroduction && premiumAccess != null) {
        StrictOutputIntroductionDialog(
            notCharging = premiumAccess.state.collectAsStateWithLifecycle().value == PremiumState.NotCharging,
            onDismiss = ::closeStrictIntroduction,
            onOpenPremium = {
                closeStrictIntroduction()
                openPremium()
            },
        )
    } else if (screenOffKeepAlive != null && screenOffGuidanceDue && ownOutputPlaying) {
        val context = LocalContext.current
        ScreenOffPlaybackDialog(
            onOpenSystemSettings = {
                screenOffKeepAlive.finishGuidance()
                openBackgroundPowerSettings(context)
            },
            onKeepAlive = {
                screenOffKeepAlive.setEnabled(true)
                screenOffKeepAlive.finishGuidance()
            },
            onNotNow = screenOffKeepAlive::finishGuidance,
        )
    } else if (playbackInterruptions != null && playbackInterruption != null &&
        // A strict USB failure explains itself below.
        state.playback.usbOutputStatus.phase != UsbOutputPhase.FAILED
    ) {
        val acknowledge = { playbackInterruptions.acknowledge(playbackInterruption.id) }
        PlaybackProblemDialog(
            interruption = playbackInterruption,
            // A one-track queue under repeat all would only come back to the same track.
            canSkipNext = state.playback.canSkipNext && state.playback.queueSize > 1,
            showAutoSkipNote = skipUnplayable == false,
            onRetry = {
                acknowledge()
                onRetryPlayback()
            },
            onNext = {
                acknowledge()
                onPlayNextAfterProblem()
            },
            onDismiss = acknowledge,
        )
    } else {
        // A failure waits while any explanation above is open.
        StrictUsbFailureDialog(
            status = state.playback.usbOutputStatus,
            canChangeOutputMode = state.playback.canSetUsbOutputMode,
            onSetUsbOutputMode = setUsbOutputMode,
            onOpenPremium = if (premiumAccess != null) ::openPremium else null,
            onAnswerUsbOutputConsent = onAnswerUsbOutputConsent,
        )
    }

    fun togglePlayerOrientation() {
        playerOrientationOverrideName = if (isLandscape) {
            PlayerOrientationOverride.FORCE_PORTRAIT.name
        } else {
            PlayerOrientationOverride.FORCE_LANDSCAPE.name
        }
    }

    fun navigateBack() {
        applyNavigation(currentNavigation().back())
    }

    BackHandler(enabled = destination != VesqenDestination.LIBRARY) {
        navigateBack()
    }

    if (useNavigationRail) {
        Row(modifier = modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = !hasFocusedPlayer,
                enter = fadeIn(tween(appliedMotionPolicy.stateChangeMillis)) +
                    expandHorizontally(tween(appliedMotionPolicy.stateChangeMillis)),
                exit = fadeOut(tween(appliedMotionPolicy.stateChangeMillis)) +
                    shrinkHorizontally(tween(appliedMotionPolicy.stateChangeMillis)),
                label = "vesqen.navigation-rail-visibility",
            ) {
                VesqenNavigation(
                    selectedDestination = destination,
                    onDestinationSelected = ::selectTopLevel,
                    useNavigationRail = true,
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(NavigationRailWidth),
                )
            }
            VesqenDestinationFrame(
                state = state,
                destination = destination,
                destinationStateHolder = destinationStateHolder,
                libraryProjections = libraryProjections,
                showNavigation = false,
                chainOpenedInContext = chainOpenedInContext,
                settingsUnderneath = settingsUnderneath,
                motionPolicy = appliedMotionPolicy,
                playbackTelemetry = playbackTelemetry,
                chainPreferencesRepository = appliedChainPreferencesRepository,
                diagnosticRecorder = diagnosticRecorder,
                diagnosticExportFeedback = diagnosticExportFeedback,
                onRequestDiagnosticExport = onRequestDiagnosticExport,
                onClearDiagnosticExportFeedback = onClearDiagnosticExportFeedback,
                onDestinationSelected = ::selectTopLevel,
                onOpenChain = ::openChain,
                onOpenAbout = ::openAbout,
                onOpenPrivacyPolicy = ::openPrivacyPolicy,
                onOpenLicenses = ::openLicenses,
                appUpdater = appUpdater,
                onOpenUsageStatistics = ::openUsageStatistics,
                onOpenDeviceReport = ::openDeviceReport,
                onOpenAudioOutput = ::openAudioOutput,
                usageStatistics = usageStatistics,
                deviceReporter = deviceReporter,
                reportUploadAvailable = reportUploadAvailable,
                onNavigateBack = ::navigateBack,
                onRequestMusicAccess = onRequestMusicAccess,
                onOpenAppSettings = onOpenAppSettings,
                onOpenNotificationSettings = onOpenNotificationSettings,
                onRescan = onRescan,
                onAddLibraryFolder = onAddLibraryFolder,
                onRemoveLibraryFolder = onRemoveLibraryFolder,
                onRemoveStorageSource = onRemoveStorageSource,
                onPauseLibraryScan = onPauseLibraryScan,
                onResumeLibraryScan = onResumeLibraryScan,
                onAssignUnmatchedRecord = onAssignUnmatchedRecord,
                onDiscardUnmatchedRecord = onDiscardUnmatchedRecord,
                onDismissUnmatchedRecords = onDismissUnmatchedRecords,
                onTrackSelected = onTrackSelected,
                onPlayQueue = onPlayQueue,
                onToggleFavorite = onToggleFavorite,
                onPlayNext = onPlayNext,
                onAddToQueue = onAddToQueue,
                onCreatePlaylist = onCreatePlaylist,
                onRenamePlaylist = onRenamePlaylist,
                onDeletePlaylist = onDeletePlaylist,
                onAddTrackToPlaylist = onAddTrackToPlaylist,
                onRemoveTrackFromPlaylist = onRemoveTrackFromPlaylist,
                onMovePlaylistTrack = onMovePlaylistTrack,
                onSaveTrackOrder = onSaveTrackOrder,
                onPlayQueueIndex = onPlayQueueIndex,
                onRemoveQueueItem = onRemoveQueueItem,
                onMoveQueueItem = onMoveQueueItem,
                onClearQueue = onClearQueue,
                noticeHostState = noticeHostState,
                onPrevious = onPrevious,
                onPlayPause = onPlayPause,
                onNext = onNext,
                onPreviousFolder = onPreviousFolder,
                onNextFolder = onNextFolder,
                onSeek = onSeek,
                onCyclePlaybackOrder = onCyclePlaybackOrder,
                onSetUsbOutputMode = setUsbOutputMode,
                onExplainStrictUsbUnavailable = { showStrictUsbUnavailable = true },
                premiumAccess = premiumAccess,
                activationCodes = activationCodes,
                onOpenPremium = ::openPremium,
                artistSplit = artistSplit,
                onArtistSplitChange = onArtistSplitChange,
                lyricsHooks = lyricsHooks,
                verificationRegistryState = verificationRegistryState,
                verificationImportResult = verificationImportResult,
                onImportVerificationRegistry = onImportVerificationRegistry,
                onTogglePlayerOrientation = ::togglePlayerOrientation,
                showOrientationToggle = isPhone,
                isLandscape = isLandscape,
                versionName = versionName,
                versionCode = versionCode,
                modifier = Modifier.weight(1f),
            )
        }
    } else {
        VesqenDestinationFrame(
            state = state,
            destination = destination,
            destinationStateHolder = destinationStateHolder,
            libraryProjections = libraryProjections,
            showNavigation = true,
            chainOpenedInContext = chainOpenedInContext,
            settingsUnderneath = settingsUnderneath,
            motionPolicy = appliedMotionPolicy,
            playbackTelemetry = playbackTelemetry,
            chainPreferencesRepository = appliedChainPreferencesRepository,
            diagnosticRecorder = diagnosticRecorder,
            diagnosticExportFeedback = diagnosticExportFeedback,
            onRequestDiagnosticExport = onRequestDiagnosticExport,
            onClearDiagnosticExportFeedback = onClearDiagnosticExportFeedback,
            onDestinationSelected = ::selectTopLevel,
            onOpenChain = ::openChain,
            onOpenAbout = ::openAbout,
            onOpenPrivacyPolicy = ::openPrivacyPolicy,
            onOpenLicenses = ::openLicenses,
            appUpdater = appUpdater,
            onOpenUsageStatistics = ::openUsageStatistics,
            onOpenDeviceReport = ::openDeviceReport,
            onOpenAudioOutput = ::openAudioOutput,
            usageStatistics = usageStatistics,
            deviceReporter = deviceReporter,
            reportUploadAvailable = reportUploadAvailable,
            onNavigateBack = ::navigateBack,
            onRequestMusicAccess = onRequestMusicAccess,
            onOpenAppSettings = onOpenAppSettings,
            onOpenNotificationSettings = onOpenNotificationSettings,
            onRescan = onRescan,
            onAddLibraryFolder = onAddLibraryFolder,
            onRemoveLibraryFolder = onRemoveLibraryFolder,
            onRemoveStorageSource = onRemoveStorageSource,
            onPauseLibraryScan = onPauseLibraryScan,
            onResumeLibraryScan = onResumeLibraryScan,
            onAssignUnmatchedRecord = onAssignUnmatchedRecord,
            onDiscardUnmatchedRecord = onDiscardUnmatchedRecord,
            onDismissUnmatchedRecords = onDismissUnmatchedRecords,
            onTrackSelected = onTrackSelected,
            onPlayQueue = onPlayQueue,
            onToggleFavorite = onToggleFavorite,
            onPlayNext = onPlayNext,
            onAddToQueue = onAddToQueue,
            onCreatePlaylist = onCreatePlaylist,
            onRenamePlaylist = onRenamePlaylist,
            onDeletePlaylist = onDeletePlaylist,
            onAddTrackToPlaylist = onAddTrackToPlaylist,
            onRemoveTrackFromPlaylist = onRemoveTrackFromPlaylist,
            onMovePlaylistTrack = onMovePlaylistTrack,
            onSaveTrackOrder = onSaveTrackOrder,
            onPlayQueueIndex = onPlayQueueIndex,
            onRemoveQueueItem = onRemoveQueueItem,
            onMoveQueueItem = onMoveQueueItem,
            onClearQueue = onClearQueue,
            noticeHostState = noticeHostState,
            onPrevious = onPrevious,
            onPlayPause = onPlayPause,
            onNext = onNext,
            onPreviousFolder = onPreviousFolder,
            onNextFolder = onNextFolder,
            onSeek = onSeek,
            onCyclePlaybackOrder = onCyclePlaybackOrder,
            onSetUsbOutputMode = setUsbOutputMode,
            onExplainStrictUsbUnavailable = { showStrictUsbUnavailable = true },
            premiumAccess = premiumAccess,
            activationCodes = activationCodes,
            onOpenPremium = ::openPremium,
            artistSplit = artistSplit,
            onArtistSplitChange = onArtistSplitChange,
            lyricsHooks = lyricsHooks,
            verificationRegistryState = verificationRegistryState,
            verificationImportResult = verificationImportResult,
            onImportVerificationRegistry = onImportVerificationRegistry,
            onTogglePlayerOrientation = ::togglePlayerOrientation,
            showOrientationToggle = isPhone,
            isLandscape = isLandscape,
            versionName = versionName,
            versionCode = versionCode,
            modifier = modifier,
        )
    }
}

/** The transition between destinations, also used between Settings and the pages opened from it. */
private fun destinationTransform(
    initial: VesqenDestination,
    target: VesqenDestination,
    motionPolicy: VesqenMotionPolicy,
    playerExpandContentMillis: Int,
    playerReturnContentMillis: Int,
): ContentTransform {
    // Now and Chain are neighbouring tabs; moving between them is a sideways step,
    // not the player rising from or settling into the mini-player.
    val opensFocusedPlayer = target == VesqenDestination.NOW &&
        initial != VesqenDestination.CHAIN && !initial.isSecondaryDetail
    val closesFocusedPlayer = initial == VesqenDestination.NOW &&
        target != VesqenDestination.CHAIN && !target.isSecondaryDetail
    return when {
        motionPolicy.reduceMotion -> {
            fadeIn(animationSpec = tween(motionPolicy.stateChangeMillis)) togetherWith
                fadeOut(animationSpec = tween(motionPolicy.stateChangeMillis))
        }

        opensFocusedPlayer -> {
            (fadeIn(
                animationSpec = tween(
                    durationMillis = playerExpandContentMillis,
                    delayMillis = motionPolicy.playerHandoffDelayMillis,
                    easing = FocusedPlayerEasing,
                ),
            ) + slideInVertically(
                animationSpec = tween(
                    durationMillis = playerExpandContentMillis,
                    delayMillis = motionPolicy.playerHandoffDelayMillis,
                    easing = FocusedPlayerEasing,
                ),
                initialOffsetY = { height -> height / 4 },
            ) + scaleIn(
                initialScale = .94f,
                animationSpec = tween(
                    durationMillis = playerExpandContentMillis,
                    delayMillis = motionPolicy.playerHandoffDelayMillis,
                    easing = FocusedPlayerEasing,
                ),
            )) togetherWith
                (fadeOut(
                    animationSpec = tween(
                        durationMillis = motionPolicy.stateChangeMillis,
                        easing = FocusedPlayerEasing,
                    ),
                ) + slideOutVertically(
                    animationSpec = tween(
                        durationMillis = motionPolicy.stateChangeMillis,
                        easing = FocusedPlayerEasing,
                    ),
                    targetOffsetY = { height -> -height / 24 },
                ) + scaleOut(
                    targetScale = .99f,
                    animationSpec = tween(
                        durationMillis = motionPolicy.stateChangeMillis,
                        easing = FocusedPlayerEasing,
                    ),
                ))
        }

        closesFocusedPlayer -> {
            (fadeIn(
                animationSpec = tween(
                    durationMillis = playerReturnContentMillis,
                    delayMillis = motionPolicy.playerReturnRevealDelayMillis,
                    easing = FocusedPlayerEasing,
                ),
            ) + slideInVertically(
                animationSpec = tween(
                    durationMillis = playerReturnContentMillis,
                    delayMillis = motionPolicy.playerReturnRevealDelayMillis,
                    easing = FocusedPlayerEasing,
                ),
                initialOffsetY = { height -> -height / 28 },
            ) + scaleIn(
                initialScale = .99f,
                animationSpec = tween(
                    durationMillis = playerReturnContentMillis,
                    delayMillis = motionPolicy.playerReturnRevealDelayMillis,
                    easing = FocusedPlayerEasing,
                ),
            )) togetherWith
                (fadeOut(
                    animationSpec = tween(
                        durationMillis = motionPolicy.playerCollapseMillis -
                            motionPolicy.playerHandoffDelayMillis,
                        easing = FocusedPlayerEasing,
                    ),
                ) + slideOutVertically(
                    animationSpec = tween(
                        durationMillis = motionPolicy.playerCollapseMillis,
                        easing = FocusedPlayerEasing,
                    ),
                    targetOffsetY = { height -> height / 4 },
                ) + scaleOut(
                    targetScale = .94f,
                    animationSpec = tween(
                        durationMillis = motionPolicy.playerCollapseMillis,
                        easing = FocusedPlayerEasing,
                    ),
                ))
        }

        else -> {
            val returning = target.navigationOrder < initial.navigationOrder
            val direction = if (returning) -1 else 1
            val duration = motionPolicy.playerExpandMillis
            (fadeIn(animationSpec = tween(duration)) +
                slideInHorizontally(animationSpec = tween(duration)) {
                    it * direction / if (returning) 12 else 4
                }) togetherWith
                (fadeOut(animationSpec = tween(duration)) +
                    slideOutHorizontally(animationSpec = tween(duration)) {
                        -it * direction / if (returning) 4 else 12
                    })
        }
    }.apply {
        // Keep the retreating surface above its destination so the incoming opaque
        // page cannot cover the player's collapse or a detail's return animation.
        targetContentZIndex = when {
            target.isSecondaryDetail -> 2f + target.detailDepth
            target == VesqenDestination.CHAIN -> 3f
            target == VesqenDestination.NOW -> 2f
            target == VesqenDestination.SETTINGS -> 1f
            else -> 0f
        }
    }
}

/** The last page the Settings stack showed, so the stack leaves as that page. */
private class SettingsStackPage(var destination: VesqenDestination = VesqenDestination.SETTINGS)

/**
 * Settings with the page opened from it on top (#50). Settings stays composed while covered, so
 * Back reveals it instead of composing it again. Covered and still, it is not placed (not drawn,
 * not touchable) and its semantics are cleared, so TalkBack and tests do not find it under the page.
 * Both layers move as the destination transition did.
 */
@Composable
private fun SettingsStack(
    page: VesqenDestination,
    motionPolicy: VesqenMotionPolicy,
    transform: (VesqenDestination, VesqenDestination) -> ContentTransform,
    content: @Composable (VesqenDestination) -> Unit,
) {
    val covering = page.takeUnless { it == VesqenDestination.SETTINGS }
    val cover = updateTransition(covering, label = "vesqen.settings-cover")
    val millis = if (motionPolicy.reduceMotion) motionPolicy.stateChangeMillis else motionPolicy.playerExpandMillis
    val alpha by cover.animateFloat({ tween(millis) }, label = "vesqen.settings-alpha") { top ->
        if (top == null) 1f else 0f
    }
    // Settings moves as the destination transition moved it: a twelfth left under a detail, a
    // quarter right under Chain, the tab to its left.
    val shift by cover.animateFloat({ tween(millis) }, label = "vesqen.settings-shift") { top ->
        when {
            top == null || motionPolicy.reduceMotion -> 0f
            top.navigationOrder > VesqenDestination.SETTINGS.navigationOrder -> -1f / 12
            else -> 1f / 4
        }
    }
    val hidden = cover.currentState != null && cover.targetState != null
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .then(if (hidden) Modifier.clearAndSetSemantics {} else Modifier)
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) {
                        if (!hidden) placeable.place(0, 0)
                    }
                }
                .graphicsLayer {
                    this.alpha = alpha
                    translationX = shift * size.width
                },
        ) {
            content(VesqenDestination.SETTINGS)
        }
        AnimatedContent(
            targetState = covering,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                // No size animation: the empty state over Settings must not make the page grow in.
                transform(initialState ?: VesqenDestination.SETTINGS, targetState ?: VesqenDestination.SETTINGS) using null
            },
            label = "vesqen-settings-page",
        ) { top ->
            if (top != null) content(top)
        }
    }
}

@Composable
private fun VesqenDestinationFrame(
    state: VesqenUiState,
    destination: VesqenDestination,
    destinationStateHolder: SaveableStateHolder,
    libraryProjections: LibraryProjections,
    showNavigation: Boolean,
    chainOpenedInContext: Boolean,
    settingsUnderneath: Boolean,
    motionPolicy: VesqenMotionPolicy,
    playbackTelemetry: PlaybackTelemetry?,
    chainPreferencesRepository: ChainDashboardPreferencesRepository,
    diagnosticRecorder: DiagnosticRecorder?,
    diagnosticExportFeedback: DiagnosticExportFeedback,
    onRequestDiagnosticExport: () -> Unit,
    onClearDiagnosticExportFeedback: () -> Unit,
    onDestinationSelected: (VesqenDestination) -> Unit,
    onOpenChain: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenPrivacyPolicy: () -> Unit,
    onOpenLicenses: () -> Unit,
    appUpdater: AppUpdater?,
    onOpenUsageStatistics: () -> Unit,
    onOpenDeviceReport: () -> Unit,
    onOpenAudioOutput: () -> Unit,
    usageStatistics: UsageStatistics?,
    deviceReporter: DeviceReporter?,
    reportUploadAvailable: Boolean,
    onNavigateBack: () -> Unit,
    onRequestMusicAccess: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onRescan: () -> Unit,
    onAddLibraryFolder: () -> Unit,
    onRemoveLibraryFolder: (String) -> Unit,
    onRemoveStorageSource: () -> Unit,
    onPauseLibraryScan: () -> Unit,
    onResumeLibraryScan: () -> Unit,
    onAssignUnmatchedRecord: (Long, Long) -> Unit,
    onDiscardUnmatchedRecord: (Long) -> Unit,
    onDismissUnmatchedRecords: () -> Unit,
    onTrackSelected: (AudioTrack) -> Unit,
    onPlayQueue: (List<AudioTrack>, Int) -> Unit,
    onToggleFavorite: (Long, Boolean) -> Unit,
    onPlayNext: (AudioTrack) -> Unit,
    onAddToQueue: (AudioTrack) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onRenamePlaylist: (Long, String) -> Unit,
    onDeletePlaylist: (Long) -> Unit,
    onAddTrackToPlaylist: (Long, Long) -> Unit,
    onRemoveTrackFromPlaylist: (Long, Long) -> Unit,
    onMovePlaylistTrack: (Long, Int, Int) -> Unit,
    onSaveTrackOrder: suspend (Long?, List<Long>) -> Boolean,
    onPlayQueueIndex: (Int) -> Unit,
    onRemoveQueueItem: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onClearQueue: () -> Unit,
    noticeHostState: SnackbarHostState,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPreviousFolder: () -> Unit = {},
    onNextFolder: () -> Unit = {},
    onSeek: (positionMs: Long, queueEntryId: String?) -> Unit,
    onCyclePlaybackOrder: () -> Unit,
    onSetUsbOutputMode: (UsbOutputMode) -> Unit,
    onExplainStrictUsbUnavailable: () -> Unit,
    premiumAccess: PremiumAccess?,
    activationCodes: ActivationCodes?,
    onOpenPremium: () -> Unit,
    artistSplit: ArtistSplitSettings,
    onArtistSplitChange: (ArtistSplitSettings) -> Unit,
    lyricsHooks: LyricsHooks,
    verificationRegistryState: OutputVerificationRegistryState,
    verificationImportResult: OutputVerificationImportResult?,
    onImportVerificationRegistry: () -> Unit,
    onTogglePlayerOrientation: () -> Unit,
    showOrientationToggle: Boolean,
    isLandscape: Boolean,
    versionName: String,
    versionCode: Int,
    modifier: Modifier = Modifier,
) {
    val usesFocusedPlayerInsets = destination == VesqenDestination.NOW && state.playback.hasActiveTrack
    val showMiniPlayer = state.playback.hasActiveTrack &&
        destination != VesqenDestination.NOW && !destination.isSecondaryDetail
    var libraryPageBackground by remember { mutableStateOf(Color.Unspecified) }
    // Now with a track is a focused player in every orientation (DESIGN.md "Focus mode"): the
    // navigation yields to it, and the player's own Back and Android Back leave it.
    val showCompactNavigation = showNavigation && !usesFocusedPlayerInsets && !destination.isSecondaryDetail
    val miniPlayerContentClearance = if (showMiniPlayer) {
        MiniPlayerHeight + VesqenSpacing.xxs
    } else {
        0.dp
    }
    val miniPlayerBottomPadding = if (showCompactNavigation) {
        CompactNavigationBarContentHeight + VesqenSpacing.xxs
    } else {
        VesqenSpacing.md
    }
    val playerExpandContentMillis =
        (motionPolicy.playerExpandMillis - motionPolicy.playerHandoffDelayMillis).coerceAtLeast(1)
    val playerReturnContentMillis =
        (motionPolicy.playerCollapseMillis - motionPolicy.playerReturnRevealDelayMillis).coerceAtLeast(1)
    val currentTrack = remember(state.playback.trackId, state.library.tracks) {
        state.playback.trackId?.let { id ->
            state.library.tracks.firstOrNull { it.id == id }
        }
    }
    // The controller can reconnect before a freshly-scanned library has been delivered. Retain
    // Media3's opaque metadata in that brief state so the mini and focus player do not regress to
    // a branded placeholder merely because the UI map is still empty.
    // A playing SAF item remains independently authorised by its persisted tree grant. Broad
    // MediaStore permission is therefore not a valid gate for the MediaSession fallback; the
    // loader itself safely handles a URI whose underlying grant has actually been revoked.
    val artworkTrack = currentTrack ?: state.playback.toArtworkTrackOrNull()
    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            // An open album tints the Library edge to edge, behind the status bar too; the bar and
            // the mini player keep their own paper surfaces.
            containerColor = libraryPageBackground.takeIf {
                destination == VesqenDestination.LIBRARY && it.isSpecified
            } ?: MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            contentWindowInsets = if (usesFocusedPlayerInsets) {
                WindowInsets(0, 0, 0, 0)
            } else {
                ScaffoldDefaults.contentWindowInsets
            },
            bottomBar = {
                if (showNavigation && !destination.isSecondaryDetail) {
                    // Keep the compact navigation in composition until its exit completes. The
                    // focused player can then take over the window without the shell snapping
                    // away one frame before the player starts moving.
                    AnimatedVisibility(
                        visible = showCompactNavigation,
                        enter = if (motionPolicy.reduceMotion) {
                            fadeIn(animationSpec = tween(motionPolicy.stateChangeMillis))
                        } else {
                            fadeIn(
                                animationSpec = tween(
                                    durationMillis = playerReturnContentMillis,
                                    delayMillis = motionPolicy.playerReturnRevealDelayMillis,
                                    easing = FocusedPlayerEasing,
                                ),
                            ) + slideInVertically(
                                animationSpec = tween(
                                    durationMillis = playerReturnContentMillis,
                                    delayMillis = motionPolicy.playerReturnRevealDelayMillis,
                                    easing = FocusedPlayerEasing,
                                ),
                                initialOffsetY = { height -> height / 2 },
                            )
                        },
                        exit = if (motionPolicy.reduceMotion) {
                            fadeOut(animationSpec = tween(motionPolicy.stateChangeMillis))
                        } else {
                            fadeOut(
                                animationSpec = tween(
                                    durationMillis = motionPolicy.stateChangeMillis,
                                    easing = FocusedPlayerEasing,
                                ),
                            ) + slideOutVertically(
                                animationSpec = tween(
                                    durationMillis = motionPolicy.stateChangeMillis,
                                    easing = FocusedPlayerEasing,
                                ),
                                targetOffsetY = { height -> height / 2 },
                            )
                        },
                        label = "vesqen.compact-navigation-visibility",
                    ) {
                        VesqenNavigation(
                            selectedDestination = destination,
                            onDestinationSelected = onDestinationSelected,
                            useNavigationRail = false,
                        )
                    }
                }
            },
        ) { innerPadding ->
            val destinationPage: @Composable (VesqenDestination) -> Unit = { activeDestination ->
                // During destination transitions keep the outgoing focused player edge-to-edge until
                // it fades out. Applying the incoming Library padding here would flash a white inset.
                // In portrait the player stops above the bar, which already includes the system
                // navigation inset, so the player must not pad for that inset a second time. Now
                // passes no content insets, so innerPadding holds only the bar. Read it through
                // padding(), at layout time: Scaffold rewrites it while measuring, and reading it
                // here in composition restarts this content and skips the player's entrance.
                val destinationModifier = if (
                    activeDestination == VesqenDestination.NOW && state.playback.hasActiveTrack
                ) {
                    if (showCompactNavigation) {
                        Modifier
                            .padding(innerPadding)
                            .consumeWindowInsets(WindowInsets.navigationBars)
                    } else {
                        Modifier
                    }
                } else {
                    Modifier
                        .padding(innerPadding)
                        .padding(bottom = miniPlayerContentClearance)
                }
                when (activeDestination) {
                    VesqenDestination.LIBRARY -> destinationStateHolder.SaveableStateProvider(
                        key = VesqenDestination.LIBRARY.name,
                    ) {
                        LibraryScreen(
                            projections = libraryProjections,
                            onPageBackgroundChange = { libraryPageBackground = it },
                            state = state.library,
                            playback = state.playback,
                            onRequestMusicAccess = onRequestMusicAccess,
                            onOpenAppSettings = onOpenAppSettings,
                            onOpenNotificationSettings = onOpenNotificationSettings,
                            onRescan = onRescan,
                            onAddLibraryFolder = onAddLibraryFolder,
                            onRemoveLibraryFolder = onRemoveLibraryFolder,
                            onRemoveStorageSource = onRemoveStorageSource,
                            onPauseLibraryScan = onPauseLibraryScan,
                            onResumeLibraryScan = onResumeLibraryScan,
                            onAssignUnmatchedRecord = onAssignUnmatchedRecord,
                            onDiscardUnmatchedRecord = onDiscardUnmatchedRecord,
                            onDismissUnmatchedRecords = onDismissUnmatchedRecords,
                            onTrackSelected = onTrackSelected,
                            onPlayQueue = onPlayQueue,
                            onToggleFavorite = onToggleFavorite,
                            onPlayNext = onPlayNext,
                            onAddToQueue = onAddToQueue,
                            onCreatePlaylist = onCreatePlaylist,
                            onRenamePlaylist = onRenamePlaylist,
                            onDeletePlaylist = onDeletePlaylist,
                            onAddTrackToPlaylist = onAddTrackToPlaylist,
                            onRemoveTrackFromPlaylist = onRemoveTrackFromPlaylist,
                            onMovePlaylistTrack = onMovePlaylistTrack,
                            onSaveTrackOrder = onSaveTrackOrder,
                            motionPolicy = motionPolicy,
                            artistSplit = artistSplit,
                            lyrics = lyricsHooks.state,
                            loadLyrics = lyricsHooks.load,
                            onImportLyrics = lyricsHooks.onImport,
                            onRemoveLyrics = lyricsHooks.onRemove,
                            modifier = destinationModifier,
                        )
                    }

                    // Like Library and Settings, Now keeps its open notes and panels while another page
                    // covers it, such as Audio output opened from its output-mode dialog or Chain, so Back
                    // returns to Now as it was (#249).
                    VesqenDestination.NOW -> destinationStateHolder.SaveableStateProvider(
                        key = VesqenDestination.NOW.name,
                    ) {
                        NowScreen(
                            playbackTelemetry = playbackTelemetry,
                            onSetUsbOutputMode = onSetUsbOutputMode,
                            onExplainStrictUsbUnavailable = onExplainStrictUsbUnavailable,
                            onOpenAudioOutput = onOpenAudioOutput,
                            onToggleFavorite = onToggleFavorite,
                            snapshot = state.playback,
                            currentTrack = currentTrack,
                            artworkTrack = artworkTrack,
                            onBackToLibrary = onNavigateBack,
                            onOpenChain = onOpenChain,
                            onCyclePlaybackOrder = onCyclePlaybackOrder,
                            onPrevious = onPrevious,
                            onPlayPause = onPlayPause,
                            onNext = onNext,
                            onPreviousFolder = onPreviousFolder,
                            onNextFolder = onNextFolder,
                            onSeek = onSeek,
                            onPlayQueueIndex = onPlayQueueIndex,
                            onRemoveQueueItem = onRemoveQueueItem,
                            onMoveQueueItem = onMoveQueueItem,
                            onClearQueue = onClearQueue,
                            onToggleOrientation = onTogglePlayerOrientation,
                            showOrientationToggle = showOrientationToggle,
                            isLandscape = isLandscape,
                            motionPolicy = motionPolicy,
                            lyrics = lyricsHooks.state,
                            loadLyrics = lyricsHooks.load,
                            onToggleLyrics = lyricsHooks.onToggle,
                            onImportLyrics = lyricsHooks.onImport,
                            onRemoveLyrics = lyricsHooks.onRemove,
                            modifier = destinationModifier,
                        )
                    }

                    // Like Library, Settings keeps its list position while About, the policy or the
                    // licenses are open, so Back lands on the row that opened them.
                    VesqenDestination.SETTINGS -> destinationStateHolder.SaveableStateProvider(
                        key = VesqenDestination.SETTINGS.name,
                    ) {
                        SettingsScreen(
                            outputStatus = state.playback.usbOutputStatus,
                            outputModeSelectionEnabled = state.playback.canSetUsbOutputMode,
                            outputVerification = state.playback.outputVerification,
                            verificationRegistryState = verificationRegistryState,
                            verificationImportResult = verificationImportResult,
                            onOpenAudioOutput = onOpenAudioOutput,
                            onOpenPlaybackChain = onOpenChain,
                            onImportVerificationRegistry = onImportVerificationRegistry,
                            onOpenAbout = onOpenAbout,
                            onOpenPrivacyPolicy = onOpenPrivacyPolicy,
                            onOpenLicenses = onOpenLicenses,
                            appUpdater = appUpdater,
                            usageStatistics = usageStatistics,
                            onOpenUsageStatistics = onOpenUsageStatistics,
                            deviceReportAvailable = deviceReporter != null,
                            onOpenDeviceReport = onOpenDeviceReport,
                            versionName = versionName,
                            modifier = destinationModifier,
                            premiumAccess = premiumAccess,
                            onOpenPremium = onOpenPremium,
                            artistSplit = artistSplit,
                            onArtistSplitChange = onArtistSplitChange,
                            storageSource = state.library.sources.firstOrNull { it.kind == LibrarySourceKind.STORAGE },
                            storageScanning = state.library.scanProgress?.sourceId == LibrarySourceId.forScan(LibrarySourceId.STORAGE),
                            onRefreshLibrary = onRescan,
                        )
                    }

                    VesqenDestination.CHAIN -> ChainScreen(
                        snapshot = state.playback,
                        playbackTelemetry = playbackTelemetry,
                        preferencesRepository = chainPreferencesRepository,
                        diagnosticRecorder = diagnosticRecorder,
                        diagnosticExportFeedback = diagnosticExportFeedback,
                        onRequestDiagnosticExport = onRequestDiagnosticExport,
                        onClearDiagnosticExportFeedback = onClearDiagnosticExportFeedback,
                        onBack = if (chainOpenedInContext) onNavigateBack else null,
                        onBrowseLibrary = { onDestinationSelected(VesqenDestination.LIBRARY) },
                        modifier = destinationModifier,
                        onUseSystemOutput = { onSetUsbOutputMode(UsbOutputMode.SYSTEM) },
                    )

                    VesqenDestination.ABOUT -> AboutScreen(
                        versionName = versionName,
                        versionCode = versionCode,
                        onOpenPrivacyPolicy = onOpenPrivacyPolicy,
                        onBack = onNavigateBack,
                        modifier = destinationModifier,
                    )

                    VesqenDestination.PRIVACY_POLICY -> PrivacyPolicyScreen(
                        onBack = onNavigateBack,
                        modifier = destinationModifier,
                    )

                    VesqenDestination.LICENSES -> LicensesScreen(
                        onBack = onNavigateBack,
                        modifier = destinationModifier,
                    )

                    VesqenDestination.USAGE_STATISTICS -> usageStatistics?.let {
                        UsageStatisticsScreen(usageStatistics = it, onBack = onNavigateBack, modifier = destinationModifier)
                    }

                    VesqenDestination.DEVICE_REPORT -> deviceReporter?.let {
                        DeviceReportScreen(
                            deviceReporter = it,
                            uploadAvailable = reportUploadAvailable,
                            onBack = onNavigateBack,
                            modifier = destinationModifier,
                        )
                    }

                    VesqenDestination.AUDIO_OUTPUT -> AudioOutputScreen(
                        outputStatus = state.playback.usbOutputStatus,
                        onSetUsbOutputMode = onSetUsbOutputMode,
                        onBack = onNavigateBack,
                        modifier = destinationModifier,
                        outputModeSelectionEnabled = state.playback.canSetUsbOutputMode,
                        onExplainStrictUsbUnavailable = onExplainStrictUsbUnavailable,
                        onOpenPremium = onOpenPremium.takeIf { premiumAccess != null },
                    )

                    VesqenDestination.PREMIUM -> premiumAccess?.let {
                        PremiumScreen(
                            premiumAccess = it,
                            activationCodes = activationCodes,
                            onBack = onNavigateBack,
                            modifier = destinationModifier,
                        )
                    }
                }
            }
            // Settings and the pages opened from it are one destination here, so Settings stays
            // composed under them and Back reveals it instead of composing it again (#50).
            val inSettingsStack = destination == VesqenDestination.SETTINGS || settingsUnderneath
            val lastSettingsStackPage = remember { SettingsStackPage() }
            if (inSettingsStack) SideEffect { lastSettingsStackPage.destination = destination }
            val settingsStackPage = if (inSettingsStack) destination else lastSettingsStackPage.destination
            AnimatedContent(
                targetState = if (inSettingsStack) VesqenDestination.SETTINGS else destination,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    // The stack enters and leaves as the page it shows.
                    fun shown(state: VesqenDestination) =
                        if (state == VesqenDestination.SETTINGS) settingsStackPage else state
                    destinationTransform(
                        shown(initialState),
                        shown(targetState),
                        motionPolicy,
                        playerExpandContentMillis,
                        playerReturnContentMillis,
                    )
                },
                label = "vesqen-destination",
            ) { activeDestination ->
                if (activeDestination == VesqenDestination.SETTINGS) {
                    SettingsStack(
                        page = settingsStackPage,
                        motionPolicy = motionPolicy,
                        transform = { initial, target ->
                            destinationTransform(initial, target, motionPolicy, playerExpandContentMillis, playerReturnContentMillis)
                        },
                        content = destinationPage,
                    )
                } else {
                    destinationPage(activeDestination)
                }
            }
        }
        if (state.playback.hasActiveTrack && !destination.isSecondaryDetail) {
            // Mirror the full-player handoff: on close the mini-player waits until the outgoing
            // surface has meaningfully receded, avoiding the previous double-player ghost frame.
            AnimatedVisibility(
                visible = showMiniPlayer,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(
                        start = VesqenSpacing.md,
                        end = VesqenSpacing.md,
                        bottom = miniPlayerBottomPadding,
                    ),
                enter = if (motionPolicy.reduceMotion) {
                    fadeIn(animationSpec = tween(motionPolicy.stateChangeMillis))
                } else {
                    fadeIn(
                        animationSpec = tween(
                            durationMillis = playerReturnContentMillis,
                            delayMillis = motionPolicy.playerReturnRevealDelayMillis,
                            easing = FocusedPlayerEasing,
                        ),
                    ) + slideInVertically(
                        animationSpec = tween(
                            durationMillis = playerReturnContentMillis,
                            delayMillis = motionPolicy.playerReturnRevealDelayMillis,
                            easing = FocusedPlayerEasing,
                        ),
                        initialOffsetY = { height -> height / 2 },
                    ) + scaleIn(
                        initialScale = .96f,
                        animationSpec = tween(
                            durationMillis = playerReturnContentMillis,
                            delayMillis = motionPolicy.playerReturnRevealDelayMillis,
                            easing = FocusedPlayerEasing,
                        ),
                    )
                },
                exit = if (motionPolicy.reduceMotion) {
                    fadeOut(animationSpec = tween(motionPolicy.stateChangeMillis))
                } else {
                    fadeOut(
                        animationSpec = tween(
                            durationMillis = motionPolicy.stateChangeMillis,
                            easing = FocusedPlayerEasing,
                        ),
                    ) + slideOutVertically(
                        animationSpec = tween(
                            durationMillis = motionPolicy.stateChangeMillis,
                            easing = FocusedPlayerEasing,
                        ),
                        targetOffsetY = { height -> height / 2 },
                    ) + scaleOut(
                        targetScale = .96f,
                        animationSpec = tween(
                            durationMillis = motionPolicy.stateChangeMillis,
                            easing = FocusedPlayerEasing,
                        ),
                    )
                },
                label = "vesqen.mini-player-visibility",
            ) {
                MiniPlayer(
                    snapshot = state.playback,
                    currentTrack = artworkTrack,
                    onOpenNow = { onDestinationSelected(VesqenDestination.NOW) },
                    onPrevious = onPrevious,
                    onPlayPause = onPlayPause,
                    onNext = onNext,
                )
            }
        }
        // Just above the mini player while it shows, so a notice never takes its controls (#191 C1),
        // and in its place once Clear queue has removed it: the queue it played is the one Undo puts
        // back. Now with a track shows no lyrics snackbar (see VesqenAppContent).
        SnackbarHost(
            hostState = noticeHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(
                    start = VesqenSpacing.md,
                    end = VesqenSpacing.md,
                    bottom = miniPlayerBottomPadding + miniPlayerContentClearance,
                ),
        ) { data ->
            // Only the cleared-queue notice has an action, Undo.
            if (data.visuals.actionLabel != null) {
                QueueClearedSnackbar(data)
            } else {
                Snackbar(modifier = Modifier.widthIn(max = 420.dp).testTag("vesqen.lyrics-notice")) {
                    Text(data.visuals.message)
                }
            }
        }
        // Spoken by a screen reader and drawn nowhere, so it covers no control on Now. Each import
        // gets a node of its own, so a second one within the few seconds is announced too.
        lyricsHooks.importedAnnouncement?.let { importId ->
            val message = stringResource(R.string.lyrics_imported)
            key(importId) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .size(1.dp)
                        .semantics {
                            contentDescription = message
                            liveRegion = LiveRegionMode.Polite
                        }
                        .testTag("vesqen.lyrics-imported-announcement"),
                )
            }
        }
    }
}

/** The lyrics state and actions Now and the Library share (#169). */
private class LyricsHooks(
    val state: NowLyricsState,
    val load: suspend (AudioTrack) -> TrackLyrics,
    val onToggle: () -> Unit,
    val onImport: (AudioTrack) -> Unit,
    val onRemove: (Long) -> Unit,
    /** The notice ID of an import on Now that succeeded, for a few seconds and one polite announcement. */
    val importedAnnouncement: Long?,
)

private const val LYRICS_IMPORTED_ANNOUNCEMENT_MILLIS = 4_000L

private fun lyricsImportMessage(result: LyricsImportResult): Int = when (result) {
    LyricsImportResult.IMPORTED -> R.string.lyrics_imported
    LyricsImportResult.UNREADABLE -> R.string.lyrics_import_unreadable
    LyricsImportResult.NO_LYRICS -> R.string.lyrics_import_no_lyrics
    LyricsImportResult.TOO_LARGE -> R.string.lyrics_import_too_large
    LyricsImportResult.TRACK_CHANGED, LyricsImportResult.FAILED -> R.string.lyrics_import_failed
}

private fun PlaybackSnapshot.toArtworkTrackOrNull(): AudioTrack? {
    val sourceUri = mediaUri.takeIf(String::isNotBlank) ?: return null
    return AudioTrack(
        id = trackId ?: return null,
        contentUri = sourceUri,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        albumArtworkUri = albumArtworkUri,
        artworkRevision = artworkRevision,
    )
}

@Composable
private fun PhoneOrientationPolicy(
    hasFocusedPlayer: Boolean,
    playerOverride: PlayerOrientationOverride,
    enabled: Boolean,
) {
    val configuration = LocalConfiguration.current
    val activity = LocalContext.current.findActivity()
    val isPhone = configuration.smallestScreenWidthDp < 600
    val originalOrientation = remember(activity) {
        activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    LaunchedEffect(activity, enabled, isPhone, hasFocusedPlayer, playerOverride) {
        if (activity != null && enabled && isPhone) {
            activity.requestedOrientation = requestedPhoneOrientation(
                hasFocusedPlayer = hasFocusedPlayer,
                playerOverride = playerOverride,
            )
        }
    }
    DisposableEffect(activity, enabled, isPhone) {
        onDispose {
            if (activity != null && enabled && isPhone) {
                activity.requestedOrientation = originalOrientation
            }
        }
    }
}

/**
 * The app's own notification page (#416 P-4) instead of its details page, where the notification
 * row had to be found. A system without that page gets the details page as before.
 */
private fun openNotificationSettings(context: Context) {
    val notifications = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    try {
        context.startActivity(notifications)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
