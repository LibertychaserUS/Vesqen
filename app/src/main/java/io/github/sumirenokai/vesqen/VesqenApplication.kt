package io.github.sumirenokai.vesqen

import android.app.Activity
import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.Bundle
import io.github.sumirenokai.vesqen.diagnostics.AndroidDiagnosticRecordingStore
import io.github.sumirenokai.vesqen.diagnostics.DiagnosticRecorder
import io.github.sumirenokai.vesqen.library.AndroidLibraryRebuildNotice
import io.github.sumirenokai.vesqen.library.LibraryCatalogStore
import io.github.sumirenokai.vesqen.library.StorageScan
import io.github.sumirenokai.vesqen.library.TrackMergeFollowers
import io.github.sumirenokai.vesqen.library.createStorageScan
import io.github.sumirenokai.vesqen.lyrics.LocalLyricsResolver
import io.github.sumirenokai.vesqen.lyrics.mediaStoreCoveringDocumentUri
import io.github.sumirenokai.vesqen.lyrics.LyricsStore
import io.github.sumirenokai.vesqen.playback.DirectUsbReadingsSource
import io.github.sumirenokai.vesqen.playback.DirectUsbVolumeControl
import io.github.sumirenokai.vesqen.playback.DsdConversionSettings
import io.github.sumirenokai.vesqen.playback.PreferencesDirectUsbVolumeMemory
import io.github.sumirenokai.vesqen.playback.ScreenOffKeepAliveSettings
import io.github.sumirenokai.vesqen.playback.PlaybackHistoryRecorder
import io.github.sumirenokai.vesqen.playback.PlaybackInterruptions
import io.github.sumirenokai.vesqen.playback.PlaybackStateStore
import io.github.sumirenokai.vesqen.playback.PlaybackTrackMerges
import io.github.sumirenokai.vesqen.playback.PreferencesTakeoverMarkerStore
import io.github.sumirenokai.vesqen.playback.UnplayableTrackSettings
import io.github.sumirenokai.vesqen.playback.UsbOutputPhase
import io.github.sumirenokai.vesqen.playback.UsbOutputStateRepository
import io.github.sumirenokai.vesqen.premium.ActivationCodes
import io.github.sumirenokai.vesqen.premium.ActivationState
import io.github.sumirenokai.vesqen.premium.AndroidPremiumStore
import io.github.sumirenokai.vesqen.premium.createActivationCodes
import io.github.sumirenokai.vesqen.premium.PremiumAccess
import io.github.sumirenokai.vesqen.support.AndroidSupportPromptStore
import io.github.sumirenokai.vesqen.support.SupportPrompt
import io.github.sumirenokai.vesqen.support.SupportPromptRuntime
import io.github.sumirenokai.vesqen.support.supportDevelopmentUrl
import io.github.sumirenokai.vesqen.telemetry.AndroidPlaybackTelemetry
import io.github.sumirenokai.vesqen.telemetry.PlaybackTelemetry
import io.github.sumirenokai.vesqen.ui.UnmatchedRecordPrompt
import io.github.sumirenokai.vesqen.verification.AndroidOutputVerificationRepository
import io.github.sumirenokai.vesqen.verification.OutputVerificationRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class VesqenApplication : Application() {
    private val applicationJob = SupervisorJob()
    private val applicationScope = CoroutineScope(applicationJob + Dispatchers.Default)

    /** Null in the Play build, which Google Play updates. Typed by the flavor's factory: GitHubUpdateRuntime in the GitHub build. */
    internal val updateRuntime by lazy {
        io.github.sumirenokai.vesqen.updates.createUpdateRuntime(this, applicationScope)
    }
    val appUpdater: io.github.sumirenokai.vesqen.updates.AppUpdater? get() = updateRuntime?.updater

    /** #96: one switch reader shared by usage pings and report uploads, so one reading serves both. */
    internal val serviceSwitch by lazy {
        io.github.sumirenokai.vesqen.service.ServiceSwitchGate(
            io.github.sumirenokai.vesqen.service.HttpsServiceSwitchSource(BuildConfig.SERVICE_SWITCH_URL),
            io.github.sumirenokai.vesqen.service.AndroidServiceSwitchStore(this),
            BuildConfig.VERSION_CODE.toLong(),
        )
    }
    val serviceStatus: kotlinx.coroutines.flow.StateFlow<io.github.sumirenokai.vesqen.service.KnownServiceStatus>
        get() = serviceSwitch.known

    private val usageRuntime by lazy {
        io.github.sumirenokai.vesqen.usage.AndroidUsageRuntime(
            this, applicationScope, { manifest -> updateRuntime?.acceptUsageResponse(manifest) },
            { updateRuntime?.checkWithoutUsageResponse() }, serviceSwitch,
        )
    }
    val usageStatistics: io.github.sumirenokai.vesqen.usage.UsageStatistics get() = usageRuntime.statistics

    internal val directUsbMarkers by lazy { PreferencesTakeoverMarkerStore(this) }
    val usbOutputStateRepository = UsbOutputStateRepository()

    /** The playback service's own USB output, for Chain; empty while it is not running. */
    val directUsbReadings = DirectUsbReadingsSource()

    /** The DAC's hardware volume while the own USB output holds it, for the volume bar and the volume keys. */
    val directUsbVolume = DirectUsbVolumeControl()
    internal val directUsbVolumeMemory by lazy { PreferencesDirectUsbVolumeMemory(this) }
    internal val screenOffKeepAlive by lazy { ScreenOffKeepAliveSettings(this) }

    /** #344: the auto-skip switch, and what last interrupted playback (service writes, app explains). */
    internal val unplayableTracks by lazy { UnplayableTrackSettings(this) }
    internal val dsdConversion by lazy { DsdConversionSettings(this) }
    internal val playbackInterruptions = PlaybackInterruptions()

    /** #119: the trial and paid-feature state; the betas build it with enforcement off. */
    val premiumAccess: PremiumAccess by lazy {
        PremiumAccess(
            AndroidPremiumStore(this),
            enforced = BuildConfig.PREMIUM_ENFORCED,
            isUnlocked = { activationCodes?.state?.value is ActivationState.Active },
        )
    }

    /** #120: website activation codes; null in the Play build and in builds that do not charge yet. */
    val activationCodes: ActivationCodes? by lazy {
        createActivationCodes(this, onChanged = { premiumAccess.refresh() })
    }

    internal val deviceReportRuntime by lazy {
        io.github.sumirenokai.vesqen.reports.AndroidDeviceReportRuntime(
            this, applicationScope, usbOutputStateRepository, { playbackTelemetry },
            uploader = io.github.sumirenokai.vesqen.reports.HttpsDeviceReportUploader(BuildConfig.USAGE_ENDPOINT, {
                serviceSwitch.check(io.github.sumirenokai.vesqen.service.ReportService.REPORT_UPLOADS)
            }),
        )
    }
    val deviceReporter: io.github.sumirenokai.vesqen.reports.DeviceReporter
        get() = deviceReportRuntime.reporter

    /** #113: asks once after a crash or ANR; sending still goes through [deviceReporter]. */
    val crashPrompt: io.github.sumirenokai.vesqen.reports.CrashPrompt
        get() = deviceReportRuntime.crashes

    /**
     * #165: the only helper for the library database. The catalogs, listening history and the
     * support question's play count share it, so each sees the others' writes; it stays open for
     * the life of the process, and nothing else may construct or close one.
     */
    /** #249: the GitHub build's whole-storage scan, shared by every catalog; null in the Play build. */
    internal val storageScan: StorageScan? by lazy { createStorageScan(this) }

    internal val libraryCatalogStore by lazy {
        // The saved queue names its songs by catalog ID, and a rebuilt catalog gives those IDs to
        // other songs (#165). The service and the Library drop what they hold when it is rebuilt.
        LibraryCatalogStore(
            this,
            beforeRebuild = {
                PlaybackStateStore(this).clear(durable = true)
                // Imported lyrics are bound to the old IDs too (#169, owner decision 7).
                lyricsStore.clearAll()
                // So are the records "Later" was pressed for, and the new catalog gives their IDs out again (#191 D9).
                UnmatchedRecordPrompt(this).clear()
                // And this process's merges, which queues held from before them take (#191 A3).
                playbackTrackMerges.forgetMerges()
                libraryRebuildNotice.markDue()
            },
            mergeFollower = TrackMergeFollowers(lyricsStore, playbackTrackMerges),
        )
    }

    /** #191 D1, D7, D8: the catalog's merges reach the queue through the playback service. */
    internal val playbackTrackMerges by lazy { PlaybackTrackMerges(this) }

    /** #169: imported lyrics, kept with the other private data that is never backed up. */
    internal val lyricsStore by lazy { LyricsStore(File(noBackupFilesDir, "lyrics")) }

    internal val lyricsResolver by lazy {
        LocalLyricsResolver(contentResolver, lyricsStore) { mediaStoreCoveringDocumentUri(this, it) }
    }

    /** #165: says once that a corrupt catalog was rebuilt and what was lost with it. */
    internal val libraryRebuildNotice by lazy { AndroidLibraryRebuildNotice(this) }

    /** #151: the GitHub build's occasional support question; null in a build without a support link. */
    val supportPrompt: SupportPrompt? by lazy {
        if (supportDevelopmentUrl == null) return@lazy null
        SupportPromptRuntime(
            applicationScope,
            AndroidSupportPromptStore(this),
            installedAtEpochMs = { packageManager.getPackageInfo(packageName, 0).firstInstallTime },
            totalPlays = ::totalLibraryPlays,
        )
    }

    /**
     * A library that cannot be read counts no plays, so the support question waits for a later open.
     * A rebuild started by another caller closes the shared database under this read, which then
     * fails with IllegalStateException; that is the rebuild too (#191 D6). Any other is thrown.
     */
    private fun totalLibraryPlays(): Long {
        val rebuildsBefore = libraryCatalogStore.rebuilds.value
        return try {
            libraryCatalogStore.totalPlayCount()
        } catch (_: SQLiteException) {
            0
        } catch (failure: IllegalStateException) {
            if (libraryCatalogStore.rebuilds.value == rebuildsBefore) throw failure
            0
        }
    }

    val outputVerificationRepository: OutputVerificationRepository by lazy {
        AndroidOutputVerificationRepository(this)
    }

    internal val telemetryRuntime: AndroidPlaybackTelemetry by lazy {
        AndroidPlaybackTelemetry(
            this,
            usbOutputStateRepository,
            outputVerificationLookup = outputVerificationRepository::match,
            directUsbReadings = directUsbReadings::read,
        )
    }

    val playbackTelemetry: PlaybackTelemetry
        get() = telemetryRuntime

    internal val playbackHistoryRecorder: PlaybackHistoryRecorder by lazy {
        PlaybackHistoryRecorder(libraryCatalogStore, applicationScope)
    }

    private val developerDiagnosticRecorder: DiagnosticRecorder? by lazy {
        if (BuildConfig.DEVELOPER_DIAGNOSTICS_ENABLED) {
            DiagnosticRecorder(
                playbackTelemetry = playbackTelemetry,
                scope = applicationScope,
                store = AndroidDiagnosticRecordingStore(this),
            ).also(DiagnosticRecorder::restore)
        } else {
            null
        }
    }

    internal val diagnosticRecorder: DiagnosticRecorder
        get() = checkNotNull(developerDiagnosticRecorder) {
            "Developer diagnostics are unavailable in this build"
        }

    internal val diagnosticRecorderOrNull: DiagnosticRecorder?
        get() = developerDiagnosticRecorder

    /** Both builds: the daily usage ping first, then the GitHub build's update check, which its reply may answer. */
    private val foreground = ForegroundTrigger(applicationScope, usage = { usageRuntime.onForeground() }, updates = { updateRuntime })

    /** A main activity window is started. Main thread. */
    internal val mainActivityVisible: Boolean get() = foreground.visible
    private val foregroundHook = object : ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            if (activity is MainActivity) foreground.activityStarted()
        }
        override fun onActivityStopped(activity: Activity) {
            if (activity is MainActivity) foreground.activityStopped()
        }
        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // #113: before content providers and onCreate run, so a crash in either is recorded too.
        // The directory is resolved only when a crash happens.
        io.github.sumirenokai.vesqen.reports.CrashRecordingHandler.install(
            directory = { io.github.sumirenokai.vesqen.reports.crashDirectory(this) },
            appVersion = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
        )
    }

    override fun onCreate() {
        super.onCreate()
        io.github.sumirenokai.vesqen.playback.UsbAttachActivity.syncEnabled(this)
        deviceReportRuntime
        developerDiagnosticRecorder
        // The updater restores an interrupted installation; usage starts recording USB connections.
        updateRuntime
        usageRuntime
        startTrialOnActiveStrictOutput()
        registerActivityLifecycleCallbacks(foregroundHook)
        applicationScope.launch { outputVerificationRepository.load() }
    }

    private fun startTrialOnActiveStrictOutput() {
        // Either strict output path can start the trial once it plays (#119).
        usbOutputStateRepository.addListener { status ->
            if (status.phase == UsbOutputPhase.ACTIVE) premiumAccess.onStrictOutputActive()
        }
    }

    override fun onTerminate() {
        applicationScope.cancel()
        super.onTerminate()
    }
}
