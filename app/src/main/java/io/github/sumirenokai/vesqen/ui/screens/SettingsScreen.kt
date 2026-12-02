package io.github.sumirenokai.vesqen.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sumirenokai.vesqen.R
import io.github.sumirenokai.vesqen.library.LibrarySource
import io.github.sumirenokai.vesqen.ui.LocalStorageScan
import io.github.sumirenokai.vesqen.ui.LocalUnplayableTrackSettings
import io.github.sumirenokai.vesqen.library.ArtistSplitSettings
import io.github.sumirenokai.vesqen.playback.DSD_SOURCE_CODE
import io.github.sumirenokai.vesqen.playback.NO_BIT_PERFECT_MIXER_CODE
import io.github.sumirenokai.vesqen.playback.UsbOutputFailure
import io.github.sumirenokai.vesqen.playback.UsbOutputMode
import io.github.sumirenokai.vesqen.playback.UsbOutputPhase
import io.github.sumirenokai.vesqen.playback.UsbOutputStatus
import io.github.sumirenokai.vesqen.premium.PremiumAccess
import io.github.sumirenokai.vesqen.service.ServiceState
import io.github.sumirenokai.vesqen.ui.StorageScanDialogs
import io.github.sumirenokai.vesqen.ui.components.PaperCard
import io.github.sumirenokai.vesqen.ui.components.PaperDivider
import io.github.sumirenokai.vesqen.ui.rememberStorageScanFlow
import io.github.sumirenokai.vesqen.ui.theme.VesqenSpacing
import io.github.sumirenokai.vesqen.ui.theme.TopLevelTitleAutoSize
import io.github.sumirenokai.vesqen.ui.theme.pageTitle
import io.github.sumirenokai.vesqen.updates.AppUpdater
import io.github.sumirenokai.vesqen.usage.UsageStatistics
import io.github.sumirenokai.vesqen.verification.OutputVerificationImportFailure
import io.github.sumirenokai.vesqen.verification.OutputVerificationImportResult
import io.github.sumirenokai.vesqen.verification.OutputVerificationMatch
import io.github.sumirenokai.vesqen.verification.OutputVerificationRegistryState

/**
 * B · Paper & Sound settings (#35): sans group titles over paper-raised cards with hairline rows,
 * without slogans, per-group subtitles or icon tiles. The group order follows PRD F14; Library (#168)
 * follows Audio proof.
 */
