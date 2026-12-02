package io.github.sumirenokai.vesqen.updates

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import org.json.JSONException
import org.json.JSONObject

/** How long a confirmation may stay open before its session counts as abandoned. */
private const val STALE_CONFIRMATION_MS = 10 * 60_000L

internal class AndroidUpdateInstaller(private val context: Context) : UpdateInstaller {
    private val manager = context.packageManager
    private val sessions = manager.packageInstaller
    private val pending = context.getSharedPreferences("update_install", Context.MODE_PRIVATE)
    var onResult: (UpdateRelease, UpdateFailure?) -> Unit = { _, _ -> }

    override fun canInstall(): Boolean = manager.canRequestPackageInstalls()
    override fun requestPermission() {
        try {
            context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (failure: android.content.ActivityNotFoundException) {
            throw UpdateOperationException(UpdateFailure.INSTALL_FAILED, failure)
        }
    }

    override fun archiveIdentity(apk: File): ApkIdentity =
        manager.getPackageArchiveInfo(apk.absolutePath, signatureFlags(archive = true))?.identity()
            ?: throw UpdateOperationException(UpdateFailure.INVALID_APK)

    fun installedIdentity(): ApkIdentity = manager.getPackageInfo(context.packageName, signatureFlags()).identity()

    override fun install(apk: File, release: UpdateRelease) {
        val parameters = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        var sessionId: Int? = null
        try {
            sessionId = sessions.createSession(parameters)
            val token = UUID.randomUUID().toString()
            // Record ownership before copying bytes, so process death leaves a reclaimable session.
            if (!pending.edit().putInt("session", sessionId).putString("token", token)
                    .putString("release", UpdateManifest.encodeRelease(release))
                    .putLong("asked_at", System.currentTimeMillis()).commit())
                throw UpdateOperationException(UpdateFailure.STORAGE_UNAVAILABLE)
            sessions.openSession(sessionId).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val callback = Intent(context, UpdateInstallActivity::class.java).apply {
                    data = Uri.parse("vesqen-update://install/$token")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val options = if (Build.VERSION.SDK_INT >= 35) ActivityOptions.makeBasic().apply {
                    // Delegate only to the system installer, for this explicit user command.
                    val mode = if (Build.VERSION.SDK_INT >= 36) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
                        else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    setPendingIntentCreatorBackgroundActivityStartMode(mode)
                }.toBundle() else null
                val result = PendingIntent.getActivity(context, sessionId, callback, flags, options)
                session.commit(result.intentSender)
            }
        } catch (failure: IOException) {
            abandon(sessionId)
            throw UpdateOperationException(UpdateFailure.INSTALL_FAILED, failure)
        } catch (failure: SecurityException) {
            abandon(sessionId)
            throw UpdateOperationException(UpdateFailure.INSTALL_FAILED, failure)
        } catch (failure: UpdateOperationException) {
            abandon(sessionId)
            throw failure
        }
    }

    private fun abandon(sessionId: Int?) {
        if (sessionId != null && sessions.getSessionInfo(sessionId) != null) sessions.abandonSession(sessionId)
        if (!pending.edit().clear().commit()) throw UpdateOperationException(UpdateFailure.STORAGE_UNAVAILABLE)
    }

    fun savedRelease(): UpdateRelease? {
        val text = pending.getString("release", null) ?: return null
        return try { UpdateManifest.readSavedRelease(JSONObject(text)) }
            catch (failure: JSONException) { throw UpdateOperationException(UpdateFailure.INVALID_MANIFEST, failure) }
            catch (failure: IllegalArgumentException) { throw UpdateOperationException(UpdateFailure.INVALID_MANIFEST, failure) }
    }

    fun activeSession(): Boolean = sessions.getSessionInfo(pending.getInt("session", -1))?.isSealed == true

    /**
     * A sealed session still waiting long after the system was asked to confirm it: the confirmation
     * was closed without a decision (for example swiped away), and nothing else will end it. A clock
     * moved back by more than a day counts as stale too. Records from before this check have no time.
     */
    fun staleSession(now: Long = System.currentTimeMillis()): Boolean {
        if (!activeSession()) return false
        val askedAt = pending.getLong("asked_at", 0)
        return now - askedAt > STALE_CONFIRMATION_MS || askedAt - now > 24 * 60 * 60_000L
    }
    fun accepts(intent: Intent): Boolean = pending.contains("token") &&
        intent.data?.toString() == "vesqen-update://install/${pending.getString("token", null)}" &&
        intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) == pending.getInt("session", -2)

    fun finish(failure: UpdateFailure?) {
        val release = savedRelease() ?: return
        abandon(pending.getInt("session", -1).takeIf { it >= 0 })
        onResult(release, failure)
    }

    private fun signatureFlags(archive: Boolean = false): Int {
        // Android 9's getPackageArchiveInfo collects certificates only when GET_SIGNATURES is
        // present. Request SigningInfo too, so we compare current signers, not rotation history.
        @Suppress("DEPRECATION")
        val legacy = if (archive && Build.VERSION.SDK_INT == 28) PackageManager.GET_SIGNATURES else 0
        return PackageManager.GET_SIGNING_CERTIFICATES or legacy
    }

    private fun PackageInfo.identity(): ApkIdentity {
        val signatures = signingInfo?.apkContentsSigners
        return ApkIdentity(packageName, longVersionCode, signatures.orEmpty().map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet())
    }
}

/** An explicit, non-exported system-install callback; it contains no app dialog or user copy. */
class UpdateInstallActivity : Activity() {
    private val runtime get() = checkNotNull((application as io.github.sumirenokai.vesqen.VesqenApplication).updateRuntime)
    private val installer get() = runtime.installer

    /** Storage or a damaged install record must not crash this callback; the failure is shown instead. */
    private fun complete(failure: UpdateFailure?) {
        try { installer.finish(failure) }
        catch (problem: UpdateOperationException) { runtime.reportInstallFailure(problem.reason) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!installer.accepts(intent)) { finish(); return }
        if (savedInstanceState != null) return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirmation = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirmation == null) { complete(UpdateFailure.INSTALL_FAILED); finish() }
                else {
                    @Suppress("DEPRECATION")
                    startActivityForResult(confirmation, 1)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> { complete(null); finish() }
            PackageInstaller.STATUS_FAILURE_ABORTED -> { complete(UpdateFailure.INSTALL_CANCELLED); finish() }
            PackageInstaller.STATUS_FAILURE_STORAGE -> { complete(UpdateFailure.INSUFFICIENT_STORAGE); finish() }
            else -> { complete(UpdateFailure.INSTALL_FAILED); finish() }
        }
    }

    /**
     * The confirmation's own result is not the outcome. AOSP's installer finishes without a result
     * after the user approves, which reads as RESULT_CANCELED, so treating it as a cancellation
     * abandoned the approved session. The session reports the outcome to this activity instead:
     * STATUS_FAILURE_ABORTED when the user cancels, success or failure after approval.
     */
    @Deprecated("System installer result bridge")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        finish()
    }
}
