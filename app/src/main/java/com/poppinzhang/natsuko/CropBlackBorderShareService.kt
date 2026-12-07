package com.poppinzhang.natsuko

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import android.util.Log
import android.widget.Toast
import androidx.annotation.MainThread
import com.poppinzhang.natsuko.data.OutputStoragePreferences
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.ProcessingFailure
import com.poppinzhang.natsuko.model.ProcessingOutcome
import com.poppinzhang.natsuko.model.text
import com.poppinzhang.natsuko.processing.CropBlackBorderShareStatus
import com.poppinzhang.natsuko.processing.HeadlessCropBlackBorderRunner
import com.poppinzhang.natsuko.processing.HeadlessCropShareResult
import com.poppinzhang.natsuko.processing.HeadlessCropShareSummary
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/** Completion record emitted after each headless share-import black-border cropping batch. */
data class CropBlackBorderShareReport(
    val sessionId: Long,
    val result: HeadlessCropShareResult,
    val statusText: String,
    val toastDuration: Int,
)

/**
 * Serialized short foreground service that runs headless share-import black-border cropping
 * after [CropBlackBorderShareActivity] has finished.
 *
 * Uses `shortService` foreground mode so Android 16's cached-app freezer cannot suspend a batch
 * mid-flight, and returns [START_REDELIVER_INTENT] so [stopSelf] releases forwarded temporary
 * URI grants cleanly (redelivered intents after process death are ignored to avoid duplicate work).
 */
class CropBlackBorderShareService : Service() {
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(serviceJob + Dispatchers.Main.immediate)
    private val queue = Channel<QueuedRequest>(Channel.UNLIMITED)
    private lateinit var runner: HeadlessCropBlackBorderRunner
    private var foregroundStarted = false

    override fun onCreate() {
        super.onCreate()
        runner = HeadlessCropBlackBorderRunner(applicationContext)
        serviceScope.launch {
            for (request in queue) {
                when (request) {
                    is QueuedRequest.Discard -> stopSelf(request.startId)
                    is QueuedRequest.Batch -> handleBatch(request)
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promoteToForeground()
        val isRedelivery = flags and START_FLAG_REDELIVERY != 0
        if (intent == null || isRedelivery || !intent.hasExtra(EXTRA_SESSION_ID)) {
            if (queue.trySend(QueuedRequest.Discard(startId)).isFailure) stopSelf(startId)
            return START_REDELIVER_INTENT
        }

        val sessionId = intent.getLongExtra(EXTRA_SESSION_ID, 0L)
        val uris = intent.getStringArrayListExtra(EXTRA_URIS).orEmpty().map(Uri::parse)
        if (queue.trySend(QueuedRequest.Batch(startId, sessionId, uris)).isFailure) stopSelf(startId)
        return START_REDELIVER_INTENT
    }

    override fun onTimeout(startId: Int) {
        handleTimeout()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        handleTimeout()
    }

    override fun onDestroy() {
        queue.close()
        serviceJob.cancel()
        foregroundStarted = false
        super.onDestroy()
    }

    private suspend fun handleBatch(request: QueuedRequest.Batch) {
        try {
            val result = runner.run(request.uris)
            val statusText = result.status.message.resolve(this)
            val duration = if (result.status.longDuration) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
            dispatchStatusPrompt(statusText, duration)
            publishReport(
                CropBlackBorderShareReport(
                    sessionId = request.sessionId,
                    result = result,
                    statusText = statusText,
                    toastDuration = duration,
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (oom: OutOfMemoryError) {
            reportUnexpectedBatchFailure(request, oom)
        } catch (error: Exception) {
            reportUnexpectedBatchFailure(request, error)
        } finally {
            stopSelf(request.startId)
        }
    }

    private fun reportUnexpectedBatchFailure(request: QueuedRequest.Batch, error: Throwable) {
        Log.e(TAG, "Unexpected failure during headless crop share batch", error)
        val statusText = getString(R.string.backend_processing_failed)
        val duration = Toast.LENGTH_LONG
        dispatchStatusPrompt(statusText, duration)
        val settings = runCatching { OutputStoragePreferences(applicationContext).read() }
            .getOrDefault(com.poppinzhang.natsuko.data.OutputStorageSettings())
        val total = request.uris.distinct().size
        val summary = HeadlessCropShareSummary(
            totalRequested = total,
            croppedCount = 0,
            unchangedCount = 0,
            processingFailureCount = total.coerceAtLeast(1),
            userStorageEnabled = settings.enabled,
            userStorageSavedCount = 0,
            userStorageFailureCount = 0,
        )
        val result = HeadlessCropShareResult(
            requestedUris = request.uris.distinct(),
            outcome = ProcessingOutcome(
                outputs = emptyList(),
                failures = listOf(
                    ProcessingFailure(
                        text(Feature.CROP_BLACK_BORDER.titleRes),
                        text(R.string.backend_processing_failed),
                    ),
                ),
            ),
            storageSettings = settings,
            storageFailures = emptyList(),
            summary = summary,
            status = CropBlackBorderShareStatus(
                message = text(R.string.backend_processing_failed),
                longDuration = true,
            ),
        )
        publishReport(
            CropBlackBorderShareReport(
                sessionId = request.sessionId,
                result = result,
                statusText = statusText,
                toastDuration = duration,
            ),
        )
    }

    private fun promoteToForeground() {
        // Call startForeground() on every onStartCommand so back-to-back startForegroundService()
        // deliveries always satisfy AMS's per-start foreground transition requirement.
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.crop_share_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    setShowBadge(false)
                },
            )
            val notification = Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(getString(R.string.crop_share_notification))
                .setOngoing(true)
                .build()
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE,
            )
            foregroundStarted = true
        } catch (error: Exception) {
            Log.w(TAG, "Unable to promote headless crop share service to foreground", error)
        }
    }

    private fun dispatchStatusPrompt(message: String, duration: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager?.areNotificationsEnabled() == true) {
            showToast(applicationContext, message, duration)
            return
        }
        try {
            startActivity(CropBlackBorderStatusActivity.createIntent(this, message, duration))
        } catch (error: Exception) {
            Log.w(TAG, "Unable to launch headless status prompt activity; falling back to Toast", error)
            showToast(applicationContext, message, duration)
        }
    }

    private fun handleTimeout() {
        Log.w(TAG, "Headless crop share shortService timed out; stopping cleanly")
        queue.close()
        serviceJob.cancel()
        if (foregroundStarted) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
        }
        stopSelf()
    }