@Composable
fun SettingsScreen(
    outputStatus: UsbOutputStatus,
    onOpenPlaybackChain: () -> Unit,
    onImportVerificationRegistry: () -> Unit,
    onOpenAbout: () -> Unit,
    versionName: String,
    modifier: Modifier = Modifier,
    onOpenPrivacyPolicy: () -> Unit = {},
    onOpenLicenses: () -> Unit = {},
    appUpdater: AppUpdater? = null,
    usageStatistics: UsageStatistics? = null,
    onOpenUsageStatistics: () -> Unit = {},
    deviceReportAvailable: Boolean = false,
    onOpenDeviceReport: () -> Unit = {},
    outputModeSelectionEnabled: Boolean = true,
    outputVerification: OutputVerificationMatch? = null,
    verificationRegistryState: OutputVerificationRegistryState = OutputVerificationRegistryState.Empty,
    verificationImportResult: OutputVerificationImportResult? = null,
    onOpenAudioOutput: () -> Unit = {},
    premiumAccess: PremiumAccess? = null,
    onOpenPremium: () -> Unit = {},
    artistSplit: ArtistSplitSettings = ArtistSplitSettings(),
    onArtistSplitChange: (ArtistSplitSettings) -> Unit = {},
    /** #249: the whole-storage scan's source, while one exists, and whether it is being read now. */
    storageSource: LibrarySource? = null,
    storageScanning: Boolean = false,
    onRefreshLibrary: () -> Unit = {},
    onRemoveStorageSource: () -> Unit = {},
) {
    var editingArtistListName by rememberSaveable { mutableStateOf<String?>(null) }
    val storageScan = LocalStorageScan.current?.let { rememberStorageScanFlow(it, onRefreshLibrary) }
    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .testTag("vesqen.settings"),
            contentPadding = PaddingValues(bottom = VesqenSpacing.xl),
        ) {
            item { SettingsTitle() }
            item {
                // #249: the output settings live on Audio output; Settings keeps the way in.
                SettingsGroup(
                    title = stringResource(R.string.settings_playback_output),
                    modifier = Modifier.testTag("vesqen.settings.section.playback-output"),
                ) {
                    SettingsAudioOutputRow(outputStatus, outputModeSelectionEnabled, onOpenAudioOutput)
                    if (premiumAccess != null) {
                        PaperDivider()
                        SettingsPremiumRow(premiumAccess, onOpenPremium)
                    }
                    SettingsSkipUnplayableRow()
                }
            }
            item {
                SettingsGroup(
                    title = stringResource(R.string.settings_audio_proof),
                    modifier = Modifier.testTag("vesqen.settings.section.audio-proof"),
                ) {
                    SettingsRow(
                        title = stringResource(R.string.settings_playback_chain),
                        description = stringResource(R.string.settings_playback_chain_body),
                        onClick = onOpenPlaybackChain,
                        modifier = Modifier.testTag("vesqen.settings.playback-chain"),
                    )
                }
            }
            item {
                SettingsLibraryGroup(
                    artistSplit = artistSplit,
                    onArtistSplitChange = onArtistSplitChange,
                    onEditList = { editingArtistListName = it.name },
                    storageScan = storageScan,
                    storageSource = storageSource,
                    storageScanning = storageScanning,
                )
            }
            item { SettingsPrivacyGroup(usageStatistics, onOpenUsageStatistics, deviceReportAvailable, onOpenDeviceReport) }
            if (appUpdater != null) item { SettingsUpdatesGroup(appUpdater) }
            item {
                SettingsGroup(
                    title = stringResource(R.string.settings_application),
                    modifier = Modifier.testTag("vesqen.settings.section.application"),
                ) {
                    SettingsRow(
                        title = stringResource(R.string.settings_about_vesqen),
                        value = versionName,
                        onClick = onOpenAbout,
                        modifier = Modifier.testTag("vesqen.settings.about"),
                    )
                    PaperDivider()
                    SettingsRow(
                        title = stringResource(R.string.privacy_policy_title),
                        onClick = onOpenPrivacyPolicy,
                        modifier = Modifier.testTag("vesqen.settings.privacy-policy"),
                    )
                    PaperDivider()
                    SettingsRow(
                        title = stringResource(R.string.licenses_title),
                        onClick = onOpenLicenses,
                        modifier = Modifier.testTag("vesqen.settings.licenses"),
                    )
                }
            }
            item {
                // #35: verification records are a maintainer tool, so they leave the main groups.
                SettingsGroup(
                    title = stringResource(R.string.settings_advanced),
                    modifier = Modifier.testTag("vesqen.settings.section.advanced"),
                ) {
                    SettingsRow(
                        title = stringResource(R.string.settings_verification_registry),
                        description = verificationRegistryBody(
                            outputVerification = outputVerification,
                            registryState = verificationRegistryState,
                            importResult = verificationImportResult,
                        ),
                        onClick = onImportVerificationRegistry,
                        modifier = Modifier.testTag("vesqen.settings.verification-registry"),
                    )
                }
            }
            item {
                Text(
                    text = stringResource(R.string.settings_footer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = VesqenSpacing.lg, vertical = VesqenSpacing.lg)
                        .testTag("vesqen.settings.footer"),
                )
            }
        }
    }
    storageScan?.let { StorageScanDialogs(it, onRemoveStorageSource) }
    editingArtistListName?.let { name ->
        ArtistSplitListDialog(
            list = ArtistSplitList.valueOf(name),
            artistSplit = artistSplit,
            onArtistSplitChange = onArtistSplitChange,
            onDismiss = { editingArtistListName = null },
        )
    }
}

