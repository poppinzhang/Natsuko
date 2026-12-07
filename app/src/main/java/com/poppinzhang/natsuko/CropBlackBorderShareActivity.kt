package com.poppinzhang.natsuko

import android.app.Activity
import android.app.ForegroundServiceStartNotAllowedException
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.util.Log
import android.widget.Toast
import com.poppinzhang.natsuko.data.OutputStoragePreferences
import com.poppinzhang.natsuko.data.ShareImportParser
import com.poppinzhang.natsuko.processing.HeadlessCropBlackBorderRunner

/**
 * Headless share-import entry point for Remove black borders (`CropBlackBorderShare`).
 *
 * Uses `Theme.NoDisplay` and finishes inside `onCreate()` so the foreground app is never
 * disrupted, `MainActivity` is never launched or brought to front, and Recents stays clean.
 * Temporary URI read grants are forwarded to [CropBlackBorderShareService] before finishing.
 */
class CropBlackBorderShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        try {
            handleShareIntent(intent)
        } finally {
            if (isTaskRoot) finishAndRemoveTask() else finish()
        }
    }

    private fun handleShareIntent(incoming: Intent?) {
        if (incoming == null || !ShareImportParser.isNewShare(incoming)) return

        val uris = try {
            ShareImportParser.uris(incoming)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Malformed share intent payload", error)
            emptyList()
        }
        val sessionId = CropBlackBorderShareService.nextSessionId()
        if (uris.isEmpty()) {
            val result = HeadlessCropBlackBorderRunner.emptyResult(OutputStoragePreferences(this).read())
            val message = result.status.message.resolve(this)
            val duration = if (result.status.longDuration) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
            CropBlackBorderShareService.showToast(applicationContext, message, duration)
            CropBlackBorderShareService.publishReport(
                CropBlackBorderShareReport(
                    sessionId = sessionId,
                    result = result,
                    statusText = message,
                    toastDuration = duration,
                ),
            )
            return
        }

        val pid = Process.myPid()
        val uid = Process.myUid()
        val grantableUris = uris.filter { uri -> hasReadGrant(uri, pid, uid) }
        val serviceIntent = CropBlackBorderShareService.createStartIntent(
            context = this,
            sessionId = sessionId,
            uris = uris,
            grantableUris = grantableUris,
        )
        startShareService(serviceIntent, sessionId, uris, hadGrants = grantableUris.isNotEmpty())
    }

    private fun startShareService(
        serviceIntent: Intent,
        sessionId: Long,
        uris: List<Uri>,
        hadGrants: Boolean,
    ) {
        try {
            startForegroundService(serviceIntent)
        } catch (error: SecurityException) {
            if (hadGrants) {
                Log.w(TAG, "Retrying headless crop service start without URI grant forwarding", error)
                val fallback = CropBlackBorderShareService.createStartIntent(
                    context = this,
                    sessionId = sessionId,
                    uris = uris,
                    grantableUris = emptyList(),
                )
                startShareService(fallback, sessionId, uris, hadGrants = false)
            } else {
                reportStartFailure(error)
            }
        } catch (error: ForegroundServiceStartNotAllowedException) {
            Log.w(TAG, "Foreground service start disallowed; falling back to startService", error)
            try {
                startService(serviceIntent)
            } catch (fallbackError: Exception) {
                reportStartFailure(fallbackError)
            }
        } catch (error: IllegalStateException) {
            Log.w(TAG, "Foreground service start failed; falling back to startService", error)
            try {
                startService(serviceIntent)
            } catch (fallbackError: Exception) {
                reportStartFailure(fallbackError)
            }
        } catch (error: RuntimeException) {
            reportStartFailure(error)
        }
    }

    private fun reportStartFailure(error: Exception) {
        Log.e(TAG, "Unable to start headless crop share service", error)
        CropBlackBorderShareService.showToast(
            applicationContext,
            getString(R.string.backend_processing_failed),
            Toast.LENGTH_LONG,
        )
    }

    private fun hasReadGrant(uri: Uri, pid: Int, uid: Int): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
        return runCatching {
            checkContentUriPermissionFull(
                uri,
                pid,
                uid,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            ) == PackageManager.PERMISSION_GRANTED
        }.getOrElse {
            runCatching {
                checkUriPermission(
                    uri,
                    pid,
                    uid,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                ) == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
        }
    }

    companion object {
        private const val TAG = "CropShareActivity"
    }
}