    private sealed interface QueuedRequest {
        val startId: Int

        data class Discard(override val startId: Int) : QueuedRequest

        data class Batch(
            override val startId: Int,
            val sessionId: Long,
            val uris: List<Uri>,
        ) : QueuedRequest
    }

    companion object {
        private const val TAG = "CropShareService"
        private const val CHANNEL_ID = "crop_black_border_share"
        private const val NOTIFICATION_ID = 4101
        private const val EXTRA_SESSION_ID = "com.poppinzhang.natsuko.extra.CROP_SHARE_SESSION_ID"
        private const val EXTRA_URIS = "com.poppinzhang.natsuko.extra.CROP_SHARE_URIS"

        private val sessionCounter = AtomicLong(0L)
        private val mutableReports = MutableSharedFlow<CropBlackBorderShareReport>(extraBufferCapacity = 32)
        private val mutableShownToasts = MutableSharedFlow<String>(extraBufferCapacity = 32)
        private var activeToast: Toast? = null

        val reports: SharedFlow<CropBlackBorderShareReport> = mutableReports.asSharedFlow()
        val shownToasts: SharedFlow<String> = mutableShownToasts.asSharedFlow()

        fun nextSessionId(): Long = sessionCounter.incrementAndGet()

        internal fun publishReport(report: CropBlackBorderShareReport) {
            mutableReports.tryEmit(report)
        }

        @MainThread
        internal fun cancelActiveToast() {
            activeToast?.cancel()
            activeToast = null
        }

        @MainThread
        internal fun showToast(context: Context, message: String, duration: Int) {
            // Replace any still-visible status toast so rapid shares show the latest result
            // immediately and never accumulate against Android's per-package toast queue limit.
            activeToast?.cancel()
            val toast = Toast.makeText(context.applicationContext, message, duration)
            toast.addCallback(
                object : Toast.Callback() {
                    override fun onToastShown() {
                        mutableShownToasts.tryEmit(message)
                    }

                    override fun onToastHidden() {
                        if (activeToast === toast) activeToast = null
                    }
                },
            )
            activeToast = toast
            toast.show()
        }

        fun createStartIntent(
            context: Context,
            sessionId: Long,
            uris: List<Uri>,
            grantableUris: List<Uri>,
        ): Intent = Intent(context, CropBlackBorderShareService::class.java).apply {
            putExtra(EXTRA_SESSION_ID, sessionId)
            putStringArrayListExtra(EXTRA_URIS, ArrayList(uris.map(Uri::toString)))
            if (grantableUris.isNotEmpty()) {
                val clip = ClipData.newRawUri("share", grantableUris.first())
                for (index in 1 until grantableUris.size) {
                    clip.addItem(ClipData.Item(grantableUris[index]))
                }
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }
}
