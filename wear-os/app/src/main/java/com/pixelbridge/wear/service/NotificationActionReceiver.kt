package com.pixelbridge.wear.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Routes Answer, Decline, and Dismiss notification button taps back to [BridgeForegroundService].
 */
class NotificationActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_ANSWER_CALL = "com.pixelbridge.wear.ACTION_ANSWER_CALL"
        const val ACTION_DECLINE_CALL = "com.pixelbridge.wear.ACTION_DECLINE_CALL"
        const val ACTION_DISMISS_MESSAGE = "com.pixelbridge.wear.ACTION_DISMISS_MESSAGE"
        const val EXTRA_UID = "extra_uid"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val uid = intent.getLongExtra(EXTRA_UID, -1L)
        if (uid < 0L) return

        val positive = intent.action == ACTION_ANSWER_CALL
        context.startService(BridgeForegroundService.ancsActionIntent(context, uid, positive))
    }
}