@Composable
private fun verificationRegistryBody(
    outputVerification: OutputVerificationMatch?,
    registryState: OutputVerificationRegistryState,
    importResult: OutputVerificationImportResult?,
): String {
    if (outputVerification != null) {
        return stringResource(
            R.string.settings_verification_active,
            outputVerification.record.recordId,
        )
    }
    return when (importResult) {
        is OutputVerificationImportResult.Success -> stringResource(
            R.string.settings_verification_imported,
            importResult.recordCount,
            importResult.applicableInstallRecordCount,
        )
        is OutputVerificationImportResult.Failure -> stringResource(
            R.string.settings_verification_import_failed,
            verificationFailureLabel(importResult.reason),
        )
        null -> when (registryState) {
            OutputVerificationRegistryState.Loading -> stringResource(R.string.settings_verification_loading)
            OutputVerificationRegistryState.Empty -> stringResource(R.string.settings_verification_empty)
            is OutputVerificationRegistryState.Ready -> stringResource(
                R.string.settings_verification_loaded,
                registryState.records.size,
                registryState.applicableInstallRecordCount,
            )
            is OutputVerificationRegistryState.Invalid -> stringResource(
                R.string.settings_verification_invalid,
                verificationFailureLabel(registryState.reason),
            )
        }
    }
}

@Composable
private fun verificationFailureLabel(failure: OutputVerificationImportFailure): String = stringResource(
    when (failure) {
        OutputVerificationImportFailure.INPUT_TOO_LARGE -> R.string.verification_failure_too_large
        OutputVerificationImportFailure.MALFORMED_DOCUMENT -> R.string.verification_failure_malformed
        OutputVerificationImportFailure.UNSUPPORTED_SCHEMA -> R.string.verification_failure_schema
        OutputVerificationImportFailure.UNSUPPORTED_SIGNATURE_ALGORITHM ->
            R.string.verification_failure_algorithm
        OutputVerificationImportFailure.UNKNOWN_SIGNING_KEY -> R.string.verification_failure_unknown_issuer
        OutputVerificationImportFailure.SIGNATURE_MISMATCH -> R.string.verification_failure_signature
        OutputVerificationImportFailure.NO_TRUSTED_ISSUER -> R.string.verification_failure_issuer_unavailable
        OutputVerificationImportFailure.IO_ERROR -> R.string.verification_failure_io
    },
)


@Composable
internal fun UsbOutputStatus.systemOutputHoldMessage(): String {
    if (phase == UsbOutputPhase.FAILED) return strictUsbFailureReason(this)
    return directUsbStateSpec(this)?.let { stringResource(it.id, *it.args.toTypedArray()) }
        ?: stringResource(R.string.usb_output_returning)
}

@Composable
internal fun strictUsbOutputBody(status: UsbOutputStatus): String {
    if (status.systemOutputBlocked) return status.systemOutputHoldMessage()
    status.playbackQualityDescription()?.let { return it }
    directUsbStateSpec(status)?.let { return stringResource(it.id, *it.args.toTypedArray()) }
    if (status.decisionCode == "direct_usb.interrupted") return stringResource(R.string.usb_output_interrupted)
    if (status.decisionCode == "direct_usb.recovering") return stringResource(R.string.usb_recovery_in_progress)
    if (status.mode != UsbOutputMode.STRICT_BIT_PERFECT) {
        status.strictUnavailablePlatform?.let { support ->
            return stringResource(
                R.string.settings_strict_usb_platform_unavailable,
                support.androidRelease,
                support.apiLevel,
            )
        }
        return stringResource(
            if (status.directUsbAvailable) R.string.settings_strict_usb_output_body_direct else R.string.settings_strict_usb_output_body,
        )
    }
    val device = status.deviceName ?: stringResource(R.string.settings_usb_device_unknown)
    return when (status.phase) {
        // Strict is chosen but nothing has played yet: say what happens next, not the option again.
        UsbOutputPhase.SYSTEM -> stringResource(R.string.settings_strict_usb_waiting)
        UsbOutputPhase.AVAILABLE -> stringResource(R.string.settings_strict_usb_available, device)
        UsbOutputPhase.APPLYING -> stringResource(R.string.settings_strict_usb_applying, device)
        UsbOutputPhase.ACTIVE -> if (status.usesDirectUsb) {
            val fixed = LocalDirectUsbVolume.current?.fixedOutput?.collectAsStateWithLifecycle()?.value == true
            stringResource(
                if (fixed) R.string.settings_strict_usb_active_direct_fixed else R.string.settings_strict_usb_active_direct,
                device,
                directUsbWireFormat(status) ?: stringResource(R.string.settings_format_unknown),
            )
        } else {
            stringResource(
                R.string.settings_strict_usb_active,
                device,
                status.sinkFormat?.displayName ?: stringResource(R.string.settings_format_unknown),
            )
        }
        UsbOutputPhase.FAILED -> stringResource(R.string.settings_strict_usb_failed, strictUsbFailureReason(status))
    }
}

