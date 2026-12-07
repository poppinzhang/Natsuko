package com.poppinzhang.natsuko

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Ephemeral `Theme.NoDisplay` activity used by [CropBlackBorderShareService] on Android 16 to
 * enqueue a completion Toast while the process holds foreground activity importance.
 *
 * When `POST_NOTIFICATIONS` is not declared or granted, Android 16 suppresses Toasts enqueued from
 * background/foreground services. Launching this non-exported `NoDisplay` activity inside the
 * post-share grace period posts the Toast without visual flash, without disrupting the foreground
 * app, and without touching `MainActivity` or Recents.
 */
class CropBlackBorderStatusActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        try {
            val fromHistory = (intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
            val message = intent?.getStringExtra(EXTRA_MESSAGE)
            val duration = intent?.getIntExtra(EXTRA_DURATION, Toast.LENGTH_SHORT) ?: Toast.LENGTH_SHORT
            if (!fromHistory && !message.isNullOrBlank()) {
                CropBlackBorderShareService.showToast(applicationContext, message, duration)
            }
        } finally {
            if (isTaskRoot) finishAndRemoveTask() else finish()
        }
    }

    companion object {
        private const val EXTRA_MESSAGE = "com.poppinzhang.natsuko.extra.CROP_SHARE_STATUS_MESSAGE"
        private const val EXTRA_DURATION = "com.poppinzhang.natsuko.extra.CROP_SHARE_STATUS_DURATION"

        fun createIntent(context: Context, message: String, duration: Int): Intent =
            Intent(context, CropBlackBorderStatusActivity::class.java)
                .putExtra(EXTRA_MESSAGE, message)
                .putExtra(EXTRA_DURATION, duration)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK,
                )
    }
}
