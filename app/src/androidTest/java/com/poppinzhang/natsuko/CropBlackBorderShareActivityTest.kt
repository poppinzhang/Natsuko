package com.poppinzhang.natsuko

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.poppinzhang.natsuko.data.OutputStoragePreferences
import com.poppinzhang.natsuko.data.OutputStorageSettings
import com.poppinzhang.natsuko.model.OutputArtifact
import com.poppinzhang.natsuko.model.text
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CropBlackBorderShareActivityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val testPackage = instrumentation.context.packageName
    private val preferences = OutputStoragePreferences(context)
    private val outputs = mutableListOf<OutputArtifact>()
    private val createdActivities = CopyOnWriteArrayList<String>()
    private val mainResumedCount = AtomicInteger(0)
    private lateinit var originalSettings: OutputStorageSettings
    private lateinit var lifecycleCallbacks: Application.ActivityLifecycleCallbacks

    @Before
    fun setUp() {
        originalSettings = preferences.read()
        preferences.setDirectory(null)
        preferences.setEnabled(false)
        createdActivities.clear()
        mainResumedCount.set(0)
        lifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                createdActivities += activity.javaClass.name
            }

            override fun onActivityStarted(activity: Activity) = Unit

            override fun onActivityResumed(activity: Activity) {
                if (activity is MainActivity) mainResumedCount.incrementAndGet()
            }

            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }
        (context.applicationContext as Application).registerActivityLifecycleCallbacks(lifecycleCallbacks)
    }

    @After
    fun tearDown() {
        (context.applicationContext as Application).unregisterActivityLifecycleCallbacks(lifecycleCallbacks)
        instrumentation.runOnMainSync { CropBlackBorderShareService.cancelActiveToast() }
        closeHostActivity()
        outputs.mapNotNull { it.userStorage?.uri }.distinct().forEach {
            runCatching { context.contentResolver.delete(it, null, null) }
        }
        outputs.map { it.file }.distinct().forEach { file ->
            file.delete()
            file.parentFile?.takeIf { it.listFiles().isNullOrEmpty() }?.delete()
        }
        outputs.clear()
        preferences.setDirectory(originalSettings.treeUri, originalSettings.directoryLabel)
        preferences.setEnabled(originalSettings.enabled)
    }

    @Test
    fun singleBorderedShareCropsHeadlesslySurvivesTempGrantAndShowsToastOverHostApp() = runBlocking {
        val uri = providerUri("delayed_single.png")
        // Confirm Natsuko has no direct access without the forwarded temporary URI grant.
        try {
            context.contentResolver.openInputStream(uri)?.close()
            fail("Target app must not hold direct permission to the non-exported test provider")
        } catch (_: SecurityException) {
            // Expected.
        }

        val shareDestroyed = CompletableDeferred<Unit>()
        val destroyTracker = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) {
                if (activity is CropBlackBorderShareActivity) shareDestroyed.complete(Unit)
            }
        }
        (context.applicationContext as Application).registerActivityLifecycleCallbacks(destroyTracker)
        try {
            val (report, shownToast) = shareThroughHostAndAwaitToast(singleShareSpec(uri))
            withTimeout(5_000) { shareDestroyed.await() }
            outputs += report.result.outcome.outputs

            assertTrue(
                "CropBlackBorderShare must launch CropBlackBorderShareActivity",
                CropBlackBorderShareActivity::class.java.name in createdActivities,
            )
            assertFalse(
                "Headless share must never launch MainActivity",
                MainActivity::class.java.name in createdActivities,
            )
            assertEquals(0, mainResumedCount.get())
            assertHostRemainsForeground()

            assertTrue(report.result.outcome.failures.isEmpty())
            assertTrue(report.result.storageFailures.isEmpty())
            val output = report.result.outcome.outputs.single()
            assertCroppedImage(output)
            assertNull(output.userStorage)
            val picturesRoot = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
                ?: File(context.filesDir, Environment.DIRECTORY_PICTURES)
            assertTrue(output.file.canonicalPath.startsWith(picturesRoot.canonicalPath + File.separator))

            val expectedToast = context.getString(
                R.string.crop_share_status_pair,
                context.getString(R.string.backend_border_removed),
                context.getString(R.string.main_saved_app_directory),
            )
            assertEquals(expectedToast, report.statusText)
            assertEquals(expectedToast, shownToast)
            assertEquals(Toast.LENGTH_SHORT, report.toastDuration)
        } finally {
            (context.applicationContext as Application).unregisterActivityLifecycleCallbacks(destroyTracker)
        }
    }

    @Test
    fun singleUnchangedImageReportsUnchangedStatusToAppDirectory() = runBlocking {
        val (report, shownToast) = shareThroughHostAndAwaitToast(
            singleShareSpec(providerUri("unchanged_single.png")),
        )
        outputs += report.result.outcome.outputs

        assertFalse(MainActivity::class.java.name in createdActivities)
        assertHostRemainsForeground()
        assertTrue(report.result.outcome.failures.isEmpty())
        val output = report.result.outcome.outputs.single()
        assertEquals(text(R.string.backend_border_unchanged), output.detail)
        val bitmap = BitmapFactory.decodeFile(output.file.absolutePath)
        assertNotNull(bitmap)
        try {
            assertEquals(20, bitmap!!.width)
            assertEquals(16, bitmap.height)
            assertEquals(Color.WHITE, bitmap.getPixel(0, 0))
        } finally {
            bitmap?.recycle()
        }

        val expectedToast = context.getString(
            R.string.crop_share_status_pair,
            context.getString(R.string.crop_share_unchanged),
            context.getString(R.string.main_saved_app_directory),
        )
        assertEquals(expectedToast, report.statusText)
        assertEquals(expectedToast, shownToast)
        assertEquals(Toast.LENGTH_SHORT, report.toastDuration)
    }

    @Test
    fun userStorageEnabledSavesToDownloadsAndReportsDestination() = runBlocking {
        preferences.setDirectory(null)
        preferences.setEnabled(true)

        val (report, shownToast) = shareThroughHostAndAwaitToast(
            singleShareSpec(providerUri("bordered_public.png")),
        )
        outputs += report.result.outcome.outputs

        assertFalse(MainActivity::class.java.name in createdActivities)
        assertHostRemainsForeground()
        assertTrue(report.result.outcome.failures.isEmpty())
        assertTrue(report.result.storageFailures.isEmpty())

        val output = report.result.outcome.outputs.single()
        assertCroppedImage(output)
        val saved = checkNotNull(output.userStorage)
        assertEquals("Download/Natsuko/CropBlackBorder", saved.directoryLabel)
        context.contentResolver.query(
            saved.uri,
            arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),
            null,
            null,
            null,
        )!!.use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Download/Natsuko/CropBlackBorder/", cursor.getString(0))
        }
        assertArrayEquals(
            output.file.readBytes(),
            context.contentResolver.openInputStream(saved.uri)!!.use { it.readBytes() },
        )

        val expectedToast = context.getString(
            R.string.crop_share_status_pair,
            context.getString(R.string.backend_border_removed),
            context.getString(R.string.crop_share_saved_to, "Download/Natsuko/CropBlackBorder"),
        )
        assertEquals(expectedToast, report.statusText)
        assertEquals(expectedToast, shownToast)
        assertEquals(Toast.LENGTH_SHORT, report.toastDuration)
    }

    @Test
    fun multipleImagesDeduplicateStreamsAndClipDataInOneBatch() = runBlocking {
        val first = providerUri("bordered_batch_1.png")
        val second = providerUri("bordered_batch_2.png")
        val spec = multiShareSpec(
            streamUris = listOf(first, second, first),
            clipUris = listOf(first, second),
        )

        val (report, shownToast) = shareThroughHostAndAwaitToast(spec)
        outputs += report.result.outcome.outputs

        assertFalse(MainActivity::class.java.name in createdActivities)
        assertHostRemainsForeground()
        assertEquals(2, report.result.outcome.outputs.size)
        assertTrue(report.result.outcome.failures.isEmpty())
        report.result.outcome.outputs.forEach(::assertCroppedImage)

        val expectedToast = context.getString(
            R.string.crop_share_status_pair,
            context.resources.getQuantityString(R.plurals.crop_share_processed, 2, 2),
            context.getString(R.string.main_saved_app_directory),
        )
        assertEquals(expectedToast, report.statusText)
        assertEquals(expectedToast, shownToast)
    }

    @Test
    fun userStorageFailurePreservesAppSpecificCopyAndReportsWarning() = runBlocking {
        preferences.setDirectory(
            Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ANatsuko-headless-no-grant"),
        )
        preferences.setEnabled(true)

        val (report, shownToast) = shareThroughHostAndAwaitToast(
            singleShareSpec(providerUri("bordered_storage_fail.png")),
        )
        outputs += report.result.outcome.outputs

        assertFalse(MainActivity::class.java.name in createdActivities)
        assertHostRemainsForeground()
        val output = report.result.outcome.outputs.single()
        assertCroppedImage(output)
        assertNull(output.userStorage)
        assertEquals(1, report.result.storageFailures.size)

        val expectedToast = context.getString(
            R.string.crop_share_status_pair,
            context.getString(R.string.backend_border_removed),
            context.getString(R.string.crop_share_save_failed),
        )
        assertEquals(expectedToast, report.statusText)
        assertEquals(expectedToast, shownToast)
        assertEquals(Toast.LENGTH_LONG, report.toastDuration)
    }

    @Test
    fun partialFailureProcessesValidImagesAndReportsCounts() = runBlocking {
        val valid = providerUri("bordered_mixed.png")
        val unsupported = providerUri("note.txt")
        val corrupt = providerUri("corrupt_mixed.png")
        val spec = multiShareSpec(
            streamUris = listOf(valid, unsupported, corrupt),
            clipUris = listOf(valid, unsupported, corrupt),
            mimeType = "image/*",
        )

        val (report, shownToast) = shareThroughHostAndAwaitToast(spec)
        outputs += report.result.outcome.outputs

        assertFalse(MainActivity::class.java.name in createdActivities)
        assertHostRemainsForeground()
        assertEquals(1, report.result.outcome.outputs.size)
        assertCroppedImage(report.result.outcome.outputs.single())
        assertEquals(2, report.result.outcome.failures.size)

        val expectedToast = context.getString(
            R.string.crop_share_status_pair,
            context.getString(R.string.crop_share_partial, 1, 3, 2),
            context.getString(R.string.main_saved_app_directory),
        )
        assertEquals(expectedToast, report.statusText)
        assertEquals(expectedToast, shownToast)
        assertEquals(Toast.LENGTH_LONG, report.toastDuration)
    }

    @Test
    fun allCorruptAndAllUnsupportedSharesReportErrorStatus() = runBlocking {
        val first = providerUri("corrupt_one.png")
        val second = providerUri("corrupt_two.png")
        val corruptSpec = multiShareSpec(
            streamUris = listOf(first, second),
            clipUris = listOf(first, second),
        )

        val (corruptReport, corruptToast) = shareThroughHostAndAwaitToast(corruptSpec)
        assertTrue(corruptReport.result.outcome.outputs.isEmpty())
        assertEquals(2, corruptReport.result.outcome.failures.size)
        val expectedCorrupt = context.getString(R.string.crop_share_all_failed, 2)
        assertEquals(expectedCorrupt, corruptReport.statusText)
        assertEquals(expectedCorrupt, corruptToast)
        assertEquals(Toast.LENGTH_LONG, corruptReport.toastDuration)

        val unsupportedSpec = singleShareSpec(providerUri("unsupported.txt"), mimeType = "image/*")
        val (unsupportedReport, unsupportedToast) = shareThroughHostAndAwaitToast(unsupportedSpec)
        assertTrue(unsupportedReport.result.outcome.outputs.isEmpty())
        val expectedUnsupported = context.getString(
            R.string.backend_feature_no_valid_files,
            context.getString(R.string.feature_crop_black_border),
        )
        assertEquals(expectedUnsupported, unsupportedReport.statusText)
        assertEquals(expectedUnsupported, unsupportedToast)
        assertEquals(Toast.LENGTH_LONG, unsupportedReport.toastDuration)
        assertFalse(MainActivity::class.java.name in createdActivities)
    }

    @Test
    fun missingStreamsShowsNoReadableFilesPromptWithoutLaunchingMainActivity() = runBlocking {
        val emptySpec = shareSpec(
            action = Intent.ACTION_SEND,
            streamUris = emptyList(),
            clipUris = emptyList(),
            grantRead = false,
        )

        val (report, shownToast) = shareThroughHostAndAwaitToast(emptySpec)
        assertTrue(report.result.outcome.outputs.isEmpty())
        assertFalse(MainActivity::class.java.name in createdActivities)
        assertHostRemainsForeground()

        val expectedToast = context.getString(R.string.backend_share_no_readable_files)
        assertEquals(expectedToast, report.statusText)
        assertEquals(expectedToast, shownToast)
        assertEquals(Toast.LENGTH_LONG, report.toastDuration)
    }

    @Test
    fun historyReplayIsIgnoredWithoutProcessingOrToast() = runBlocking {
        val replaySpec = singleShareSpec(
            uri = providerUri("bordered_history.png"),
            historyReplay = true,
        )

        val reportDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(1_500) { CropBlackBorderShareService.reports.first() }
        }
        val toastDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(1_500) { CropBlackBorderShareService.shownToasts.first() }
        }

        launchHostWithShares(listOf(replaySpec))

        assertNull("A share reopened from history must not run again", reportDeferred.await())
        assertNull("A share reopened from history must not post a toast", toastDeferred.await())
        assertFalse(MainActivity::class.java.name in createdActivities)
        assertHostRemainsForeground()
    }

    @Test
    fun rapidBackToBackSharesRunSequentiallyWithoutDroppingEitherBatch() = runBlocking {
        val firstSpec = singleShareSpec(providerUri("delayed_rapid_1.png"))
        val secondSpec = singleShareSpec(providerUri("bordered_rapid_2.png"))

        val reportsDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(15_000) { CropBlackBorderShareService.reports.take(2).toList() }
        }

        launchHostWithShares(listOf(firstSpec, secondSpec))

        val reports = reportsDeferred.await()
        reports.forEach { outputs += it.result.outcome.outputs }
        assertEquals(2, reports.size)
        assertEquals(2, reports.map { it.sessionId }.distinct().size)
        reports.forEach { report ->
            assertTrue(report.result.outcome.failures.isEmpty())
            assertCroppedImage(report.result.outcome.outputs.single())
        }
        assertFalse(MainActivity::class.java.name in createdActivities)
        assertHostRemainsForeground()
    }

    @Test
    fun headlessShareDoesNotPullExistingBackgroundMainActivityToForeground() = runBlocking {
        ActivityScenario.launch(MainActivity::class.java).use {
            val resumedBeforeHost = mainResumedCount.get()
            assertTrue("MainActivity must have resumed initially", resumedBeforeHost >= 1)

            val (report, shownToast) = shareThroughHostAndAwaitToast(
                singleShareSpec(providerUri("bordered_bg_main.png")),
            )
            outputs += report.result.outcome.outputs

            assertEquals(
                "Existing background MainActivity must never be pulled to foreground by a crop share",
                resumedBeforeHost,
                mainResumedCount.get(),
            )
            assertHostRemainsForeground()
            assertCroppedImage(report.result.outcome.outputs.single())
            assertTrue(shownToast.isNotBlank())
        }
    }

    private suspend fun shareThroughHostAndAwaitToast(
        spec: Bundle,
    ): Pair<CropBlackBorderShareReport, String> = coroutineScope {
        val reportDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(15_000) { CropBlackBorderShareService.reports.first() }
        }
        val receivedToasts = Channel<String>(Channel.UNLIMITED)
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            CropBlackBorderShareService.shownToasts.collect { receivedToasts.trySend(it) }
        }
        try {
            launchHostWithShares(listOf(spec))
            val report = reportDeferred.await()
            val shown = withTimeout(15_000) {
                while (true) {
                    val candidate = receivedToasts.receive()
                    if (candidate == report.statusText) return@withTimeout candidate
                }
                error("Unreachable")
            }
            report to shown
        } finally {
            collector.cancel()
        }
    }

    private fun launchHostWithShares(specs: List<Bundle>) {
        val hostIntent = Intent()
            .setClassName(testPackage, CropShareTestHostActivity::class.java.name)
            .putParcelableArrayListExtra(CropShareTestHostActivity.EXTRA_SHARE_SPECS, ArrayList(specs))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        context.startActivity(hostIntent)
    }

    private fun closeHostActivity() {
        if (!currentTopResumedActivity().contains("CropShareTestHostActivity")) return
        runCatching {
            val finishIntent = Intent()
                .setClassName(testPackage, CropShareTestHostActivity::class.java.name)
                .putExtra(CropShareTestHostActivity.EXTRA_FINISH, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            context.startActivity(finishIntent)
        }
        val deadline = System.nanoTime() + 3_000_000_000L
        while (System.nanoTime() < deadline && currentTopResumedActivity().contains("CropShareTestHostActivity")) {
            Thread.sleep(50)
        }
    }

    private suspend fun assertHostRemainsForeground() {
        var topActivity = ""
        repeat(20) {
            topActivity = currentTopResumedActivity()
            if (topActivity.contains("CropShareTestHostActivity")) return
            delay(100)
        }
        assertTrue(
            "Expected CropShareTestHostActivity to remain topResumedActivity, but was: $topActivity",
            topActivity.contains("CropShareTestHostActivity"),
        )
    }

    private fun currentTopResumedActivity(): String {
        val descriptor = instrumentation.uiAutomation.executeShellCommand("dumpsys activity activities")
        descriptor.use { pfd ->
            java.io.FileInputStream(pfd.fileDescriptor).bufferedReader().useLines { lines ->
                return lines.firstOrNull { it.contains("topResumedActivity=") }.orEmpty()
            }
        }
    }

    private fun providerUri(name: String): Uri =
        Uri.parse("content://${CropShareTestProvider.AUTHORITY}/$name")

    private fun singleShareSpec(
        uri: Uri,
        mimeType: String = "image/png",
        historyReplay: Boolean = false,
    ): Bundle = shareSpec(
        action = Intent.ACTION_SEND,
        streamUris = listOf(uri),
        clipUris = listOf(uri),
        mimeType = mimeType,
        historyReplay = historyReplay,
    )

    private fun multiShareSpec(
        streamUris: List<Uri>,
        clipUris: List<Uri>,
        mimeType: String = "image/png",
    ): Bundle = shareSpec(
        action = Intent.ACTION_SEND_MULTIPLE,
        streamUris = streamUris,
        clipUris = clipUris,
        mimeType = mimeType,
    )

    private fun shareSpec(
        action: String,
        streamUris: List<Uri>,
        clipUris: List<Uri>,
        mimeType: String = "image/png",
        grantRead: Boolean = true,
        historyReplay: Boolean = false,
    ): Bundle = Bundle().apply {
        putString(CropShareTestHostActivity.SPEC_ACTION, action)
        putString(CropShareTestHostActivity.SPEC_TARGET_PACKAGE, context.packageName)
        putString(CropShareTestHostActivity.SPEC_TARGET_CLASS, SHARE_COMPONENT)
        putString(CropShareTestHostActivity.SPEC_MIME_TYPE, mimeType)
        putStringArrayList(CropShareTestHostActivity.SPEC_STREAM_URIS, ArrayList(streamUris.map(Uri::toString)))
        putStringArrayList(CropShareTestHostActivity.SPEC_CLIP_URIS, ArrayList(clipUris.map(Uri::toString)))
        putBoolean(CropShareTestHostActivity.SPEC_GRANT_READ, grantRead)
        putBoolean(CropShareTestHostActivity.SPEC_HISTORY_REPLAY, historyReplay)
    }

    private fun assertCroppedImage(output: OutputArtifact) {
        assertTrue(output.file.isFile)
        assertEquals("image/png", output.mimeType)
        val bitmap = BitmapFactory.decodeFile(output.file.absolutePath)
        assertNotNull(bitmap)
        try {
            assertEquals(12, bitmap!!.width)
            assertEquals(8, bitmap.height)
            assertEquals(CropShareTestProvider.CONTENT_COLOR, bitmap.getPixel(0, 0))
            assertEquals(CropShareTestProvider.CONTENT_COLOR, bitmap.getPixel(bitmap.width - 1, bitmap.height - 1))
        } finally {
            bitmap?.recycle()
        }
    }

    companion object {
        private const val SHARE_COMPONENT = "com.poppinzhang.natsuko.share.CropBlackBorderShare"
    }
}