@Composable
internal fun UsbOutputStatus.playbackQualityDescription(): String? {
    val quality = playbackQuality ?: return null
    if (quality == io.github.sumirenokai.vesqen.playback.StrictUsbQuality.LOSSY_SOURCE && !usesDirectUsb) {
        // The official path still uses Media3's DefaultAudioSink, including its brief fade-in.
        return stringResource(R.string.compression_lossy) + " · " + stringResource(R.string.chain_segment_unchanged_lossy)
    }
    return stringResource(quality.labelResource)
}

internal val io.github.sumirenokai.vesqen.playback.StrictUsbQuality.labelResource: Int
    get() = when (this) {
        io.github.sumirenokai.vesqen.playback.StrictUsbQuality.LOSSY_SOURCE -> R.string.usb_quality_lossy
        io.github.sumirenokai.vesqen.playback.StrictUsbQuality.DSD_CONVERTED -> R.string.usb_quality_dsd
        io.github.sumirenokai.vesqen.playback.StrictUsbQuality.TRIAL_SYSTEM -> R.string.usb_quality_trial
    }

/** [decisionCode] tells "this phone offers no bit-perfect path" from "the DAC lacks this format". */
@Composable
internal fun strictUsbFailureLabel(failure: UsbOutputFailure, decisionCode: String? = null): String = stringResource(
    when (failure) {
        UsbOutputFailure.UNSUPPORTED_ANDROID_VERSION -> R.string.usb_failure_android_version
        UsbOutputFailure.USB_HOST_UNAVAILABLE -> R.string.usb_failure_host_unavailable
        UsbOutputFailure.MODIFY_AUDIO_SETTINGS_DENIED -> R.string.usb_failure_permission
        UsbOutputFailure.NO_USB_AUDIO_DEVICE -> R.string.usb_failure_no_device
        UsbOutputFailure.SOURCE_FORMAT_UNKNOWN -> R.string.usb_failure_source_unknown
        UsbOutputFailure.SOURCE_FORMAT_UNSUPPORTED ->
            if (decisionCode == DSD_SOURCE_CODE) R.string.usb_failure_dsd else R.string.usb_failure_source_unsupported
        UsbOutputFailure.MIXER_QUERY_FAILED -> R.string.usb_failure_query
        UsbOutputFailure.NO_MATCHING_MIXER_ATTRIBUTE ->
            if (decisionCode == NO_BIT_PERFECT_MIXER_CODE) R.string.usb_failure_no_bit_perfect else R.string.usb_failure_no_profile
        UsbOutputFailure.MIXER_REQUEST_REJECTED -> R.string.usb_failure_request
        UsbOutputFailure.MIXER_READBACK_MISMATCH -> R.string.usb_failure_readback
        UsbOutputFailure.MIXER_CLEAR_FAILED -> R.string.usb_failure_clear
        UsbOutputFailure.AUDIO_TRACK_FORMAT_MISMATCH -> R.string.usb_failure_track_format
        UsbOutputFailure.PREFERRED_DEVICE_REJECTED -> R.string.usb_failure_preferred_device
        UsbOutputFailure.ROUTE_UNAVAILABLE -> R.string.usb_failure_route_unavailable
        UsbOutputFailure.ROUTE_MISMATCH -> R.string.usb_failure_route
        UsbOutputFailure.DEVICE_DISCONNECTED -> R.string.usb_failure_disconnected
        UsbOutputFailure.PROCESSING_NOT_NEUTRAL -> R.string.usb_failure_processing
        UsbOutputFailure.SERVICE_STOPPED -> R.string.usb_failure_service_stopped
        UsbOutputFailure.PLATFORM_ERROR -> R.string.usb_failure_platform
        UsbOutputFailure.TRIAL_ENDED -> R.string.usb_failure_trial_ended
    },
)


