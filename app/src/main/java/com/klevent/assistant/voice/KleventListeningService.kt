package com.klevent.assistant.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.klevent.assistant.ai.CommandParser
import com.klevent.assistant.control.ActionExecutor
import com.klevent.assistant.control.DeviceControlManager
import com.klevent.assistant.control.TaskRunner
import com.klevent.assistant.data.KleventStore
import com.klevent.assistant.model.KleventTask
import com.klevent.assistant.model.TaskStep
import com.klevent.assistant.ui.MainActivity

/**
 * Optional foreground microphone service for hands-free "Klevent ..." commands
 * while the user explicitly keeps continuous mode enabled.
 */
class KleventListeningService : Service(), VoiceManager.VoiceEvents, TaskRunner.TaskCallback {

    private lateinit var store: KleventStore
    private lateinit var voice: VoiceManager
    private lateinit var runner: TaskRunner
    private val handler = Handler(Looper.getMainLooper())
    private var keepRunning = false

    override fun onCreate() {
        super.onCreate()
        store = KleventStore(this)
        voice = VoiceManager(this, this)
        val exec = ActionExecutor(DeviceControlManager(this), store)
        runner = TaskRunner(exec, store, this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            keepRunning = false
            voice.stopListening()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = buildNotification("Say \"Klevent ...\" to run a voice task")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        keepRunning = true
        scheduleNextListen(250L)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun scheduleNextListen(delayMs: Long) {
        handler.removeCallbacksAndMessages(null)
        if (!keepRunning) return
        handler.postDelayed({
            if (keepRunning && !runner.active) {
                voice.startListening()
            }
        }, delayMs)
    }

    override fun onListeningChanged(listening: Boolean) {}

    override fun onPartialSpeech(text: String) {}

    override fun onAudioLevel(normalized: Float) {}

    override fun onFinalSpeech(text: String) {
        val lower = text.lowercase()
        if (lower.contains("klevent")) {
            val parsed = CommandParser.parse(text)
            if (!parsed.hasUnknownSteps) {
                updateNotification("Running: ${parsed.task.goal}")
                runner.start(parsed.task, requireCallConfirm = false)
                return
            }
        }
        scheduleNextListen(600L)
    }

    override fun onSpeechError(message: String) {
        scheduleNextListen(1200L)
    }

    override fun onTaskStateChanged(task: KleventTask) {}

    override fun onCallConfirmationNeeded(step: TaskStep, onApprove: () -> Unit, onSkip: () -> Unit) {
        // Background hands-free mode opens dialer safety by skipping direct auto-calls.
        onSkip()
    }

    override fun onTaskCompleted(task: KleventTask, summaryMessage: String) {
        if (store.loadConfig().speakReplies) {
            voice.speak(summaryMessage)
        }
        updateNotification("Say \"Klevent ...\" to run a voice task")
        scheduleNextListen(2200L)
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Klevent Hands-Free Listening",
            NotificationManager.IMPORTANCE_LOW
        )
        nm.createNotificationChannel(channel)

        val openPi = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopPi = PendingIntent.getService(
            this, 2,
            Intent(this, KleventListeningService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Klevent is listening")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "Stop", stopPi).build())
            .build()
    }

    override fun onDestroy() {
        keepRunning = false
        handler.removeCallbacksAndMessages(null)
        voice.destroy()
        runner.release()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "klevent_hands_free"
        const val NOTIF_ID = 4201
        const val ACTION_STOP = "com.klevent.assistant.STOP_LISTENING"
    }
}
