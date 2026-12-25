package com.klevent.assistant.control

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import com.klevent.assistant.model.AudioStreamKind
import com.klevent.assistant.model.MediaCommand
import com.klevent.assistant.model.SettingPanel
import com.klevent.assistant.service.ReminderReceiver
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DeviceControlManager(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun streamType(kind: AudioStreamKind): Int = when (kind) {
        AudioStreamKind.MEDIA -> AudioManager.STREAM_MUSIC
        AudioStreamKind.RING -> AudioManager.STREAM_RING
        AudioStreamKind.ALARM -> AudioManager.STREAM_ALARM
        AudioStreamKind.NOTIFICATION -> AudioManager.STREAM_NOTIFICATION
    }

    fun setVolume(
        kind: AudioStreamKind,
        percent: Int?,
        deltaPercent: Int?,
        mute: Boolean?
    ): Pair<Boolean, String> {
        val stream = streamType(kind)
        val max = audioManager.getStreamMaxVolume(stream).coerceAtLeast(1)
        val current = audioManager.getStreamVolume(stream)
        val label = kind.name.lowercase().replaceFirstChar { it.uppercase() }

        return try {
            val target = when {
                mute == true -> 0
                mute == false -> if (current == 0) (max * 0.4f).toInt().coerceAtLeast(1) else current
                percent != null -> Math.round((percent.coerceIn(0, 100) / 100f) * max)
                deltaPercent != null -> {
                    val step = Math.round((deltaPercent / 100f) * max).let {
                        if (it == 0) (if (deltaPercent > 0) 1 else -1) else it
                    }
                    (current + step).coerceIn(0, max)
                }
                else -> current
            }
            audioManager.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
            val newPct = Math.round((target.toFloat() / max) * 100)
            true to "$label volume set to $newPct%."
        } catch (e: SecurityException) {
            false to "Grant Do Not Disturb access to change $label volume."
        }
    }

    fun setBrightness(percent: Int): Pair<Boolean, String> {
        val clamped = percent.coerceIn(1, 100)
        if (!Settings.System.canWrite(context)) {
            openSetting(SettingPanel.WRITE_SETTINGS)
            return false to "Please allow 'Modify system settings' for Klevent, then try again."
        }
        return try {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val value = Math.round((clamped / 100f) * 255).coerceIn(2, 255)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
            true to "Screen brightness set to $clamped%."
        } catch (e: Exception) {
            false to "Could not change brightness: ${e.message}"
        }
    }

    fun setFlashlight(enabled: Boolean): Pair<Boolean, String> {
        return try {
            val camId = cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            } ?: cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return false to "No flashlight hardware found on this device."

            cameraManager.setTorchMode(camId, enabled)
            true to if (enabled) "Flashlight turned on." else "Flashlight turned off."
        } catch (e: Exception) {
            false to "Could not toggle flashlight: ${e.message}"
        }
    }

    fun setDnd(enabled: Boolean): Pair<Boolean, String> {
        if (!notificationManager.isNotificationPolicyAccessGranted) {
            openSetting(SettingPanel.DND_ACCESS)
            return false to "Grant Do Not Disturb access for Klevent in Settings, then retry."
        }
        return try {
            val filter = if (enabled) {
                NotificationManager.INTERRUPTION_FILTER_PRIORITY
            } else {
                NotificationManager.INTERRUPTION_FILTER_ALL
            }
            notificationManager.setInterruptionFilter(filter)
            true to if (enabled) "Do Not Disturb enabled." else "Do Not Disturb disabled."
        } catch (e: Exception) {
            false to "Could not update Do Not Disturb: ${e.message}"
        }
    }

    fun openSetting(panel: SettingPanel): Pair<Boolean, String> {
        val action = when (panel) {
            SettingPanel.WIFI -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Settings.Panel.ACTION_WIFI
            } else Settings.ACTION_WIFI_SETTINGS
            SettingPanel.INTERNET -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Settings.Panel.ACTION_INTERNET_CONNECTIVITY
            } else Settings.ACTION_WIFI_SETTINGS
            SettingPanel.BLUETOOTH -> Settings.ACTION_BLUETOOTH_SETTINGS
            SettingPanel.MOBILE_DATA -> Settings.ACTION_DATA_ROAMING_SETTINGS
            SettingPanel.AIRPLANE -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            SettingPanel.BATTERY -> Intent.ACTION_POWER_USAGE_SUMMARY
            SettingPanel.DISPLAY -> Settings.ACTION_DISPLAY_SETTINGS
            SettingPanel.SOUND -> Settings.ACTION_SOUND_SETTINGS
            SettingPanel.LOCATION -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            SettingPanel.ACCESSIBILITY -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            SettingPanel.DND_ACCESS -> Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
            SettingPanel.WRITE_SETTINGS -> Settings.ACTION_MANAGE_WRITE_SETTINGS
            SettingPanel.GENERAL -> Settings.ACTION_SETTINGS
        }
        return try {
            val intent = Intent(action).apply {
                if (panel == SettingPanel.WRITE_SETTINGS) {
                    data = Uri.parse("package:${context.packageName}")
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to "Opened ${panel.name.lowercase().replace('_', ' ')} settings."
        } catch (e: Exception) {
            val fallback = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(fallback) }
            true to "Opened Settings."
        }
    }

    fun readBatteryStatus(): Pair<Boolean, String> {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return false to "Could not read battery status."
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val pct = Math.round((level.toFloat() / scale) * 100)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val suffix = if (charging) " and charging." else "."
        return true to "Battery is at $pct%$suffix"
    }

    fun getBatteryPercent(): Int {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return -1
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        return Math.round((level.toFloat() / scale) * 100)
    }

    fun readTimeDate(): Pair<Boolean, String> {
        val now = Date()
        val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault()).format(now)
        val dateFmt = SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(now)
        return true to "It's $timeFmt on $dateFmt."
    }

    fun controlMedia(command: MediaCommand): Pair<Boolean, String> {
        val keyCode = when (command) {
            MediaCommand.PLAY_PAUSE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            MediaCommand.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            MediaCommand.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            MediaCommand.STOP -> KeyEvent.KEYCODE_MEDIA_STOP
        }
        val now = SystemClock.uptimeMillis()
        return try {
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            val msg = when (command) {
                MediaCommand.PLAY_PAUSE -> "Toggled media playback."
                MediaCommand.NEXT -> "Skipped to next track."
                MediaCommand.PREVIOUS -> "Went to previous track."
                MediaCommand.STOP -> "Stopped media playback."
            }
            true to msg
        } catch (e: Exception) {
            false to "Could not send media key: ${e.message}"
        }
    }

    fun openApp(appName: String): Pair<Boolean, String> {
        val query = appName.trim().lowercase()
        val aliasPackages = mapOf(
            "youtube" to listOf("com.google.android.youtube"),
            "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "chrome" to listOf("com.android.chrome"),
            "browser" to listOf("com.android.chrome", "org.mozilla.firefox"),
            "spotify" to listOf("com.spotify.music"),
            "instagram" to listOf("com.instagram.android"),
            "gmail" to listOf("com.google.android.gm"),
            "mail" to listOf("com.google.android.gm"),
            "maps" to listOf("com.google.android.apps.maps"),
            "google maps" to listOf("com.google.android.apps.maps"),
            "camera" to listOf("com.google.android.GoogleCamera", "com.android.camera", "com.sec.android.app.camera"),
            "calculator" to listOf("com.google.android.calculator", "com.android.calculator2"),
            "calendar" to listOf("com.google.android.calendar", "com.android.calendar"),
            "clock" to listOf("com.google.android.deskclock", "com.android.deskclock"),
            "photos" to listOf("com.google.android.apps.photos", "com.android.gallery3d"),
            "gallery" to listOf("com.google.android.apps.photos", "com.sec.android.gallery3d"),
            "telegram" to listOf("org.telegram.messenger"),
            "play store" to listOf("com.android.vending"),
            "files" to listOf("com.google.android.apps.nbu.files", "com.android.documentsui"),
            "settings" to listOf("com.android.settings")
        )

        val pm = context.packageManager

        // Special intent actions for built-in system apps
        if (query == "camera") {
            val camIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (camIntent.resolveActivity(pm) != null) {
                context.startActivity(camIntent)
                return true to "Opened Camera."
            }
        }
        if (query == "phone" || query == "dialer") {
            val dial = Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(dial)
            return true to "Opened Phone dialer."
        }
        if (query == "messages" || query == "sms") {
            val sms = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(sms) }.isSuccess) {
                return true to "Opened Messages."
            }
        }
        if (query == "settings") {
            return openSetting(SettingPanel.GENERAL)
        }

        // Check known package aliases first
        aliasPackages[query]?.forEach { pkg ->
            val launch = pm.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return true to "Opened $appName."
            }
        }

        // Search all launchable apps on device
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val exact = apps.firstOrNull {
            it.loadLabel(pm).toString().trim().equals(query, ignoreCase = true)
        }
        val partial = exact ?: apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase().contains(query)
        }
        if (partial != null) {
            val pkg = partial.activityInfo.packageName
            val launch = pm.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return true to "Opened ${partial.loadLabel(pm)}."
            }
        }
        return false to "Could not find an installed app named \"$appName\"."
    }

    fun getInstalledAppNames(limit: Int = 35): List<String> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return runCatching {
            pm.queryIntentActivities(mainIntent, 0)
                .map { it.loadLabel(pm).toString().trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
                .take(limit)
        }.getOrDefault(emptyList())
    }

    fun searchWeb(query: String): Pair<Boolean, String> {
        return try {
            val intent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                putExtra(SearchManager.QUERY, query)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
            } else {
                val url = "https://www.google.com/search?q=${URLEncoder.encode(query, "UTF-8")}"
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            true to "Searching the web for \"$query\"."
        } catch (e: Exception) {
            false to "Could not launch search: ${e.message}"
        }
    }

    fun playYouTube(query: String): Pair<Boolean, String> {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val ytIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                setPackage("com.google.android.youtube")
            }
            if (ytIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(ytIntent)
            } else {
                ytIntent.setPackage(null)
                context.startActivity(ytIntent)
            }
            true to "Opened YouTube for \"$query\"."
        } catch (e: Exception) {
            false to "Could not open YouTube: ${e.message}"
        }
    }

    fun playMusic(query: String): Pair<Boolean, String> {
        return try {
            val playIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                putExtra(SearchManager.QUERY, query)
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (playIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(playIntent)
                true to "Playing \"$query\"."
            } else {
                playYouTube(query)
            }
        } catch (e: Exception) {
            playYouTube(query)
        }
    }

    fun openUrl(url: String): Pair<Boolean, String> {
        val safeUrl = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true to "Opened $safeUrl."
        } catch (e: Exception) {
            false to "Could not open URL: ${e.message}"
        }
    }

    fun setAlarm(hour24: Int, minute: Int, label: String): Pair<Boolean, String> {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour24.coerceIn(0, 23))
                putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            val suffix = if (label.isNotBlank()) " ($label)" else ""
            true to "Alarm set for %02d:%02d%s.".format(hour24, minute, suffix)
        } catch (e: Exception) {
            false to "Could not set alarm: ${e.message}"
        }
    }

    fun setTimer(seconds: Int, label: String): Pair<Boolean, String> {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtLeast(1))
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to "Timer set for ${com.klevent.assistant.ai.CommandParser.formatDuration(seconds)}."
        } catch (e: Exception) {
            false to "Could not set timer: ${e.message}"
        }
    }

    fun scheduleReminderNotification(text: String, triggerAtMillis: Long) {
        ReminderReceiver.ensureChannel(notificationManager)
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(ReminderReceiver.EXTRA_TEXT, text)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            (text.hashCode() xor (triggerAtMillis and 0xFFFF).toInt()),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
        } catch (e: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        }
    }

    fun resolvePhoneNumber(target: String): String? {
        val cleaned = target.replace(Regex("[\\s()-]"), "")
        if (cleaned.matches(Regex("^\\+?\\d{5,15}$"))) return cleaned
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        return runCatching {
            context.contentResolver.query(uri, projection, selection, arrayOf("%$target%"), null)?.use { c ->
                if (c.moveToFirst()) c.getString(1) else null
            }
        }.getOrNull()
    }

    fun makeCall(target: String): Pair<Boolean, String> {
        val number = resolvePhoneNumber(target)
            ?: return false to "Could not find a phone number for \"$target\". Grant Contacts permission or speak the number."
        val hasCallPerm = context.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        return try {
            val action = if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL
            val intent = Intent(action, Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true to if (hasCallPerm) "Calling $target ($number)." else "Opened dialer for $target ($number)."
        } catch (e: Exception) {
            false to "Could not place call: ${e.message}"
        }
    }

    fun sendSmsDraft(target: String, body: String): Pair<Boolean, String> {
        val number = resolvePhoneNumber(target) ?: ""
        return try {
            val uri = Uri.parse("smsto:${Uri.encode(number)}")
            val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
                putExtra("sms_body", body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to if (number.isNotEmpty()) "Opened SMS draft to $target." else "Opened SMS draft (select $target)."
        } catch (e: Exception) {
            false to "Could not open SMS app: ${e.message}"
        }
    }

    fun sendWhatsAppDraft(target: String, body: String): Pair<Boolean, String> {
        val rawNumber = resolvePhoneNumber(target)?.replace(Regex("[^\\d]"), "").orEmpty()
        return try {
            val encodedText = URLEncoder.encode(body, "UTF-8")
            val intent = if (rawNumber.isNotEmpty()) {
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://api.whatsapp.com/send?phone=$rawNumber&text=$encodedText")
                )
            } else {
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, body)
                }
            }.apply {
                setPackage("com.whatsapp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(context.packageManager) != null) {
                context.startActivity(intent)
            } else {
                intent.setPackage("com.whatsapp.w4b")
                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                } else {
                    intent.setPackage(null)
                    context.startActivity(intent)
                }
            }
            true to "Opened WhatsApp draft for $target."
        } catch (e: Exception) {
            false to "Could not open WhatsApp: ${e.message}"
        }
    }

    fun sendEmailDraft(to: String, subject: String, body: String): Pair<Boolean, String> {
        return try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(to)}")).apply {
                if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
                if (body.isNotBlank()) putExtra(Intent.EXTRA_TEXT, body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to "Opened email draft to $to."
        } catch (e: Exception) {
            false to "Could not open email app: ${e.message}"
        }
    }
}