/**
 * The way into Audio output (#249). It names the chosen mode and, before the controls are ready or
 * after strict output stopped, says so in words, so a stop is still visible from Settings.
 */
@Composable
private fun SettingsAudioOutputRow(outputStatus: UsbOutputStatus, controlsReady: Boolean, onOpen: () -> Unit) {
    val strict = outputStatus.mode == UsbOutputMode.STRICT_BIT_PERFECT
    val stopped = outputStatus.phase == UsbOutputPhase.FAILED
    SettingsRow(
        title = stringResource(R.string.settings_audio_output),
        description = when {
            !controlsReady -> stringResource(R.string.playback_controls_connecting)
            outputStatus.systemOutputBlocked -> outputStatus.systemOutputHoldMessage()
            stopped -> stringResource(R.string.chain_strict_failed_title)
            else -> null
        },
        descriptionColor = if (controlsReady && stopped) MaterialTheme.colorScheme.error else Color.Unspecified,
        value = if (controlsReady) {
            stringResource(if (strict) R.string.settings_strict_usb_output else R.string.settings_system_output)
        } else {
            null
        },
        onClick = onOpen,
        modifier = Modifier.testTag("vesqen.settings.audio-output"),
    )
}

/** #119: strict USB output is the paid feature today, so its status sits next to the way into Audio output. */
@Composable
private fun SettingsPremiumRow(premiumAccess: PremiumAccess, onOpenPremium: () -> Unit) {
    LaunchedEffect(premiumAccess) { premiumAccess.refresh() }
    val state by premiumAccess.state.collectAsStateWithLifecycle()
    SettingsRow(
        title = stringResource(R.string.settings_premium),
        value = premiumSettingsValue(state),
        onClick = onOpenPremium,
        modifier = Modifier.testTag("vesqen.settings.premium"),
    )
}

/**
 * Usage statistics appear only when this build has a server to send them to; the device report
 * works without one (share and email).
 */
@Composable
private fun SettingsPrivacyGroup(
    usageStatistics: UsageStatistics?,
    onOpenUsageStatistics: () -> Unit,
    deviceReportAvailable: Boolean,
    onOpenDeviceReport: () -> Unit,
) {
    // #96: a retired service leaves Settings; a paused one says so instead of On or Off.
    val usage = usageStatistics?.snapshot?.collectAsStateWithLifecycle()?.value
        ?.takeIf { it.endpointConfigured && it.service != ServiceState.RETIRED }
    if (usage == null && !deviceReportAvailable) return
    SettingsGroup(
        title = stringResource(R.string.settings_privacy_data),
        modifier = Modifier.testTag("vesqen.settings.section.privacy-data"),
    ) {
        if (usage != null) {
            SettingsRow(
                title = stringResource(R.string.settings_usage_statistics),
                value = stringResource(
                    when {
                        usage.service == ServiceState.PAUSED -> R.string.settings_usage_paused
                        usage.enabled -> R.string.settings_usage_on
                        else -> R.string.settings_usage_off
                    },
                ),
                onClick = onOpenUsageStatistics,
                modifier = Modifier.testTag("vesqen.settings.usage-statistics"),
            )
        }
        if (usage != null && deviceReportAvailable) PaperDivider()
        if (deviceReportAvailable) {
            SettingsRow(
                title = stringResource(R.string.settings_device_report),
                onClick = onOpenDeviceReport,
                modifier = Modifier.testTag("vesqen.settings.device-report"),
            )
        }
    }
}

@Composable
private fun SettingsTitle() {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Same title band as Library: 32 sp serif, smaller where it would crowd the width.
        val compact = maxWidth < 360.dp || LocalDensity.current.fontScale > 1.3f
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = VesqenSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.destination_settings),
                style = (if (compact) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.displayMedium).pageTitle(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = TopLevelTitleAutoSize.takeUnless { compact },
                modifier = Modifier
                    .semantics { heading() }
                    .testTag("vesqen.settings.title"),
            )
        }
    }
}

