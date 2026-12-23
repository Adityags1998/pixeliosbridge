package com.pixelbridge.wear.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import com.pixelbridge.wear.MainActivity
import com.pixelbridge.wear.R
import com.pixelbridge.wear.data.ActiveCall
import com.pixelbridge.wear.data.BridgeMessage
import com.pixelbridge.wear.service.NotificationActionReceiver

/**
 * Manages Wear OS notification channels and high-priority alerts for incoming calls and messages.
 */
object WatchNotifier {
    const val CHANNEL_SERVICE = "pixelbridge_service"
    const val CHANNEL_CALLS = "pixelbridge_calls"
    const val CHANNEL_MESSAGES = "pixelbridge_messages"

    const val SERVICE_NOTIFICATION_ID = 1001
    private const val CALL_NOTIFICATION_ID = 2001

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return

        val serviceChannel = NotificationChannel(
            CHANNEL_SERVICE,
            context.getString(R.string.service_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            description = "Keeps the Pixel Watch 2 connected to your iPhone"
        }

        val callChannel = NotificationChannel(
            CHANNEL_CALLS,
            context.getString(R.string.calls_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Incoming iPhone call alerts"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 600)
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val messageChannel = NotificationChannel(
            CHANNEL_MESSAGES,
            context.getString(R.string.messages_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Incoming iPhone messages and missed calls"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 180, 100, 180)
        }

        nm.createNotificationChannel(serviceChannel)
        nm.createNotificationChannel(callChannel)
        nm.createNotificationChannel(messageChannel)
    }

    fun buildServiceNotification(context: Context, statusText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_bridge)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    fun updateServiceNotification(context: Context, statusText: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.notify(SERVICE_NOTIFICATION_ID, buildServiceNotification(context, statusText))
    }

    fun showIncomingCall(context: Context, call: ActiveCall) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return

        val openCallIntent = PendingIntent.getActivity(
            context,
            10,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_CALLS)
            .setSmallIcon(R.drawable.ic_bridge)
            .setContentTitle(call.callerName.ifBlank { "Incoming Call" })
            .setContentText(call.subtitle.ifBlank { "iPhone Call" })
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(openCallIntent)
            .setFullScreenIntent(openCallIntent, true)

        fun callAction(code: Int, command: String): PendingIntent =
            PendingIntent.getBroadcast(
                context, code,
                Intent(context, NotificationActionReceiver::class.java).apply {
                    action = command
                    putExtra(NotificationActionReceiver.EXTRA_UID, call.notificationUid)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        val decline = if (call.canDecline) callAction(11, NotificationActionReceiver.ACTION_DECLINE_CALL) else null
        val answer = if (call.canAnswer) callAction(12, NotificationActionReceiver.ACTION_ANSWER_CALL) else null
        // CallStyle requires both actions. Respect the actions advertised by iOS.
        if (decline != null && answer != null) {
            val caller = androidx.core.app.Person.Builder()
                .setName(call.callerName.ifBlank { "Incoming iPhone call" })
                .build()
            builder.setStyle(NotificationCompat.CallStyle.forIncomingCall(caller, decline, answer))
        } else {
            decline?.let { builder.addAction(0, call.negativeLabel.ifBlank { context.getString(R.string.action_decline) }, it) }
            answer?.let { builder.addAction(0, call.positiveLabel.ifBlank { context.getString(R.string.action_answer) }, it) }
        }

        nm.notify(CALL_NOTIFICATION_ID, builder.build())
    }

    fun cancelCallNotification(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(CALL_NOTIFICATION_ID)
    }

    fun cancelMessage(context: Context, uid: Long) {
        context.getSystemService(NotificationManager::class.java)?.cancel("ancs:$uid", 3000)
    }

    fun showMessage(context: Context, message: BridgeMessage) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val notifId = message.notificationUid.toInt()

        val dismissIntent = PendingIntent.getBroadcast(
            context,
            notifId,
            Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_DISMISS_MESSAGE
                putExtra(NotificationActionReceiver.EXTRA_UID, message.notificationUid)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val openIntent = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = buildString {
            append(message.sender.ifBlank { message.appDisplayName })
            if (message.sender.isNotBlank() && message.appDisplayName.isNotBlank()) {
                append(" · ")
                append(message.appDisplayName)
            }
        }

        val notif = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_bridge)
            .setContentTitle(title)
            .setContentText(message.body.ifBlank { if (message.isMissedCall) "Missed call" else "" })
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(
                if (message.isMissedCall) NotificationCompat.CATEGORY_MISSED_CALL
                else NotificationCompat.CATEGORY_MESSAGE
            )
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .addAction(0, context.getString(R.string.action_dismiss), dismissIntent)
            .build()

        nm.notify("ancs:${message.notificationUid}", 3000, notif)
    }
}
