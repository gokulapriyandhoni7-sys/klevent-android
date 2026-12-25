package com.klevent.assistant.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.Notification
import com.klevent.assistant.ui.MainActivity

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = intent.getStringExtra(EXTRA_TEXT) ?: "Scheduled reminder"
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureChannel(nm)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, 2)
        }
        val pi = PendingIntent.getActivity(
            context,
            text.hashCode(),
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Klevent Reminder")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()

        nm.notify((System.currentTimeMillis() and 0xFFFF).toInt(), notification)
    }

    companion object {
        const val CHANNEL_ID = "klevent_reminders"
        const val EXTRA_TEXT = "extra_reminder_text"

        fun ensureChannel(nm: NotificationManager) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Klevent Reminders",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Voice-created reminders from Klevent"
            }
            nm.createNotificationChannel(channel)
        }
    }
}