/**
 * Header for pages opened from Settings: back arrow and a page title. [titleStyle] and
 * [titleMaxLines] change the title only; the privacy policy keeps its larger title, which it never
 * cut short, in the same place as every other page (#416 L-13).
 */
@Composable
internal fun SettingsDetailHeader(
    title: String,
    backTag: String,
    onBack: () -> Unit,
    titleStyle: TextStyle = MaterialTheme.typography.headlineSmall.pageTitle(),
    titleMaxLines: Int = 2,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(start = VesqenSpacing.xxs, end = VesqenSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp).testTag(backTag)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
        }
        Spacer(Modifier.width(VesqenSpacing.xs))
        Text(
            text = title,
            style = titleStyle,
            maxLines = titleMaxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
    }
}

/** A serif group title over one paper-raised card; [footer] sits under the card. */
@Composable
internal fun SettingsGroup(
    title: String,
    modifier: Modifier = Modifier,
    footer: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = VesqenSpacing.lg, end = VesqenSpacing.lg, top = 28.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .padding(start = VesqenSpacing.xxs, bottom = 10.dp)
                .semantics { heading() },
        )
        PaperCard(content = content)
        footer()
    }
}

/** B list row: 56 dp, or 64 dp with a description; a value sits left of the chevron. */
@Composable
internal fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    value: String? = null,
    onClick: (() -> Unit)? = null,
    showChevron: Boolean = onClick != null,
    descriptionMaxLines: Int = Int.MAX_VALUE,
    descriptionColor: Color = Color.Unspecified,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            // One spoken unit for TalkBack, also while a busy row is not clickable.
            .semantics(mergeDescendants = true) {}
            .then(if (onClick != null) Modifier.clickable(onClick = onClick, role = Role.Button) else Modifier)
            .heightIn(min = if (description == null) 56.dp else 64.dp)
            .padding(horizontal = VesqenSpacing.md, vertical = VesqenSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // #35: above 130 % text a value beside the title squeezed the title into one letter per
        // line ("Ver/sio/n"), so the value moves under it.
        val valueBelow = value != null && LocalDensity.current.fontScale > 1.3f
        SettingsRowText(title, description, Modifier.weight(1f), value.takeIf { valueBelow }, descriptionMaxLines, descriptionColor)
        if (value != null && !valueBelow) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = VesqenSpacing.sm),
            )
        }
        if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(start = VesqenSpacing.xxs)
                    .size(20.dp),
            )
        }
    }
}

@Composable
internal fun SettingsRowText(
    title: String,
    description: String?,
    modifier: Modifier = Modifier,
    value: String? = null,
    descriptionMaxLines: Int = Int.MAX_VALUE,
    descriptionColor: Color = Color.Unspecified,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(text = title, style = MaterialTheme.typography.bodyLarge)
        if (description != null) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = descriptionColor.takeOrElse { MaterialTheme.colorScheme.onSurfaceVariant },
                maxLines = descriptionMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (value != null) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** #344: off by default, so playback pauses on a track Android cannot decode and the app explains it. */
@Composable
private fun SettingsSkipUnplayableRow() {
    val settings = LocalUnplayableTrackSettings.current ?: return
    val skip by settings.skip.collectAsStateWithLifecycle()
    PaperDivider()
    SettingsSwitchRow(
        title = stringResource(R.string.settings_skip_unplayable_title),
        description = stringResource(R.string.settings_skip_unplayable_body),
        checked = skip,
        onCheckedChange = settings::setSkip,
        modifier = Modifier.testTag("vesqen.settings.skip-unplayable"),
    )
}

@Composable
internal fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
    descriptionColor: Color = Color.Unspecified,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = if (description == null) 56.dp else 64.dp)
            .padding(horizontal = VesqenSpacing.md, vertical = VesqenSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsRowText(title, description, Modifier.weight(1f), descriptionColor = descriptionColor)
        Spacer(Modifier.width(VesqenSpacing.sm))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}


